# RelayView signalling backend

This service runs independently from the Vercel static frontend. It requires a long-lived Node.js process because it maintains WebSocket connections.

## Local setup

```bash
cd apps/server
npm install
cp .env.example .env
npm run dev
```

Health check: `http://localhost:8787/health`

## Environment

- `PORT`: HTTP/WebSocket port (default 8787).
- `NODE_ENV`: set to `production` on the host.
- `ALLOWED_ORIGINS`: comma-separated exact browser origins, e.g. `https://relayview.vercel.app`. Do not use `*`.
- `TRUST_PROXY`: enable only when exactly one trusted reverse proxy sits in front of the service.

Production must use HTTPS/WSS at the hosting provider or trusted reverse proxy. Do not expose this prototype over plain public HTTP.

## Pairing protocol

1. Dashboard calls `POST /api/pairings`. The server generates a cryptographically random, five-minute, single-use pairing code and returns a dashboard bearer token. Keep that token in memory; do not put it in a URL or local storage.
2. Phone calls `POST /api/pairings/:code/join` with `{ "name": "My phone", "platform": "Android" }`. The response contains a device bearer token. The phone must keep it private.
3. Both clients open `/ws` and send `{ "type": "authenticate", "token": "..." }` as their first WebSocket message.
4. The dashboard receives `pairing-request` and calls `POST /api/pairings/approve` with its bearer token and `{ "deviceId": "..." }`.
5. The phone displays the request details and sends `{ "type": "confirm-device" }` only after the user approves on the phone.
6. WebRTC `offer`, `answer` and `ice-candidate` messages are forwarded only after both approvals.

The dashboard and phone must each approve. The pairing code expires after five minutes. An active session expires after two hours. A dashboard can revoke its session through `POST /api/pairings/revoke`.

## API

- `GET /health` — liveness and in-memory pairing count.
- `POST /api/pairings` — create pairing; returns `code`, `dashboardToken`, `expiresAt`.
- `POST /api/pairings/:code/join` — request pairing; returns device details and `deviceToken`.
- `POST /api/pairings/approve` — dashboard approval; requires `Authorization: Bearer <dashboardToken>` and JSON `deviceId`.
- `POST /api/pairings/revoke` — revoke the current dashboard pairing; requires dashboard bearer token.
- `/ws` — authenticated WebSocket signalling endpoint.

## Current security controls

- Cryptographically generated pairing codes and 256-bit opaque bearer tokens.
- Only token hashes are held in server memory.
- Constant-time token/hash comparison.
- Five-minute pairing expiry, two-hour active session expiry.
- One device per pairing; duplicate live sockets rejected.
- Exact-origin allowlist for browser HTTP and WebSocket requests.
- Per-IP pairing creation/join rate limits.
- WebSocket message size limit and authentication timeout.
- WebRTC signalling is blocked until both dashboard and device approval.

## Important limitations before production

This is a single-process prototype. Pairings and token hashes live in memory and are lost on restart; it is not horizontally scalable. Rate limits are per process, not distributed. There is no durable account identity, database-backed device registry, refresh-token lifecycle, audit log, abuse monitoring, or TURN credential service. Add persistent storage (e.g. PostgreSQL), distributed rate limiting, observability, and an account authentication provider before real users or sensitive use.

The backend does not capture screen, camera or files. Those features must be implemented in the native apps with OS permission flows. WebRTC media encryption does not replace authenticated signalling or device approval.
