# Source map and verification

## What was recovered

The reference was [Batash VR 0.26 by P-Tanjim](https://github.com/P-Tanjim/batash-vr/tree/0e6753c0c6707378371d3559857f21ccf1c1369d). Its repository states that the source is unpublished. REA, JADX and DEX inspection yielded Java-like files and method-level evidence. Native code, Kotlin source structure, project build settings, signing keys and test suites cannot be recovered exactly from these binaries. The separate BatashCore directory has 23 buildable Java files and an adapter. The main app is newly written.

The original pc/Link.java declares native methods and its computer connection relies on libpc.so. VYRA uses an independent protocol with no dependencies on those private native methods. BrowserPanel.java permits an explicit HTTP URL with a dotted host and enables JavaScript. The original manifest permits cleartext. This motivated the optional loopback viewer. The original desktop discovery and encryption protocol were neither reproduced nor modified.

## Where to change things

| Goal | Code |
|---|---|
| Glass panels, dock icons and symbols | app/src/main/java/dev/airdesk/vr/Glass.java |
| Shared mountain wallpaper and prism logo | app/src/main/res/drawable-nodpi/ |
| Mac Dock icon and resource packaging | mac/Icon.swift and mac/build.sh |
| Capture resolution, rotation and preview | app/src/main/java/dev/airdesk/vr/CameraRoom.java |
| Hand inference, CPU work and frame dropping | app/src/main/java/dev/airdesk/vr/Hands.java |
| Pinch thresholds, smooth aiming, dragging | app/src/standard/java/dev/airdesk/vr/HandPointer.java |
| Window placement, overlays, eye offsets and touch | app/src/main/java/dev/airdesk/vr/Desk.java |
| Sensors, permissions, browser, notes, pairing | app/src/main/java/dev/airdesk/vr/DeskActivity.java |
| HTTP polling and input dispatch | app/src/main/java/dev/airdesk/vr/MacLink.java |
| Android app grid, rendering and permission flow | Desk.java and AppDeck.java |
| App display and gesture routing | AppDisplayService.java and app/src/main/aidl/dev/airdesk/vr/IAppDisplay.aidl |
| Display selection and user consent | mac/App.swift |
| JPEG quality, frame size and capture rate | mac/Capture.swift and mac/App.swift |
| HTTP protocol and pointer events | mac/Server.swift and mac/Input.swift |
| Browser interface for the original app | mac/viewer.html |

### Interface behavior

The wallpaper uses a cached low-resolution copy for the frosted surfaces. Live preview uses translucent overlays so the UI never copies a camera frame to blur it. Single-view transitions take 200 ms when system animation is enabled. Headset mode skips the transition. The controls stay in view when the floating panel is pinned. Android redraws on input, sensor updates while pinned, new frames and clock changes. The Web panel has its own refresh timer. The Mac companion uses NSVisualEffectView. Its [idle preview](mac.png) is an offscreen render, so system window decorations and blur can differ on a live display.

The Android IDs, Mac bundle ID and X-AirDesk-Control response header are preserved for compatibility. The Mac build copies both images into the app bundle. The browser requests them under the same session path as the viewer.

### Android apps

Android [limits activity launches on virtual displays](https://source.android.com/docs/core/display/multi_display/activity-launch). The Apps feature uses a non-daemon [Shizuku UserService](https://github.com/RikkaApps/Shizuku-API) in ADB mode. The API and provider dependencies are version 13.1.5. Android 11 is the minimum for this path. The main workspace retains its Android 9 minimum.

AppDeck queries only launcher activities, builds icons on a worker thread, and starts the chosen activity with ActivityOptions after Android checks the requested display. The service creates a 1152 × 720 non-secure, own-content-only display. Desk draws its TextureView into both eyes. The service validates the VYRA UID, accepts normalized single-pointer events and Back, and assigns the display ID internally. It exposes no generic shell command interface. Destroying the display also removes its content. Root mode is unsupported. The service relies on platform interfaces that can differ by OS version or vendor.

For an end-to-end check on a dedicated Android test device, start Shizuku and open Apps. Confirm that dismissing the grant leaves the rest of the workspace usable. Select Clock, authorize, select Timer, switch to Headset and press a different digit in each eye. Verify that both views agree. Close Clock, open Files and test Back. Drag a scrollable list in Settings without changing settings. Leave VYRA and verify that `adb shell dumpsys display` has no active VYRA Apps display. Revoke test access in Shizuku afterwards.

### Capture and transport

CameraRoom shares a rear-camera stream between the preview surfaces and a YUV reader. When shared preview configuration fails, tracking can continue without the preview. The CPU worker skips busy frames. The standard pointer uses depth as well as screen distance, a stable open hand to arm, 22 ms close evidence, 30 ms release evidence, edge rejection and palm-based dragging. Tune these on actual devices. They may miss short taps at low inference rates.

The Android runtime uses the [Google Hand Landmarker](https://developers.google.com/edge/mediapipe/solutions/vision/hand_landmarker) with VIDEO timestamps. The [official task asset](https://storage.googleapis.com/mediapipe-models/hand_landmarker/hand_landmarker/float16/1/hand_landmarker.task) has SHA-256 fbc2a30080c3c557093b5ddfc334698132eb341044ccee322ccf8bcf3607cde1. The Gradle dependency is com.google.mediapipe:tasks-vision:0.10.26. See the [upstream MediaPipe license](https://github.com/google-ai-edge/mediapipe/blob/master/LICENSE) and review third-party notices before distribution.

The Mac captures one display via [Apple ScreenCaptureKit](https://developer.apple.com/documentation/screencapturekit/capturing-screen-content-in-macos). HTTP binds to 127.0.0.1:8765. [Android reverse port forwarding](https://developer.android.com/develop/ui/views/layout/webapps/access-local-server) makes the same loopback endpoint accessible on a USB phone. The protocol is deliberately local. No TLS, LAN discovery, Wi-Fi support, audio, arbitrary text injection or internet relay is included. A session code is a bearer capability. Other processes on the paired devices that know it can access the stream. Use only on trusted devices. Never expose this port on a public network.

For a given eight-digit code, GET /CODE/ serves the browser UI, GET /CODE/status gives session status and GET /CODE/frame.jpg supplies the most recent JPEG with an ETag. Input uses POST /CODE/input?type=click&x=0.5&y=0.5 or down/move/up, scroll with dy, or key with an allowlisted navigation key. Input is off by default. The server releases a held mouse button after two seconds without an update. Capture targets 30 Hz and up to 1440 pixels on the long edge. Android fetches at most 20 frames/s. These are limits, not measured rates.

## What was tested

The Apps panel was tested on an API 36 ARM64 emulator with Shizuku 13.6.0. Google Clock, Files and Settings opened in the panel. Both eyes accepted taps on the same timer, a stopwatch updated live, a long press showed a tooltip and Settings accepted a scroll. The camera preview ran alongside Clock. Returning home released the display. Physical gestures, other Android versions, vendor restrictions and keyboard behavior need device testing.

The redesign was checked in the Android emulator and with a synthetic frame from the Swift server. An incomplete code kept the pairing dialog open. Completing it connected in view-only mode. The viewer script passed syntax checking and both image routes returned the expected content types. The browser interaction checks below predate the visual redesign.

- Standard and lab Gradle debug builds succeeded. Android signing verification passed. Both installed and launched on a new API 36 ARM64 emulator. The standard build passed lint with seven warnings including SDK/dependency age, orientation, JavaScript, backup and view construction.
- Camera2 virtual-room preview and MediaPipe JNI loaded. I visually inspected the single and two-eye layouts on the emulator. The emulator supplied no physical hand or headset.
- The Android client connected via adb reverse to the actual Swift server using tests/Bridge.swift. The decoded synthetic frame was 800×500 and the Android UI reported view-only. No personal screen capture or remote input was used.
- The Mac app built and passed local signing verification. The server was checked with synthetic data for expired code, input rejection, frame delivery and conditional fetches. The browser UI was separately tested with simulated inputs in Chrome. Browser fullscreen and the original Batash WebView remain unverified.
- Run the standard synthetic gesture tests from the project root with JDK 17.

```sh
mkdir -p app/build/hands-test
"$JAVA_HOME/bin/javac" --release 8 -d app/build/hands-test app/src/standard/java/dev/airdesk/vr/HandPointer.java tests/hands/HandPointerTest.java
"$JAVA_HOME/bin/java" -ea -cp app/build/hands-test dev.airdesk.vr.HandPointerTest
```

To repeat the connection test with no screen capture, stop live sharing, run these commands from the project root and enter the fixture code 13572468 in the Mac panel. The fixture runs for three minutes with no input enabled. A solid green frame is expected.

```sh
mkdir -p mac/.build
cp app/src/main/res/drawable-nodpi/{prism.png,dusk.jpg} mac/.build/
swiftc mac/Server.swift mac/Input.swift tests/Bridge.swift -o mac/.build/bridge
"$ANDROID_HOME/platform-tools/adb" reverse tcp:8765 tcp:8765
mac/.build/bridge
"$ANDROID_HOME/platform-tools/adb" reverse --remove tcp:8765
```

## Boundaries

One active floating panel and one hand. Head pinning uses angular sensor changes. There is no visual room map, positional tracking, lens distortion mesh or separate stereoscopic depth camera. The headset repeats the same video with adjustable horizontal alignment. The Web panel is a basic WebView, with no guarantee of protected video playback, login, or keyboard behavior. Native Mac interaction supports click, drag and scroll. The browser viewer additionally provides navigation keys. There is no translation, game, voice typing, cinema, recorder, or multilingual UI. Live ScreenCaptureKit permission, macOS control, tracking quality, loss behavior and thermal performance require hardware validation.
