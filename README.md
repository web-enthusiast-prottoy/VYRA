# VYRA

A spatial Android VR workspace built on **OpenGL ES 3.0**, **CameraX + MediaPipe GPU hand tracking**, **Shizuku multi-window Android apps**, **360° environments**, and **Mac / Windows PC screen streaming**.

Based on [Loomis-vr](https://github.com/redlife098/Loomis-vr) (GPL-3.0) with VYRA's native macOS companion ([mac/](mac/)), dynamic camera FOV calibration, orientation/mirror overrides, and a built-in interactive 4-step hand-tracking tutorial.

## Tracking in v0.10

- **Try without a headset** follows phone rotation in portrait and both landscape directions. **Start VR** keeps the split view in landscape. Leave camera flip and mirror off unless the camera needs correction.
- **Aim and pinch** by moving your hand in phone mode or looking at a target in headset mode. Enable **Aim with hand in headset** to use your hand in both. Pinch and hold a window’s lower bar to move it. Release to place the window. **Gather** explicitly brings all windows back.
- **Use ARCore when available** defaults on for new installations. The tutorial uses CameraX. Once it ends, compatible devices can install or update Google Play Services for AR. During a session, ARCore anchors keep placed windows attached to tracked surfaces or free space. Saved scans describe room geometry. Open windows and their physical anchors are session-only.
- **Visual estimate** uses OpenCV to track image features when ARCore is unavailable or disabled. It assumes a dominant surface about 2 m away and bounds translation to ±1 m per axis. **Rotation only** means translation is unavailable. Use textured surfaces in good light. The optional wide lens applies to CameraX.
- **Tracking diagnostics** shows mode, render FPS, successful hand detections versus inference attempts per second, last inference time and the normalized pinch gap. The gap is relative to palm size. Inference time excludes display and camera latency.
- The detector fuses normalized image and 3D distances, learns contact during the tutorial, and cancels held input after 240 ms of tracking loss. It retries on CPU if GPU inference fails or stays too slow. See [tracking checks](docs/TRACKING.md) for test results and limits.
- **Interactive 4-Step First-Launch Tutorial:** Automatically opens in **Real world** camera mode on first launch:
  1. **Show your hand** — detects your hand and lights up the fingertip dots.
  2. **Point & aim** — aim at the left and right glowing rings using the selected pointing mode.
  3. **Pinch to click** — tap thumb & index together on the glowing button.
  4. **Pinch & slide** — hold pinch and drag the knob past 65%.
  Includes **Flip 180°**, **Mirror**, and **Skip** controls on every step, and can be replayed anytime from the start screen or VR Settings.
- **Loomis-style Spatial UI:** Centered glass toolbar (Apps, Mac/PC, Environments, Settings, Exit), frosted glass panels with mipmap blur, 4-5-4 honeycomb app grid with two-layer parallax hover lift and tappable page dots, up to **3 simultaneous floating 3D app windows** with grab/depth bar (0.6–12 m), corner resize arc, cinema mode, palm-facing wrist menu, and optional ARCore room scanning/memory.
- **Environments:** Procedural GPU **Lake**, **Moon**, and **Dunes** shaders + 5 bundled 4K CC0 photo panoramas (**Forest**, **Meadow**, **Rocks**, **Winter night**, **Open sky**) + **Real world** passthrough with live **Environment Blend** bar.
- **Mac & Windows PC Streaming:**
  - Enter your **8-digit code** from [Connect.command](Connect.command) / `mac/VYRA.app` for interactive macOS control (click, drag, scroll).
  - Enter `usb` or a PC **IP address** (e.g. `192.168.1.20`) for Loomis-compatible H.264 TCP streaming on port `47777` (view-only).

## Build from source

Requires JDK 17 and Android SDK platform 36 (`compileSdk 36`, `minSdk 28`, `targetSdk 34`).

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

For the macOS companion app:

```sh
./mac/build.sh
```

## License

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).
