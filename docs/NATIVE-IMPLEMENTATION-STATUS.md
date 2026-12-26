# Native companion implementation status

## Buildable projects

### Android
- Kotlin + Jetpack Compose Android application project.
- Android SDK 35, JDK 17 and Gradle 8.9.
- CI debug APK build passes with the WebRTC SDK dependency.
- Pairing-code entry, authenticated WebSocket signalling and two-sided approval.
- Android MediaProjection screen capture published as a WebRTC video track.
- Camera2 capture published as a WebRTC video track after runtime permission.
- Selected phone files sent to the dashboard over a reliable WebRTC data channel, with a separate data-only connection option.

### iOS
- Xcode project with SwiftUI app target and embedded ReplayKit Broadcast Upload Extension target.
- Shared `RelayView` Xcode scheme; minimum iOS target 16.0.
- Pinned WebRTC Swift Package dependency attached to the app and extension.
- Pairing-code entry, authenticated WebSocket signalling and two-sided approval.
- ReplayKit sample-buffer frames published as a WebRTC video track.
- Camera capture and selected phone-file sending implemented in the main app target.
- Separate data-only WebRTC connection supports file sending without enabling the camera. Stop ReplayKit and return to the main app before sending files.

## Media and transfer scope

- Dashboard requests media using an authenticated WebRTC offer; phone responds with the capture track when a source is active.
- A data-only offer negotiates file transfer without screen or camera capture.
- Signalling travels through the Node.js backend; video and file bytes travel peer-to-peer over WebRTC when direct connectivity is possible.
- File transfer direction is phone-to-dashboard only in this milestone.
- Maximum selected file size: 100 MB. The browser assembles the file in memory and offers a download. The backend does not persist file content.
- Dashboard Stop is relayed to the phone and releases capture resources without ending the pairing session.
- STUN is configured; TURN is not configured yet. Some network topologies will fail without TURN.

## Verified and not yet verified

- **Verified:** web dashboard production build passed in GitHub Actions.
- **Verified:** Android debug APK build passed in GitHub Actions on the media implementation; latest ICE/stop/data-only changes are being rebuilt.
- **Verified:** iOS Simulator build passed in GitHub Actions on the ReplayKit/WebRTC implementation; latest ICE/stop/data-only changes are being rebuilt.
- **Verified:** backend syntax check and integration tests pass, including dashboard-only media stop.
- **Pending:** real Android and iPhone end-to-end tests for screen, camera, file transfer, permission revocation, and reconnect.
- **Pending:** TURN connectivity tests, bandwidth/thermal tests, and large-file reliability tests.

## Installation and signing

- **Android:** CI produces a debug APK that can be sideloaded. It is not a Play Store release.
- **iOS:** CI produces a Simulator app bundle. A physical iPhone install requires your Apple development Team and provisioning.
- Signed Android release APK/AAB and signed iOS IPA/TestFlight distribution are outside this milestone.

## Platform safety boundaries

The mobile apps require explicit OS permission and visible screen-sharing controls. The apps do not silently inspect private data, bypass OS permission dialogs, or control other apps. iOS does not offer general-purpose third-party remote touch injection.
