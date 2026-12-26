# RelayView Android companion

## Build and install

Requirements: Android Studio with Android SDK 35 and JDK 17. Open `apps/android`, allow Gradle sync, then run the `app` configuration on an Android device or emulator.

Build a debug APK with Gradle 8.9:

```bash
gradle --no-daemon -p apps/android :app:assembleDebug
```

The APK is written to `apps/android/app/build/outputs/apk/debug/app-debug.apk`. CI publishes it as `relayview-android-debug-apk`. This is a sideloadable debug build, not a Play Store release.

## Pair and share

1. On the laptop dashboard, create a five-minute pairing session.
2. Enter the code in the Android app.
3. Approve the phone on the dashboard and tap **Approve this phone** on Android.
4. For screen sharing, tap **Start screen sharing** and accept Android's system MediaProjection prompt.
5. For camera sharing, tap **Start camera sharing** and accept the camera permission prompt.
6. On the laptop, click **Request screen / camera**. The phone answers with its WebRTC video track.
7. For file-only sharing, open **Shared files** on the laptop and click **Connect phone for file transfer**. You do not need to turn on the camera or share the screen.
8. Tap **Choose and send a file** on Android and select a document using the system picker.

The phone uses `https://relayview-core-production.up.railway.app` by default.

## Implemented in this branch

- Screen frames captured using Android MediaProjection and published as a WebRTC video track.
- Camera2 video capture published as a WebRTC video track after explicit runtime permission.
- A data-channel-only WebRTC session for file transfer without enabling camera or screen capture.
- Phone-to-dashboard file transfer over a reliable ordered WebRTC data channel.
- File size limit: 100 MB per file. The dashboard assembles received chunks in browser memory and exposes a download; the backend does not store the file.
- Visible foreground notification during screen sharing and an in-app stop action. The dashboard Stop control also asks the phone to release its capture resources.

## Limits and verification

- File transfer currently runs phone-to-dashboard, not dashboard-to-phone.
- WebRTC uses STUN only in this build. Some carrier, office, school and symmetric-NAT networks need TURN; a stream is not guaranteed to connect on every network.
- Keep RelayView open while sharing. Background camera streaming is not a supported promise.
- The Android debug APK has compiled successfully in CI. Real-device camera, MediaProjection, network and long-file transfer QA still needs to be performed.
- Backend pairing/session state is in memory. Restarting the backend ends active sessions.
