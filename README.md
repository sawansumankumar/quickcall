# QuickCall

QuickCall is a one-to-one video and voice calling app. WebRTC carries media directly between browsers; Spring Boot only creates rooms, returns short-lived ICE credentials, and relays signaling messages.

## Run locally

Requirements: Java 21 and Maven 3.9+.

```powershell
cd quickcall
mvn clean verify
mvn spring-boot:run
```

Open [http://localhost:8080](http://localhost:8080) in two browser tabs. Choose Video Call or Voice Call in the first tab, copy the displayed code, and enter it in the second tab. Camera and microphone access is allowed on `localhost` by modern browsers.

## Run with Docker Compose

```powershell
cd quickcall
docker compose up --build
```

The app is at [http://localhost:8080](http://localhost:8080). Compose starts coturn, exposes UDP/TCP 3478 and the relay range 49152-49200, and passes the same static auth secret to QuickCall and coturn. For a real deployment, replace the development secret and use public hostnames/IPs in `TURN_URLS`.

When testing from another device on the same LAN, set `TURN_URLS` to the host computer's LAN IP before starting Compose, for example `TURN_URLS=turn:192.168.1.23:3478?transport=udp,turn:192.168.1.23:3478?transport=tcp`. The browser must be able to reach that IP; `coturn` is only a Docker service name and is not a browser-reachable TURN hostname.

## API

```text
POST /api/rooms       {"type":"VIDEO"} or {"type":"VOICE"}
GET  /api/rooms/{code}
GET  /api/ice-config
WS   /ws/signaling
```

Room codes use a SecureRandom-generated alphabet without `0/O/1/I/L`. Rooms hold two peers, are removed when empty, and unjoined rooms expire after ten minutes. Room creation is limited to ten requests per IP per minute. TURN credentials are generated REST-style with HMAC-SHA1 and an expiry timestamp; they are never embedded in the frontend.

## VPS deployment

Put QuickCall behind an HTTPS reverse proxy such as Caddy or nginx and set `TURN_URLS` to the VPS hostname or public IP. Open TCP/UDP 3478 and UDP 49152-49200 in the VPS firewall and provider security group. Forward `/ws/signaling` without buffering and with WebSocket upgrade headers. HTTPS is required for camera/microphone access outside `localhost`.

Example environment values:

```text
TURN_URLS=turn:call.example.com:3478?transport=udp,turn:call.example.com:3478?transport=tcp
TURN_SHARED_SECRET=<long-random-secret>
```

## Render deployment

Render hosts the Spring Boot app and WebSocket signaling. It does not provide public UDP relay ports for coturn, so use a managed TURN provider such as Metered Open Relay for calls between different networks.

1. Push this repository to GitHub.
2. In Render, choose **New → Blueprint**, select the repository, and apply `render.yaml`.
3. Create a TURN credential in the Metered dashboard and copy its **Get credential** URL. The URL has the form `https://<appname>.metered.live/api/v1/turn/credentials?apiKey=<credential-api-key>`.
4. Add that complete URL in Render as `METERED_TURN_CREDENTIALS_URL`.
5. Deploy. Render uses `/health` for the service health check and supplies its `PORT` automatically.
6. Open the generated `https://<service>.onrender.com` URL. Do not use the local `TURN_URLS` or run the Compose coturn service on Render.

The free Render service can sleep after 15 minutes without inbound traffic, so the first request after idle may take about a minute. Free Render services are intended for testing and hobby projects, not production. Metered's Open Relay free tier also has a monthly relay-traffic limit, so monitor usage as calls grow.

## Limitations

This is intentionally a two-party, in-memory service: restarting the app removes active rooms, there is no account system or call history, and a production deployment should add authentication, persistent/rate-limit storage, metrics, and a trusted origin allowlist. WebRTC connectivity still depends on browser permissions, NAT behavior, and the TURN firewall being configured correctly. The fallback STUN URL is public Google STUN; production operators should configure their own infrastructure as appropriate.
