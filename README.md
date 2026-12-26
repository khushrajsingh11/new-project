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
- `apps/server`: WebSocket signalling and pairing API
- `docs/IOS-ANDROID-CAPABILITIES.md`: platform constraints and implementation plan

## Local development

Requirements: Node.js 20+

```bash
npm install
npm run dev
```

The web dashboard runs on http://localhost:5173 and the signalling server on http://localhost:8787.

## Security principles

- Pairing requires confirmation on the device being added.
- Session tokens are short-lived.
- Media is peer-to-peer where possible, with TURN relay as a fallback.
- Camera and screen sharing are visible and stoppable on the source device.
- Files are shared only through OS-provided pickers.
- Do not expose the dashboard publicly without HTTPS, authentication, and production secrets.
