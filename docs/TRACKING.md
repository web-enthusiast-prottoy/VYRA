# Tracking checks for Vyra 0.10

## What was verified

The Android debug APK and instrumentation APK built successfully. All 49 JVM tests passed. Android lint reported 0 errors and 15 warnings. The debug APK passed signature verification and the 16 KB ZIP alignment check.

On an Android API 36 emulator with host graphics on an Apple M2, the following checks passed.

- In phone mode, a YouTube window opened, moved by touch on the bottom bar, and stayed open and off-center through both landscape directions and a return to portrait. The headset view displayed two upright eyes in landscape. Backgrounding and resuming the app also worked.
- The packaged MediaPipe detector on CPU found the index fingertip at (153.77, 47.56) on a 320 × 240 test image. The reference was (156, 45). This checks landmark detection on one image. It cannot measure live pinch reliability.
- A separate replay of synthetic fingertip samples triggered a short click and completed the held slide in the live OpenGL tutorial. The replay exercises the detector's gesture logic, hit testing and event delivery.
- The OpenCV fallback was exercised separately with synthetic image shifts, feature loss, occlusion, recovery and unavailable rotation data. These checks do not establish physical drift in a real room.

### Frame presentation

The reference was the local [Batash VR](https://github.com/P-Tanjim/batash-vr) APK. Each sample used 127 valid SurfaceFlinger presentation timestamps from the app's VR SurfaceView on the same accelerated emulator. Frame intervals are the differences between adjacent presentations.

| Session | Mean FPS | Median interval | 95th percentile |
| --- | ---: | ---: | ---: |
| Batash VR, one-screen tutorial | 30.0 | 33.3 ms | 34.8 ms |
| Vyra, phone camera view | 60.0 | 16.7 ms | 17.7 ms |

These are short samples from different scenes. They measure how frequently the screen updates. Camera frames and hand detections run at their own rates. The measurements do not establish relative tracking quality, sustained device performance or end-to-end hand latency.

## Repeat the checks

Use a dedicated Android test device with camera permission and a debug build. The optional instrumentation check reads a pointing-hand fixture from the app's cache. The example assumes the local reference APK is in the sibling Batash VR project. The fixture is excluded from both Vyra APKs.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant dev.airdesk.vr android.permission.CAMERA
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
unzip -p '../Batash VR/batash-vr/download/BatashVR.apk' assets/hand_test.yuv |
  adb shell -T 'run-as dev.airdesk.vr sh -c "cat > cache/hand_test.yuv"'
adb shell am instrument -w dev.airdesk.vr.test/dev.airdesk.vr.TrackingSmoke
adb shell run-as dev.airdesk.vr rm -f cache/hand_test.yuv
```

Look for two PASS messages, one for the index tip and one for the GL tutorial. Instrumentation runs the tutorial in a test activity.

## Physical phone validation still needed

Use the same phone, lighting and wall for both apps. These are proposed acceptance targets, not measured results.

1. Run **Try without a headset** in **Real world**. Replay the four-step tutorial to calibrate contact. Enable **Tracking diagnostics**. In phone mode, point with your hand. In headset mode, look at the target unless hand aiming is enabled.
2. Try 100 intentional pinches across the center and edges at varied distances. Target at least 95 successful single clicks, at most one unintended click over five minutes of open-hand movement, and an uninterrupted 10-second lower-bar drag. Hide the hand while dragging and confirm the input cancels. Measure contact to visible response with external high-speed video, aiming for a median below 100 ms.
3. Rotate through portrait and both landscape orientations. Target an upright view within 500 ms and check that the dots follow the fingertips. Confirm stereo stays in landscape.
4. Enable **Use ARCore when available** and accept any AR services setup. Existing preferences are retained. After the tutorial, verify ARCore tracking in diagnostics. Scan a well-lit textured wall and release a window beside a marked point on the wall. Walk 1 m sideways, move closer, look away and return to the starting position after one minute. The window should change perspective and leave the view when appropriate. Target less than 5 cm of displacement at the wall on return. Test tracking interruption and recovery. Avoid **Gather** during this check because it deliberately moves windows.
5. Repeat with ARCore disabled. **Visual estimate** assumes a dominant surface about 2 m away and limits estimated translation to ±1 m per axis. Poor texture, moving objects and changes in depth can introduce drift. **Rotation only** cannot account for sideways movement. Physical anchors last for the active AR session.
6. Run a 20-minute mixed session with live hands and windows. Record rendering FPS, hand detection rate, heat and input response at intervals. Aim for 60 FPS and check for sustained drops below 30 FPS or stuck input.
