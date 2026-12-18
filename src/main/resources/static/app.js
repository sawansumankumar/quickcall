(() => {
  'use strict';

  const $ = (id) => document.getElementById(id);
  const homeScreen = $('homeScreen');
  const waitingScreen = $('waitingScreen');
  const callScreen = $('callScreen');
  const videoStage = $('videoStage');
  const voiceStage = $('voiceStage');
  const remoteVideo = $('remoteVideo');
  const localVideo = $('localVideo');
  const remoteAudio = $('remoteAudio');
  const remotePlaceholder = $('remotePlaceholder');
  const remoteState = $('remoteState');
  const voiceState = $('voiceState');
  const callMessage = $('callMessage');
  const homeError = $('homeError');
  const waitingError = $('waitingError');
  const qualityLabel = $('qualityLabel');
  const qualityDot = $('qualityDot');
  const muteButton = $('muteButton');
  const cameraButton = $('cameraButton');
  const audioMeterFill = $('audioMeterFill');

  let mode = null;
  let roomCode = null;
  let roomType = null;
  let socket = null;
  let reconnectTimer = null;
  let reconnectAttempts = 0;
  let peerConnection = null;
  let localStream = null;
  let remoteStream = new MediaStream();
  let iceServers = [];
  let isInitiator = false;
  let hasRemotePeer = false;
  let isMuted = false;
  let cameraOff = false;
  let hangingUp = false;
  let iceRestarted = false;
  let statsTimer = null;
  let heartbeatTimer = null;
  let pendingCandidates = [];
  let remoteAnalyser = null;
  let audioContext = null;

  $('videoCallButton').addEventListener('click', () => createRoom('VIDEO'));
  $('voiceCallButton').addEventListener('click', () => createRoom('VOICE'));
  $('joinForm').addEventListener('submit', (event) => { event.preventDefault(); joinExistingRoom($('joinCode').value); });
  $('copyCodeButton').addEventListener('click', async () => {
    try { await navigator.clipboard.writeText(roomCode); $('copyStatus').textContent = 'Copied. Waiting for someone to join...'; }
    catch { $('copyStatus').textContent = `Share this code: ${roomCode}`; }
  });
  $('cancelWaitingButton').addEventListener('click', hangUp);
  $('hangupButton').addEventListener('click', hangUp);
  muteButton.addEventListener('click', toggleMute);
  cameraButton.addEventListener('click', toggleCamera);
  callScreen.addEventListener('click', unlockRemotePlayback);
  window.addEventListener('beforeunload', () => { if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify({ type: 'leave' })); });

  async function createRoom(selectedMode) {
    setHomeError('');
    try {
      const response = await fetch('/api/rooms', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ type: selectedMode }) });
      if (!response.ok) throw new Error(await errorText(response));
      const room = await response.json();
      mode = selectedMode;
      roomCode = room.code;
      roomType = room.type;
      showWaiting();
      await loadIceConfig();
      await startLocalMedia();
      connectSignaling();
    } catch (error) { showSetupError(error.message || 'Unable to create a room.'); }
  }

  async function joinExistingRoom(rawCode) {
    setHomeError('');
    const normalized = rawCode.trim().toUpperCase().replace(/([A-Z0-9]{3})([A-Z0-9]{3})/, '$1-$2');
    if (!/^[A-HJ-MNP-Z2-9]{3}-[A-HJ-MNP-Z2-9]{3}$/.test(normalized)) { setHomeError('Enter a valid code such as ABC-234.'); return; }
    try {
      const response = await fetch(`/api/rooms/${encodeURIComponent(normalized)}`);
      if (!response.ok) throw new Error('That room does not exist or has expired.');
      const room = await response.json();
      if (room.full) throw new Error('That call is already full.');
      roomCode = normalized; roomType = room.type; mode = room.type;
      showWaiting();
      $('waitingMode').textContent = `${mode} CALL`;
      $('roomCode').textContent = roomCode;
      $('copyStatus').textContent = 'Joining the call...';
      await loadIceConfig();
      await startLocalMedia();
      connectSignaling();
    } catch (error) { showSetupError(error.message || 'Unable to join the room.'); }
  }

  function showWaiting() {
    homeScreen.classList.add('hidden'); waitingScreen.classList.remove('hidden'); callScreen.classList.add('hidden');
    $('waitingMode').textContent = `${mode} CALL`; $('roomCode').textContent = roomCode;
  }

  async function loadIceConfig() {
    const response = await fetch('/api/ice-config');
    if (!response.ok) throw new Error('Unable to load call network settings.');
    iceServers = (await response.json()).iceServers || [];
  }

  async function startLocalMedia() {
    if (!navigator.mediaDevices?.getUserMedia) throw new Error('Camera and microphone require HTTPS. Open QuickCall over HTTPS or use localhost.');
    const audio = { echoCancellation: true, noiseSuppression: true, autoGainControl: true, channelCount: 1 };
    if (mode === 'VIDEO') {
      const videoRequests = [
        { facingMode: { ideal: 'user' }, width: { ideal: 640 }, height: { ideal: 360 }, frameRate: { ideal: 24 } },
        true
      ];
      let lastCameraError;
      for (const video of videoRequests) {
        try { localStream = await navigator.mediaDevices.getUserMedia({ audio, video }); break; }
        catch (error) {
          lastCameraError = error;
          if (error.name === 'NotAllowedError' || error.name === 'SecurityError') throw new Error('Camera permission is blocked for this site. Allow Camera in the browser site settings, then reload QuickCall.');
        }
      }
      if (!localStream) throw new Error(`The phone camera could not start (${lastCameraError?.name || 'unknown error'}). Close other camera apps and try again.`);
    } else {
      try { localStream = await navigator.mediaDevices.getUserMedia({ audio }); }
      catch (error) {
        if (error.name === 'NotAllowedError' || error.name === 'SecurityError') throw new Error('Microphone permission is required for QuickCall.');
        throw new Error('Unable to access your microphone.');
      }
    }
    if (mode === 'VIDEO' && !localStream.getVideoTracks().length) throw new Error('The phone did not provide a camera track. Check the front-camera permission and try again.');
    localVideo.srcObject = localStream;
  }

  function connectSignaling() {
    if (socket && socket.readyState <= WebSocket.OPEN) return;
    const scheme = location.protocol === 'https:' ? 'wss' : 'ws';
    socket = new WebSocket(`${scheme}://${location.host}/ws/signaling`);
    socket.onopen = () => { reconnectAttempts = 0; socket.send(JSON.stringify({ type: 'join', code: roomCode })); heartbeatTimer = setInterval(() => send({ type: 'ping' }), 20000); };
    socket.onmessage = (event) => handleSignal(JSON.parse(event.data));
    socket.onerror = () => { if (!hangingUp) setCallMessage('Reconnecting to the call…'); };
    socket.onclose = () => {
      clearInterval(heartbeatTimer);
      if (!hangingUp) {
        const delay = Math.min(1000 * 2 ** reconnectAttempts++, 8000);
        reconnectTimer = setTimeout(connectSignaling, delay);
      }
    };
  }

  async function handleSignal(message) {
    if (message.type === 'ping') { send({ type: 'pong' }); return; }
    if (message.type === 'pong') return;
    if (message.type === 'error') { showError(message.message); return; }
    if (message.type === 'joined') { isInitiator = message.isInitiator; roomType = message.roomType; await createPeerConnection(); if (isInitiator) setCallMessage('Waiting for the other person…'); return; }
    if (message.type === 'peer-joined') { hasRemotePeer = true; showCall(); setCallMessage('Connecting…'); if (isInitiator) await makeOffer(false); return; }
    if (message.type === 'offer') { hasRemotePeer = true; showCall(); await receiveOffer(message.sdp); return; }
    if (message.type === 'answer') { await peerConnection.setRemoteDescription({ type: 'answer', sdp: message.sdp }); await flushCandidates(); setCallMessage('Connected'); return; }
    if (message.type === 'ice-candidate' && message.candidate) {
      const candidate = new RTCIceCandidate(message.candidate);
      if (peerConnection?.remoteDescription) await peerConnection.addIceCandidate(candidate); else pendingCandidates.push(candidate);
    }
    if (message.type === 'peer-left') { hasRemotePeer = false; remotePlaceholder.classList.remove('hidden'); remoteState.textContent = 'The other person left the call.'; voiceState.textContent = 'The other person left the call.'; setCallMessage('Call ended for the other person'); }
  }

  async function createPeerConnection() {
    if (peerConnection) return;
    peerConnection = new RTCPeerConnection({ iceServers, iceCandidatePoolSize: 4 });
    for (const track of localStream?.getTracks() || []) {
      const sender = peerConnection.addTrack(track, localStream);
      tuneSender(sender, track.kind);
    }
    peerConnection.getTransceivers().forEach((transceiver) => {
      const kind = transceiver.receiver.track.kind;
      preferCodecs(transceiver, kind);
    });
    peerConnection.onicecandidate = (event) => { if (event.candidate) send({ type: 'ice-candidate', candidate: event.candidate }); };
    peerConnection.ontrack = (event) => {
      const tracks = [...(event.streams?.flatMap((stream) => stream.getTracks()) || []), ...(event.track ? [event.track] : [])];
      tracks.forEach((track) => {
        if (!remoteStream.getTracks().some((existing) => existing.id === track.id)) remoteStream.addTrack(track);
      });
      remoteVideo.srcObject = remoteStream; remoteAudio.srcObject = remoteStream;
      unlockRemotePlayback();
      remotePlaceholder.classList.add('hidden'); remoteState.textContent = 'Connected'; voiceState.textContent = 'Connected';
      if (mode === 'VOICE') setupAudioMeter();
    };
    peerConnection.onconnectionstatechange = () => {
      const state = peerConnection.connectionState;
      if (state === 'connected') setCallMessage('Connected');
      if (state === 'disconnected') setCallMessage('Connection interrupted…');
      if (state === 'failed') restartIceOnce();
    };
    peerConnection.oniceconnectionstatechange = () => { if (peerConnection.iceConnectionState === 'failed') restartIceOnce(); };
  }

  function preferCodecs(transceiver, kind) {
    if (!RTCRtpReceiver.getCapabilities || !transceiver.setCodecPreferences) return;
    const codecs = RTCRtpReceiver.getCapabilities(kind)?.codecs || [];
    const preferred = kind === 'audio' ? ['audio/opus'] : ['video/H264', 'video/VP8', 'video/VP9'];
    const ordered = [...preferred.flatMap((mime) => codecs.filter((codec) => codec.mimeType.toLowerCase() === mime.toLowerCase())), ...codecs.filter((codec) => !preferred.some((mime) => codec.mimeType.toLowerCase() === mime.toLowerCase()))];
    if (ordered.length) transceiver.setCodecPreferences(ordered);
  }

  function tuneSender(sender, kind) {
    const params = sender.getParameters(); params.encodings ||= [{}];
    if (kind === 'video') { params.encodings[0].maxBitrate = 800000; params.encodings[0].maxFramerate = 24; params.degradationPreference = 'maintain-framerate'; }
    if (kind === 'audio') { params.encodings[0].maxBitrate = 64000; params.encodings[0].dtx = true; }
    sender.setParameters(params).catch(() => {});
  }

  async function makeOffer(iceRestart) {
    if (!peerConnection) return;
    const offer = await peerConnection.createOffer({ iceRestart });
    await peerConnection.setLocalDescription({ type: offer.type, sdp: tuneSdp(offer.sdp) });
    send({ type: 'offer', sdp: peerConnection.localDescription.sdp });
  }

  async function receiveOffer(sdp) {
    await peerConnection.setRemoteDescription({ type: 'offer', sdp }); await flushCandidates();
    const answer = await peerConnection.createAnswer();
    await peerConnection.setLocalDescription({ type: answer.type, sdp: tuneSdp(answer.sdp) });
    send({ type: 'answer', sdp: peerConnection.localDescription.sdp });
  }

  function tuneSdp(sdp) {
    if (!sdp) return sdp;
    return sdp.replace(/(a=fmtp:\d+ .*?useinbandfec=1.*?)(\r?\n)/g, '$1;usedtx=1;stereo=0;sprop-stereo=0$2').replace(/(m=video.*?\r?\n)/, '$1');
  }

  async function flushCandidates() { for (const candidate of pendingCandidates.splice(0)) await peerConnection.addIceCandidate(candidate); }

  function showCall() {
    waitingScreen.classList.add('hidden'); callScreen.classList.remove('hidden');
    const voice = mode === 'VOICE' || !localStream?.getVideoTracks().length;
    videoStage.classList.toggle('hidden', voice); voiceStage.classList.toggle('hidden', !voice); cameraButton.classList.toggle('hidden', voice);
  }

  function toggleMute() { if (!localStream) return; isMuted = !isMuted; localStream.getAudioTracks().forEach((track) => track.enabled = !isMuted); muteButton.classList.toggle('active', isMuted); muteButton.querySelector('small').textContent = isMuted ? 'Unmute' : 'Mute'; setCallMessage(isMuted ? 'Microphone muted' : 'Microphone on'); }
  function toggleCamera() { const track = localStream?.getVideoTracks()[0]; if (!track) return; cameraOff = !cameraOff; track.enabled = !cameraOff; cameraButton.classList.toggle('active', cameraOff); cameraButton.querySelector('small').textContent = cameraOff ? 'Camera on' : 'Camera'; }
  function restartIceOnce() { if (iceRestarted || !isInitiator || !hasRemotePeer) { setCallMessage('Poor connection. Try moving closer to your Wi-Fi.'); return; } iceRestarted = true; setCallMessage('Refreshing the connection…'); makeOffer(true).catch(() => {}); }

  function startStats() {
    clearInterval(statsTimer); statsTimer = setInterval(async () => {
      if (!peerConnection) return;
      const reports = await peerConnection.getStats(); let packets = 0, lost = 0, rtt = 0;
      reports.forEach((report) => { if (report.type === 'inbound-rtp') { packets += report.packetsReceived || 0; lost += report.packetsLost || 0; } if (report.type === 'candidate-pair' && report.state === 'succeeded') rtt = Math.max(rtt, (report.currentRoundTripTime || 0) * 1000); });
      const loss = packets + lost ? lost / (packets + lost) : 0; const quality = loss > .08 || rtt > 400 ? 'poor' : loss > .03 || rtt > 180 ? 'weak' : 'good';
      qualityLabel.textContent = quality[0].toUpperCase() + quality.slice(1); qualityDot.className = `quality-dot ${quality === 'good' ? '' : quality}`;
      if (quality === 'poor') reduceVideoQuality();
    }, 4000);
  }
  function reduceVideoQuality() { const sender = peerConnection?.getSenders().find((item) => item.track?.kind === 'video'); if (!sender) return; const params = sender.getParameters(); params.encodings ||= [{}]; params.encodings[0].maxBitrate = 350000; params.encodings[0].scaleResolutionDownBy = 1.5; sender.setParameters(params).catch(() => {}); }
  function setupAudioMeter() { if (remoteAnalyser || !remoteAudio.srcObject) return; try { audioContext = new AudioContext(); remoteAnalyser = audioContext.createAnalyser(); remoteAnalyser.fftSize = 64; audioContext.createMediaStreamSource(remoteAudio.srcObject).connect(remoteAnalyser); const values = new Uint8Array(remoteAnalyser.frequencyBinCount); const loop = () => { if (!remoteAnalyser) return; remoteAnalyser.getByteFrequencyData(values); audioMeterFill.style.width = `${Math.max(4, Math.min(100, values.reduce((a, b) => a + b, 0) / values.length / 2))}%`; requestAnimationFrame(loop); }; loop(); } catch { /* audio meter is an enhancement */ } }

  function unlockRemotePlayback() {
    remoteAudio.play().catch(() => setCallMessage('Tap the call screen once to enable remote audio'));
    remoteVideo.play().catch(() => {});
  }

  function hangUp() {
    hangingUp = true; clearTimeout(reconnectTimer); clearInterval(heartbeatTimer); clearInterval(statsTimer); if (socket?.readyState === WebSocket.OPEN) send({ type: 'leave' }); socket?.close(); peerConnection?.close(); localStream?.getTracks().forEach((track) => track.stop()); remoteStream.getTracks().forEach((track) => track.stop()); if (audioContext) audioContext.close().catch(() => {});
    mode = roomCode = roomType = null; socket = peerConnection = localStream = null; remoteStream = new MediaStream(); pendingCandidates = []; hasRemotePeer = false; hangingUp = false; isInitiator = false; iceRestarted = false; isMuted = false; cameraOff = false;
    callScreen.classList.add('hidden'); waitingScreen.classList.add('hidden'); homeScreen.classList.remove('hidden'); $('joinCode').value = ''; setHomeError('');
  }
  function send(message) { if (socket?.readyState === WebSocket.OPEN) socket.send(JSON.stringify(message)); }
  function setCallMessage(message) { callMessage.textContent = message; }
  function setHomeError(message) { homeError.textContent = message; }
  function showSetupError(message) {
    if (!waitingScreen.classList.contains('hidden')) waitingError.textContent = message;
    else setHomeError(message);
  }
  function showError(message) { if (waitingScreen.classList.contains('hidden')) setCallMessage(message); else waitingError.textContent = message; }
  async function errorText(response) { try { const data = await response.json(); return data.message || 'Request failed.'; } catch { return 'Request failed.'; } }
  startStats();
})();
