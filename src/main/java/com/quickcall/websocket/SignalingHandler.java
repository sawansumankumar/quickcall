package com.quickcall.websocket;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.quickcall.model.Peer;
import com.quickcall.service.RoomService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.socket.CloseStatus;
import org.springframework.web.socket.TextMessage;
import org.springframework.web.socket.WebSocketSession;
import org.springframework.web.socket.handler.TextWebSocketHandler;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SignalingHandler extends TextWebSocketHandler {
    private static final Logger log = LoggerFactory.getLogger(SignalingHandler.class);
    private final ObjectMapper mapper;
    private final RoomService roomService;
    private final Map<String, Connection> connections = new ConcurrentHashMap<>();

    public SignalingHandler(ObjectMapper mapper, RoomService roomService) {
        this.mapper = mapper;
        this.roomService = roomService;
    }

    @Override
    public void afterConnectionEstablished(WebSocketSession session) {
        String peerId = UUID.randomUUID().toString();
        session.getAttributes().put("peerId", peerId);
        connections.put(session.getId(), new Connection(session, peerId));
        log.debug("websocket_open session={} peerId={}", session.getId(), peerId);
    }

    @Override
    protected void handleTextMessage(WebSocketSession session, TextMessage message) throws Exception {
        Connection connection = connections.get(session.getId());
        if (connection == null) return;
        connection.lastSeen = Instant.now();
        JsonNode node;
        try {
            node = mapper.readTree(message.getPayload());
        } catch (Exception ex) {
            send(session, Map.of("type", "error", "message", "Invalid JSON message"));
            return;
        }
        String type = node.path("type").asText("");
        switch (type) {
            case "ping" -> send(session, Map.of("type", "pong"));
            case "pong" -> connection.lastSeen = Instant.now();
            case "join" -> join(session, node, connection);
            case "offer", "answer", "ice-candidate" -> relay(session, node, connection);
            case "leave" -> leave(session, connection);
            default -> send(session, Map.of("type", "error", "message", "Unknown message type"));
        }
    }

    private void join(WebSocketSession session, JsonNode node, Connection connection) throws IOException {
        if (connection.roomCode != null) {
            send(session, Map.of("type", "error", "message", "Already joined"));
            return;
        }
        String code = node.path("code").asText("").trim().toUpperCase();
        try {
            RoomService.JoinResult result = roomService.join(code, new Peer(connection.peerId, session));
            connection.roomCode = result.room().getCode();
            send(session, Map.of("type", "joined", "peerId", connection.peerId,
                    "isInitiator", result.initiator(), "roomType", result.room().getType().name()));
            for (Peer existing : result.existingPeers()) {
                send(existing.session(), Map.of("type", "peer-joined", "peerId", connection.peerId));
            }
        } catch (RoomService.RoomNotFoundException ex) {
            send(session, Map.of("type", "error", "message", "Room not found"));
        } catch (RoomService.RoomFullException ex) {
            send(session, Map.of("type", "error", "message", "Room is full"));
        }
    }

    private void relay(WebSocketSession sender, JsonNode node, Connection connection) throws IOException {
        if (connection.roomCode == null) {
            send(sender, Map.of("type", "error", "message", "Join a room first"));
            return;
        }
        roomService.find(connection.roomCode).ifPresent(room -> room.peers().stream()
                .filter(peer -> !peer.id().equals(connection.peerId))
                .forEach(peer -> sendJson(peer.session(), node)));
    }

    private void leave(WebSocketSession session, Connection connection) throws IOException {
        if (connection.roomCode == null) return;
        RoomService.LeaveResult result = roomService.leave(connection.roomCode, connection.peerId);
        connection.roomCode = null;
        for (Peer remaining : result.remainingPeers()) {
            send(remaining.session(), Map.of("type", "peer-left", "peerId", connection.peerId));
        }
    }

    @Override
    public void afterConnectionClosed(WebSocketSession session, CloseStatus status) throws Exception {
        Connection connection = connections.remove(session.getId());
        if (connection != null && connection.roomCode != null) {
            RoomService.LeaveResult result = roomService.leave(connection.roomCode, connection.peerId);
            for (Peer remaining : result.remainingPeers()) {
                send(remaining.session(), Map.of("type", "peer-left", "peerId", connection.peerId));
            }
        }
        log.debug("websocket_closed session={} status={}", session.getId(), status);
    }

    @Scheduled(fixedDelayString = "${quickcall.signaling.heartbeat-interval:20000}")
    public void heartbeat() {
        Instant cutoff = Instant.now().minusSeconds(60);
        connections.values().forEach(connection -> {
            if (connection.lastSeen.isBefore(cutoff)) {
                try { connection.session.close(CloseStatus.SESSION_NOT_RELIABLE); }
                catch (IOException ignored) { }
            } else {
                send(connection.session, Map.of("type", "ping"));
            }
        });
    }

    private void send(WebSocketSession session, Map<String, ?> payload) {
        try { sendJson(session, mapper.valueToTree(payload)); }
        catch (Exception ex) { log.debug("websocket_send_failed session={}", session.getId(), ex); }
    }

    private void sendJson(WebSocketSession session, JsonNode payload) {
        if (!session.isOpen()) return;
        try { session.sendMessage(new TextMessage(payload.toString())); }
        catch (IOException ex) { log.debug("websocket_send_failed session={}", session.getId(), ex); }
    }

    private static final class Connection {
        private final WebSocketSession session;
        private final String peerId;
        private volatile String roomCode;
        private volatile Instant lastSeen = Instant.now();
        private Connection(WebSocketSession session, String peerId) {
            this.session = session;
            this.peerId = peerId;
        }
    }
}
