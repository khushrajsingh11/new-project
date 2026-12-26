# RelayView iOS companion

This folder contains the SwiftUI app and ReplayKit broadcast-extension source. Open a new iOS App project in Xcode (SwiftUI lifecycle, iOS 16+) and add the files to the app target. Then add a **Broadcast Upload Extension** target and add `BroadcastSampleHandler.swift` to that extension target.

## Required Xcode setup

1. App target bundle ID: `com.relayview.mobile`.
2. Extension bundle ID: `com.relayview.mobile.BroadcastUpload`.
3. Add the App Group capability to both targets and use the same group identifier, e.g. `group.com.relayview.mobile`.
4. Add the Broadcast Upload Extension to the app's Embed App Extensions build phase.
5. Add camera usage text to the app Info.plist: `NSCameraUsageDescription`.
6. Add `ReplayKit` and `AVFoundation` frameworks (system frameworks).
7. Test on a physical iPhone. Screen broadcast is initiated through Apple's system broadcast picker; simulator behaviour is limited.

The iOS app cannot read arbitrary app data or inject taps into other apps. Files must be selected with the document/photo pickers. The broadcast extension must be selected and started by the user.
