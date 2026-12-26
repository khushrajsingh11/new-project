# RelayView

A consent-based personal device access dashboard for devices you own or are authorized to access.

## Product approach

- The laptop website is the controller and device overview.
- Android uses a native companion app for Android MediaProjection screen sharing and explicit camera/file permissions.
- iPhone uses a native iOS companion for ReplayKit screen broadcast and explicit camera/photo/document selection. A web page alone cannot provide unrestricted iPhone screen capture or device data access.
- Devices connect through short-lived pairing codes and authenticated WebRTC sessions.
- No silent capture, hidden monitoring, arbitrary app-data extraction, or bypass of operating-system permissions.

## Repository structure

- `apps/web`: browser dashboard
- `apps/server`: Node.js WebSocket signalling and secure pairing API
- `apps/android`: Android companion scaffold
- `apps/ios`: iOS companion scaffold
- `docs/BACKEND-SECURITY-AND-PAIRING.md`: backend protocol, API and deployment requirements
- `docs/IOS-ANDROID-CAPABILITIES.md`: platform constraints and implementation plan

## Local development

Requirements: Node.js 20+

Run the dashboard and signalling server in separate terminals:

```bash
cd apps/server
npm install
cp .env.example .env
npm run dev
```

```bash
cd apps/web
npm install
npm run dev
```

The dashboard runs on http://localhost:5173 and the signalling server on http://localhost:8787.

## Backend deployment

Deploy `apps/server` as a persistent Node.js service (not a static Vercel site). Configure `NODE_ENV=production`, `PORT` as required by the host, and `ALLOWED_ORIGINS` with the exact deployed dashboard origin. The service must be exposed through HTTPS/WSS. Set the frontend's `VITE_SIGNAL_URL` to the secure WebSocket URL, for example `wss://your-signalling-host.example`.

The current server uses in-memory pairing state. It is suitable for integration and controlled testing, not multi-instance production use. Review `docs/BACKEND-SECURITY-AND-PAIRING.md` before exposing it publicly.

## Security principles

- Pairing requires approval from both the dashboard and the source phone.
- Pairing codes are single-use and expire after five minutes.
- Session tokens are opaque, short-lived and held in memory.
- Media is peer-to-peer where possible, with TURN relay as a fallback.
- Camera and screen sharing are visible and stoppable on the source device.
- Files are shared only through OS-provided pickers.
- Never expose the service publicly over plain HTTP or with wildcard CORS.
