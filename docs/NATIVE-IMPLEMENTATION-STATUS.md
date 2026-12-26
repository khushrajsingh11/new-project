# Native companion implementation status

## Buildable projects

### Android
- Kotlin + Jetpack Compose Android application project.
- Android SDK 35, JDK 17 and Gradle 8.9 build configuration.
- Debug APK build runs in GitHub Actions and is published as the `relayview-android-debug-apk` artifact.
- Pairing-code entry, authenticated WebSocket signalling and both-sided approval.
- Android MediaProjection system consent flow and foreground service scaffold.

### iOS
- Xcode project with a SwiftUI app target and embedded ReplayKit Broadcast Upload Extension target.
- Shared `RelayView` Xcode scheme; minimum iOS target 16.0.
- Simulator app + extension build runs in GitHub Actions and is published as the `relayview-ios-simulator-app` artifact.
- Pairing-code entry, authenticated WebSocket signalling and both-sided approval.
- ReplayKit broadcast picker is enabled only after pairing approval.

## Implemented pairing behaviour

- Dashboard creates a five-minute single-use code.
- Android and iOS companions join through the deployed HTTPS API and authenticate over WSS.
- Dashboard and phone must each approve before the backend marks the session active.
- Dashboard and phone receive active/revoked/expired state messages.
- Backend integration tests cover the approval gate, allowed origins, WebRTC signalling forwarding and revocation.

## Not yet implemented

- Android screen-frame capture, encoding and WebRTC publishing.
- iOS ReplayKit sample-buffer encoding and WebRTC publishing.
- Camera preview or camera streaming on either platform.
- Transfer of selected files from the phone to the dashboard.
- TURN credential service and end-to-end media session validation.
- Physical-device QA on a real Android phone and iPhone.
- Signed Android release APK/AAB and signed iOS IPA/TestFlight distribution.

## Installation and signing

- **Android:** the CI debug APK is installable by sideloading on a compatible Android device. It is not a Play Store release.
- **iOS:** CI produces a Simulator app bundle only. Installing on a physical iPhone requires Xcode signing with the owner's Apple development Team, or a signed IPA with the appropriate provisioning profile.

## Platform safety boundaries

The mobile apps do not and must not silently inspect private data, bypass permission dialogs, or control other apps. iOS does not offer general-purpose third-party remote touch injection. Android's Accessibility APIs are not used as a remote-control workaround.
