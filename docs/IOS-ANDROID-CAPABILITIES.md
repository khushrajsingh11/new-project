# iOS and Android capability plan

## iPhone

A website cannot silently capture the iPhone screen or browse arbitrary device storage. Build a native iOS companion.

- Screen broadcast: ReplayKit Broadcast Upload Extension. The user starts the broadcast through Apple's system UI; the system presents the active broadcast indicator and user can stop it.
- Camera: AVFoundation capture session after camera permission. Show an unmistakable in-app streaming state and a stop control.
- Files: UIDocumentPicker / Photos picker for items the user explicitly selects.
- Remote control: iOS does not expose general-purpose remote touch injection for third-party apps. Do not promise control of other apps or the whole phone.

## Android

- Screen broadcast: MediaProjection with Android's system consent dialog and foreground service notification. Request a new consent token for each capture session, following current Android platform requirements.
- Camera: CameraX / Camera2 with runtime permission and visible foreground UI.
- Files: Storage Access Framework document picker. Avoid broad storage access.
- Remote control: no normal public API for arbitrary touch injection. Accessibility services are for accessibility use cases and must not be abused as a remote-control bypass.

## Shared architecture

1. User signs in on the laptop dashboard.
2. User chooses Add device; dashboard creates a short-lived one-time pairing code.
3. Phone companion enters code and displays the laptop identity.
4. Device owner confirms pairing on the phone.
5. Dashboard asks for a specific capability: screen, camera, or selected files.
6. The phone presents OS permission UI and an always-visible active session state.
7. WebRTC carries live media peer-to-peer when possible; TURN relay is used when required.
8. Dashboard and phone can both end the session. Revoke paired device at any time.

## Production hardening before public deployment

- HTTPS and WSS only.
- Strong account authentication and device-bound credentials.
- Short-lived, single-use pairing codes; brute-force rate limits.
- Explicit device-side approval; never infer permission from pairing alone.
- Short-lived session authorization tokens and capability-specific scopes.
- WebRTC DTLS-SRTP encryption, TURN credentials that expire quickly.
- Do not store screen/camera streams by default.
- Audit log for pairing, grants, revocation and session termination.
- Restrict CORS and WebSocket origins; do not use wildcard origins.
- Security review, privacy notice and platform store policy review.

## Current prototype limitation

The initial web app and signalling skeleton provide dashboard UI and a basic signalling path. They are not yet a secure production remote-access service. In particular, authenticated device approval, TURN, mobile native apps and persistent device registry still need implementation.
