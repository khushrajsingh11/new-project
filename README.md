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
- `apps/android`: Android companion app project
- `apps/ios`: iOS app and ReplayKit extension Xcode project
- Backend service: https://github.com/khushrajsingh11/new-repo-backend

## Local development

Requirements: Node.js 20+.

```bash
cd apps/web
npm install
npm run dev
```

The dashboard runs on http://localhost:5173.

## Backend connection

The separate backend repository contains the authenticated pairing API and WebSocket signalling service. Deploy it as a persistent Node.js service with HTTPS/WSS. Set the frontend `VITE_SIGNAL_URL` to that service secure WebSocket URL (for example, `wss://your-signalling-host.example`). Configure the backend `ALLOWED_ORIGINS` with the exact deployed dashboard origin.

Backend setup, API routes, security controls, and production limitations are documented in the backend repository README.

## Pairing validation

See [docs/PAIRING-E2E-TEST.md](docs/PAIRING-E2E-TEST.md) for the end-to-end phone pairing flow, automated coverage and device-specific manual checks.

## Security principles

- Pairing requires approval from both the dashboard and the source phone.
- Pairing codes expire after five minutes.
- Session tokens are opaque, short-lived and held in memory in the current prototype.
- Media is peer-to-peer where possible, with TURN relay as a fallback.
- Camera and screen sharing are visible and stoppable on the source device.
- Files are shared only through OS-provided pickers.
- Never expose the service publicly over plain HTTP or with wildcard origin allowlists.
