# VYRA

A local Android VR workspace with a native macOS screen companion. The standard build is independent of [Batash VR by P-Tanjim](https://github.com/P-Tanjim/batash-vr). A separate optional lab build accepts source recovered from version 0.26. Neither package replaces Batash VR.

![VYRA on the Android emulator](docs/preview.png)

[Mac companion](docs/mac.png) · [Pairing panel](docs/mac-panel.png) · [Headset](docs/headset.png) · [Virtual camera](docs/live.png)

VYRA keeps the earlier AirDesk app identifiers, settings, and USB protocol. To upgrade a development build, use the same signing key. The Mac companion is locally signed and macOS may ask for permission again after an update.

## Start here

1. [Build the project](#build-from-source), then install `app/build/outputs/apk/debug/app-debug.apk` on an ARM64 Android 9+ phone. The APK is signed for development. A physical device was not used in these tests.
2. Launch VYRA in landscape. Touch works without camera access. Choose **Use camera** for one-hand control. Show your open hand, aim with your index finger and pinch thumb to index, then release. Drag the top of the panel to reposition it. Use **Pin** to anchor it to a viewing direction on phones with a rotation sensor. **Center** brings it back.
3. To use the Mac, connect one phone by USB with USB debugging enabled and authorize only your trusted computer. Double-click [Connect.command](Connect.command). This uses Android SDK Platform Tools and opens `mac/VYRA.app`. It does not install anything on the phone. The build script signs the app locally for your Mac architecture and requires macOS 13+.
4. Select a display and **Start sharing**. Grant macOS Screen Recording permission if prompted and reopen the app if required. On the phone choose **Mac → Pair Mac**, type all eight digits, and choose **Connect**. Set this up in single view before inserting the phone in a headset.
5. View-only is the default. **Allow remote control** on the Mac is optional and requires Accessibility permission. Use click mode for pointing and dragging, or toggle to scroll. A window on the selected screen can be operated by a paired viewer, so keep the code private. Stop sharing to invalidate it. Remove the forwarding with `./Connect.command disconnect` or unplug. Turn debugging off when finished.
6. Choose **Headset** on Android for side-by-side views. On Home the − and + adjust lens spacing. On other panels they resize the window. System Back exits headset mode. Notes are stored locally. Notes, pairing and URL entry use the system keyboard in a standard dialog.

[Architecture, tests and limitations](docs/ENGINEERING.md)

## Use the Mac from the existing Batash browser

With USB forwarding and sharing active, open the browser inside Batash VR and enter `http://127.0.0.1:8765/12345678/` with your current eight digits in place of 12345678. Include the protocol and final slash. The browser page offers mouse/touch, swipe scrolling and navigation keys. This route leaves the installed app unchanged. The code can appear in browser history. Stop sharing when done.

This is a compatibility path inferred from the 0.26 manifest and WebView implementation. It was tested in desktop Chrome with mock frames, **not inside Batash**. It does not use Batash's built-in PC button. The **Web** panel in VYRA itself accepts HTTPS sites. Use its dedicated **Mac** panel for this connection.

## Build from source

Open this directory as an Android Studio project, or use JDK 17 with Android SDK platform 34 and build tools 34.0.0. Google Maven and Maven Central are needed on the first build. The Mac build requires the Xcode command-line tools. The commands below assume macOS and a registered JDK 17.

```sh
export ANDROID_HOME="$HOME/Library/Android/sdk"
export JAVA_HOME="$(/usr/libexec/java_home -v 17)"  # or your own JDK 17
./gradlew :app:assembleDebug :app:lintDebug
./mac/build.sh
```

The Gradle output is app/build/outputs/apk/debug/app-debug.apk. For the optional local comparison, keep BatashCore next to the Android project directory, then run `./gradlew -PbatashCore=true :app:assembleDebug`. Copy each output before building another variant. The lab package is dev.airdesk.vr.lab. Review [upstream terms](https://github.com/P-Tanjim/batash-vr/blob/main/LICENSE.md) before using recovered material. Do not distribute modified Batash builds without the author's permission.

This repository contains the independent project only. It omits the lab, prebuilt binaries and caches. Run the build commands to generate the app bundles.
