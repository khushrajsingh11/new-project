# RelayView Android companion

## Build locally

Requirements: Android Studio with Android SDK 35 and JDK 17.

1. Open the `apps/android` directory in Android Studio.
2. Allow Gradle to sync.
3. Select the `app` run configuration.
4. Connect an Android device with USB debugging enabled, or use an emulator.
5. Run the app.

Build a debug APK from a terminal with Gradle 8.9:

```bash
gradle --no-daemon -p apps/android :app:assembleDebug
```

The APK is written to `apps/android/app/build/outputs/apk/debug/app-debug.apk`.

## Install

For a locally built APK, copy it to the phone and open it. Android may ask you to permit installation from that file manager or browser. Only install APKs built from this repository or a trusted CI run.

## Pair

1. Open RelayView on the laptop and create a pairing session.
2. Enter the five-minute pairing code in the Android app.
3. Approve on the dashboard and tap **Approve this phone** on Android.

The phone companion connects to `https://relayview-core-production.up.railway.app` by default.

## Current capabilities and limits

Pairing, authenticated WebSocket signalling, two-sided approval and session revocation are implemented. Android MediaProjection permission can be requested after pairing. Actual screen-frame capture and WebRTC publishing are not implemented yet, so a successful pairing does not yet produce a live screen stream. Camera streaming and file transfer are also not implemented.
