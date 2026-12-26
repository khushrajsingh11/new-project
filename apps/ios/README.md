# RelayView iOS companion

This directory contains the SwiftUI app, a ReplayKit Broadcast Upload Extension, and a pinned WebRTC Swift Package dependency.

## Build and install

1. On a Mac with Xcode 16 or later, open `RelayView.xcodeproj`.
2. Select the `RelayView` scheme and an iPhone simulator or physical iPhone.
3. For a physical iPhone, set your Apple development Team for both `RelayView` and `RelayViewBroadcastUpload` targets. The app and extension must use matching App Group entitlements.
4. Build and run the app.

A simulator build does not need Apple signing credentials. A physical iPhone install or distributable IPA requires your own Apple signing assets.

## Pair and share

1. On the laptop dashboard, create a five-minute pairing session.
2. Enter the code in the iPhone app.
3. Approve the device on both the dashboard and iPhone.
4. For screen sharing, tap **Prepare screen broadcast**, then open Apple's system broadcast picker and choose RelayView. iOS displays its system broadcast indicator.
5. For camera sharing, tap **Start camera sharing** and grant camera permission. Then click **Request screen / camera** in the laptop dashboard.
6. For file-only sharing, stop any active ReplayKit broadcast, return to RelayView, open **Shared files** on the laptop and click **Connect phone for file transfer**. The camera is not required.
7. Choose a file using the iOS document picker. The selected file is sent to the laptop over the WebRTC data channel.

The default backend is `https://relayview-core-production.up.railway.app`.

## Implemented in this branch

- ReplayKit screen sample buffers are published as a WebRTC video track from the Broadcast Upload Extension.
- Camera capture is published as a WebRTC video track after explicit camera permission.
- A data-channel-only WebRTC session supports file transfer without enabling camera or screen capture.
- Phone-to-dashboard file transfer uses a reliable ordered WebRTC data channel.
- File size limit: 100 MB per file. Received files are assembled in browser memory and downloaded by the user; the backend does not store file content.
- The app shares the short-lived pairing token with its extension through the `group.com.relayview.mobile` App Group. The extension takes over the authenticated device WebSocket while the broadcast is active.
- The main app stops its camera peer before the ReplayKit extension takes over signalling. File sending from the app is disabled while the ReplayKit broadcast is active; stop the broadcast and return to the app first.

## Limits and verification

- File transfer currently runs phone-to-dashboard, not dashboard-to-phone.
- WebRTC uses STUN only in this build. Some networks require TURN, so connectivity is not guaranteed on every carrier or corporate network.
- Stop the broadcast using Apple's system UI. Return to RelayView after ending it so the app can reconnect signalling.
- The iOS WebRTC source and Xcode target integration compile in CI; physical iPhone QA is still required.
- A physical-device install or IPA needs signing with your Apple development/distribution certificate and provisioning profile.
