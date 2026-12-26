# Native companion implementation status

## Added in feature/native-companions

### Android
- Gradle project scaffold using Kotlin and Jetpack Compose.
- Pairing-code entry UI.
- Android MediaProjection system consent flow.
- Foreground service with persistent screen-sharing notification and stop lifecycle.

### iOS
- SwiftUI app scaffold.
- ReplayKit system broadcast picker.
- Camera permission request.
- OS document picker integration.
- ReplayKit Broadcast Upload Extension sample handler.

## Not yet implemented

- Pairing over authenticated WSS and server-side approval.
- WebRTC capture/encode/transport in either mobile app.
- TURN relay and expiring credentials.
- Device registry, login and session revocation.
- Camera preview/stream and selected-file transfer.
- Automated Android/iOS builds and physical-device QA.

## Important platform boundary

The mobile apps do not and must not silently inspect private data, bypass permission dialogs, or control other apps. iOS does not offer general-purpose third-party remote touch injection. Android's Accessibility APIs must not be used as a remote-control workaround.
