# VYRA

**VYRA** turns your Android phone into a floating 3D workspace. Open YouTube, watch movies from your phone, run your Android apps in side-by-side windows, and view your Mac or PC screen in virtual space — using just your hands or your phone screen.

---

## Download APK

- **Latest APK (Direct Download):** [Download latest VYRA APK](https://github.com/web-enthusiast-prottoy/VYRA/releases/latest)
- **All Releases:** [GitHub Releases](https://github.com/web-enthusiast-prottoy/VYRA/releases)

> **Requirements:** Android 9 or newer (`Android 11+` is recommended to open other installed phone apps). Built-in **YouTube**, **Local Cinema**, **360° Worlds**, and **Mac/PC Streaming** work on every supported phone right away.

### Automatic Updates
VYRA checks GitHub Releases automatically so you don't have to keep downloading updates manually:
1. Open VYRA and tap **Video & Updates** on the start screen.
2. Tap **Check for updates** anytime to download and install the latest version right over your current app.

---

## How to Use VYRA

### 1. Choose How You Want to View
On the start screen, choose one of two modes:
- **Enter VR Headset** — Split-screen 3D mode for any phone VR headset or cardboard viewer.
- **Use Without Headset** — Full-screen spatial view right on your phone screen (works in portrait or landscape).

### 2. Quick Hand Setup (First Time)
Keep the rear camera uncovered in a lit room. On your first launch, VYRA walks you through a short 4-step setup:
1. **Show your hand** — Hold your hand in front of the rear camera until the fingertip pointer appears.
2. **Aim** — Point at the glowing targets.
3. **Pinch to click** — Tap your thumb and index finger together like a quick pinch.
4. **Pinch & drag** — Hold a pinch and slide across the bar.

VYRA automatically tunes pinch sensitivity to match your hand. You can re-run **Recalibrate hand & pinch** anytime under **Hand Tracking & Camera**.

### 3. Hand Gestures & Window Controls
- **Click / Tap:** Quick pinch (touch thumb and index finger together, then release).
- **Swipe or drag** by moving as soon as your thumb and index finger meet. Keep them together while moving, then open them to release.
- **Move All Apps** by dragging the white bar below the launcher tabs. The grid, tabs and status strip move together. Swipe across the icons to change pages. Recenter to bring the launcher back.
- **Move a Window:** Pinch and hold the **bar under any window**, place it closer or farther in your room, and release.
- **Resize a Window:** Drag any **corner handle** to scale the window cleanly while keeping app text and layout crisp.
- **Window Tools (Tilt / Close / Recenter):** Look at or hover over a window to open its action button and adjust tilt or layout.
- **Open More Apps Without Closing Existing Ones:** Show your **open palm** to bring up the app launcher. Open apps stay visible in the background, and new windows slide into open space next to them.
- **Floating Keyboard:** Appears automatically when typing and can be moved or resized anytime.

---

### 4. Hands-free commands

Go to **Workspace → VYRA Voice**, download the speech model, turn on Voice and allow microphone access.

- **V sign** opens one command when hand tracking is on. Spread your index and middle fingers and fold the others for about half a second. Lower the sign before using it again.
- **Hey VYRA** is optional. Turn it on to listen locally while the VR workspace is in focus. Say “Hey VYRA, open YouTube” or say “Hey VYRA” and wait for Listening. Back or Stop disarms the mic. Use the rearm control to resume standby.
- **Spoken replies** gives feedback for single commands. Download the optional 16.7 MiB English voice and tap **Preview voice** to hear it. Bengali and unsupported English words use an installed offline Android voice when available. Continuous conversation gives visual feedback.

## Features

### Built-in YouTube & Local Cinema
- Open **YouTube VR** directly inside your space — no extra permissions needed.
- Open **Local Cinema** to pick and watch videos stored on your phone.

### Phone Apps in Floating Windows (Android 11+)
Want to open WhatsApp, Chrome, Discord, or other installed phone apps inside VYRA?
- Expand **App Windows** on the start screen and tap **Pair Wireless debugging** (step-by-step on-screen pairing over Wi-Fi), or connect via optional **Shizuku**.

### Live 360° Worlds & Spatial Sound
- Switch seamlessly between **Real world** (camera passthrough) and immersive 360° environments (*Lake*, *Moon*, *Dunes*, and 4K panoramic worlds).
- Includes ambient world sound with a quick **Mute / Sound On** toggle.

### Mac & Windows PC Screen Streaming
1. Expand **Mac / PC Screen** on the start screen.
2. **For Mac (Interactive control — click, drag, scroll):** Run the Mac companion app ([mac/](mac/) or [Connect.command](Connect.command)) and enter the **8-digit code** shown on your Mac.
3. **For PC Screen Streaming:** Enter `usb` (over USB on port `47777`) or your computer's local Wi-Fi IP address (for example `192.168.1.20`).

---

## Helpful Tips

- **Low Light:** If the room is dark, VYRA shows a quick popup to turn on your phone's **Flashlight** (also available in **Settings → Flashlight**).
- **Steady Windows While Holding Phone:** Keep **Sticky world stabilization** turned **On** under **Hand Tracking & Camera** so windows stay anchored without shaking.
- **Camera Orientation Looks Wrong?** Enable **Flip camera 180°** or **Mirror camera left/right** under **Hand Tracking & Camera** if your left/right hand appears reversed.

---

## Build from Source

Requires **JDK 17** and **Android SDK Platform 36** (`minSdk 28`, `targetSdk 34`).

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
```

Built APK path: `app/build/outputs/apk/debug/app-debug.apk`

For the macOS companion app:

```sh
./mac/build.sh
```

---

## License

Licensed under the **GNU General Public License v3.0** — see [LICENSE](LICENSE) and [NOTICE](NOTICE).
