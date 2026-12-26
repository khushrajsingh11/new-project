# RelayView iOS companion

This directory contains a real Xcode project for the SwiftUI phone app and its ReplayKit Broadcast Upload Extension.

## Open and run

1. On a Mac with Xcode 16 or later, open `RelayView.xcodeproj`.
2. Select the `RelayView` scheme and an iPhone simulator or a physical iPhone.
3. For a physical iPhone, select your Apple development Team under Signing & Capabilities for both the `RelayView` and `RelayViewBroadcastUpload` targets. Keep bundle identifiers unique to your Apple account if required.
4. Build and run the app.
5. On the laptop dashboard, create a pairing session. Enter its code into the iPhone app.
6. Approve on both the dashboard and iPhone.

The app's default backend is `https://relayview-core-production.up.railway.app`.

## ReplayKit extension

The project includes the `RelayViewBroadcastUpload` target with the required Broadcast Upload Extension point and `BroadcastSampleHandler`. The system broadcast picker appears after the two-sided pairing approval.

## Build from the command line

Simulator build (no Apple signing credentials required):

```bash
xcodebuild -project RelayView.xcodeproj -scheme RelayView -sdk iphonesimulator -configuration Debug CODE_SIGNING_ALLOWED=NO build
```

A physical-device install or distributable IPA needs signing with an Apple development/distribution certificate and provisioning profile. GitHub Actions can compile the simulator app but cannot sign an iPhone release without your signing assets.

## Current capabilities and limits

Pairing, authenticated WebSocket signalling, two-sided approval and session revocation are implemented. The ReplayKit extension is a consent-based source scaffold, but it does not yet encode or transmit captured frames over WebRTC. Camera streaming and file transfer are also not implemented. No screen content is captured or transmitted by this build.
