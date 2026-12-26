# RelayView

A consent-based personal device access dashboard for devices you own or are authorized to access.

## Product approach

- The laptop website is the controller and device overview.
- Android uses a native companion app for MediaProjection screen sharing, explicit camera permission and a system file picker.
- iPhone uses a native companion app for ReplayKit screen broadcast, explicit camera permission and the iOS document picker.
- Devices connect through short-lived pairing codes and authenticated WebRTC sessions.
- No silent capture, hidden monitoring, arbitrary app-data extraction, or bypass of operating-system permissions.

## Media architecture

- The Node.js backend handles pairing, authentication and WebRTC offer/answer/ICE signalling.
- Screen and camera media travel peer-to-peer through WebRTC when direct connectivity is possible.
- Selected files travel over a reliable WebRTC data channel from phone to dashboard. The browser assembles the file for user download; file contents are not stored by the backend.
- Per-file transfer limit is 100 MB in the current implementation.
- STUN is configured. TURN is not configured, so some network combinations may not connect.
- Media sharing requires OS permission and a visible user-initiated action on the source phone.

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

Set frontend `VITE_SIGNAL_URL` to the backend secure WebSocket URL and configure `ALLOWED_ORIGINS` with the exact dashboard origin. Backend setup, routes and operational limitations are documented in the backend repository README.

## Build and test status

The web production build and Android debug APK build pass in CI. The iOS Simulator build and real-device media tests remain pending. See [docs/NATIVE-IMPLEMENTATION-STATUS.md](docs/NATIVE-IMPLEMENTATION-STATUS.md).

## Security principles

- Pairing requires approval from both dashboard and source phone.
- Pairing codes expire after five minutes.
- Session tokens are opaque and held in memory by the current backend prototype.
- Media sharing is visible and can be stopped on the source phone.
- Files are selected through OS-provided pickers; no background file scan occurs.
- Never expose the service over plain HTTP or with wildcard origin allowlists.
