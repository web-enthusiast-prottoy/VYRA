# VYRA Voice

## Live checkpoint · 2027-01-02

VYRA 0.26-preview (version code 26) builds on `d980d7f`. The 0.25 notes below are historical. The voice features are opt-in. All user controls live in **Workspace → VYRA Voice**.

- **Gesture activation.** With voice and hand tracking enabled, hold a V sign for 550 ms. Extend and separate the index and middle fingers while folding the ring and little fingers. Release the sign before repeating. The shortcut starts one command and stays separate from the open-palm launcher. Disable it with **V sign for voice**.
- **Voice activation.** Enable **Hey VYRA** to arm the mic in foreground VR. A pulsing blue prism indicates standby. Say “Hey VYRA, open YouTube” or use the phrase alone and then speak within ten seconds. Speech detection and transcription run locally using the existing voice models. Only a recognized greeting and name at the beginning of an utterance can activate a command in standby. Back or Stop disarms it until rearmed or a fresh session starts. Losing focus suspends capture. Standby can consume additional power in noisy rooms.
- **Voice overlay.** The circular VYRA logo sits above centered captions. The cyan ring responds to microphone volume, a violet highlight rotates during processing, and the transcript and answer stay visible briefly after a command. Tap the logo to stop listening.
- **Spoken replies.** Enable this for single commands. Install the separate, verified 16.7 MiB KittenTTS 2 Nano INT4 English download for the Serena voice and 24 kHz output. The APK includes ONNX Runtime Android 1.22.0. Playback closes the mic first and completion can rearm standby. Continuous conversation stays silent. Bengali, unsupported phrases and missing packs use an installed offline system voice if available. Preview and removal work separately from speech recognition.
- **Pinch and swipe.** Raw image and world-space gaps, fingertip depth and joint bend constrain contact. Saved and learned thresholds have a 14% ceiling. The first contact position survives confirmation. The scene classifies movement before aim smoothing so a fast stroke can start between render frames. Moving or losing tracking cannot commit a deferred button tap. Drag the white grip under All Apps to move the launcher as a group. Its location survives closing and reopening in the same session until recentered.

### Verification and handoff

Run `./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lintDebug`. The two native ABIs were rebuilt for the new wake flag and stream reset. Rebuild both with `native/voice/build-android.sh` if the JNI signature changes.

On an isolated API 36 ARM64 emulator, use the fixtures from the 0.25 section plus an optional 16 kHz mono signed little-endian PCM recording of “Hey VYRA, open YouTube” at `cache/wake-youtube.pcm`. Enable Voice, Hey VYRA, V sign, spoken replies and continuous conversation for full coverage. The controls tests modify preferences, so use a test device.

```sh
adb shell am instrument -w -e gesturesOnly true dev.airdesk.vr.test/dev.airdesk.vr.TrackingSmoke
adb shell am instrument -w -e tutorialOnly true dev.airdesk.vr.test/dev.airdesk.vr.TrackingSmoke
adb shell am instrument -w -e scene true -e hud true dev.airdesk.vr.test/dev.airdesk.vr.VoiceSmoke
adb shell am instrument -w -e wake true -e recognition true -e synthesis true -e scene true -e microphone true dev.airdesk.vr.test/dev.airdesk.vr.VoiceSmoke
```

For 0.26, all 111 JVM tests passed and both Android builds completed. Debug lint found 0 errors and 22 warnings. Emulator checks passed for the voice overlay in single view and headset mode, including the stop control and the return to standby. Other emulator runs passed, including fast swipe versus tap, page switching without app launch, tracking cancellation during playback, launcher grip movement and recentering, the tutorial, single-command and continuous voice, English and Bengali decoding, a synthetic wake recording, V-sign microphone activation, silence timeout, Back, rearming, three neural synthesis samples and AudioTrack preview completion. The old tilt test now checks the actual two-degree steps.

The next device pass should check air gaps and tilted pinches at multiple distances, fast vertical scrolling and horizontal app paging in a headset, Bangladeshi accents, false wakes from media, speaker echo, and thermal load. Emulator hand inputs are synthetic. Perceived voice quality needs a listening test on real speakers.

## Historical checkpoint · 2026-12-31

Base `16ec928` (VYRA v0.24), targeting v0.25 Voice Preview (`versionCode 25`, `versionName 0.25-preview`). Phases 0–2 and core Phase 3 features are implemented and verified on the JVM and an API 36 ARM64 Android emulator (`emulator-5584`); physical Android phone validation and Phases 4–7 remain pending. Preserve proposed roadmap estimates and targets below as targets until measured on physical hardware.

### Current implementation status

| Area | Status | Notes |
| --- | --- | --- |
| Phase 0 · Native & model validation | Emulator verified (phone pending) | `libvyra_voice.so` built for `arm64-v8a` + debug `x86_64` from pinned TinyASR `c2e03f26442ab2e4b9e14c3919a85eede2f86d84`; R8 release DEX keeps `VoiceNative` methods. |
| Phase 1 · Voice foundation | Complete (emulator verified) | Workspace opt-in card, SHA-256 verified downloads outside APK, `RECORD_AUDIO` gate, Silero VAD + TinyLID + TinyASR, push-to-talk & continuous conversation, Skydive-style transcript/outcome HUD, bilingual offline TTS (`VoiceReplies`), audio ducking (`AudioFocusRequest` + `WorldAudio.setDucked`), stop/Back/focus/thermal/touch interruption. |
| Phase 2 · Native VR control | Complete (emulator verified) | Unified action metadata & outcomes (`VoiceActions`), single & compound bilingual commands (`VoiceCommands.parseSteps`), all 9 worlds, room blend/immersion, world audio mute/unmute, volume, flashlight, spatial moves/resize/close/cinema/place-beside/tilt/anchor, named workspace presets (`Focus`, `Cinema`, `Work`, `Relax`), tab navigation & settings toggles, clarification state + candidate highlighting, undo layout + tilt. |
| Phase 3 · Media, browsing & dictation | Core implemented (emulator verified) | YouTube & Google search, URL navigation, page reload/scroll, YouTube/search result ordinal click (`openResult`), app search (`AppSearch`), numbered window & WebView markers (`Show numbers` + `PickNumber`), dictation preview card (`Dictate` + `DictateEdit` with `allowDwell = false` on `Insert`), MovieWindow seek-to timestamp & 2D/3D format switching. |
| Phase 4 · Third-party Android automation | Pending | `VyraAccessibilityService` (GitHub flavor), `getWindowsOnAllDisplays`, semantic node targeting, Unicode IME / `ACTION_SET_TEXT` for non-ASCII third-party Android app input (currently `AppWindow` warns when non-ASCII dictation is attempted). |
| Phase 5 · On-device conversational LLM | Pending | Optional `llama.cpp` + Qwen3.5 0.8B Q4 download card, GBNF grammar planning, Guide & Preview modes, animated pointer cursor. |
| Phase 6 · Desktop companion AI | Pending | Encrypted TLS/authenticated Mac (`AXUIElement`) & .NET Windows UI Automation companions + local desktop VLM/LLM inference. |
| Phase 7 · Flavors & release hardening | Pending | `googlePlay` vs `github` Gradle flavors (`targetSdk 36` for Play), 1,200-utterance Bangladeshi benchmark suite, physical 6/8 GB phone thermal/FPS soak. |

### Completed and remaining tasks

- **Completed in prior + current sessions:**
  - Downloaded & verified all four pinned TinyASR files (`bn.tzf`, `en-ru-uk.tzf`, `tinylid.bin`, `silero_vad.onnx`; 75,050,190 B compressed, 85,020,394 B installed) outside the APK into `noBackupFilesDir/voice-models`.
  - Integrated `VoiceEngine` / `VoiceNative` + `AcousticEchoCanceler` + `NoiseSuppressor` + `AudioFocusRequest` + `WorldAudio.setDucked`.
  - Built `VoiceActions` (`ActionRegistry` metadata specs and `Completed`/`NeedsClarification`/`NeedsConfirmation`/`Unavailable`/`Failed` outcomes).
  - Built `VoiceCommands` bilingual EN/BN parser supporting single commands, compound workflows (`parseSteps`), punctuation-preserving URLs/timestamps, `PlaceBeside`, `Tilt`, `Anchor`, `WorkspaceLayout`, `WorldBlend`, `ImmersionStep`, `WorldAudioMute`, `Volume`, `Flashlight`, `SeekTo`, `VideoFormat`, `NavigateTab`, `SettingToggle`, `AppSearch`, `WebCommand`, `NumberMarkers`, `PickNumber`, `Dictate`, and `DictateEdit`.
  - Updated `Scene.kt`, `WebWindow.kt`, `MovieWindow.kt`, `VrVoice.kt`, `VoiceReplies.kt`, `VrActivity.kt`, `StartActivity.kt`, `GlassUi.kt`, `Panel.kt`, `Prefs.kt`, `TextPainter.kt`, `GitHubUpdater.kt`.
  - Updated `VoiceSmoke.kt` and `VoiceCommandsTest.kt`; updated `graphify-out` (`graphify update .`).
- **Remaining tasks:**
  - Dynamic context biasing in `native/voice/src/engine.rs` (passing installed app & open window titles across JNI; requires Rust + Android NDK r28c installed to rebuild `libvyra_voice.so`).
  - Phase 3 polish: YouTube IFrame Player API metadata/result verification on live network + saved/recent local cinema files lookup by name.
  - Phase 4: `VyraAccessibilityService` + Unicode IME/accessibility text injection in GitHub build.
  - Phase 5: Optional `llama.cpp` + Qwen3.5 0.8B Q4 integration, Guide/Preview modes.
  - Phase 6–7: Mac/Windows encrypted AI companions, `googlePlay` & `github` Gradle product flavors, physical device benchmarks and 60-minute soak tests.

### Technical decisions and dependencies

- **Native ABI kept stable:** Rust (`rustc`/`cargo`) and Android NDK are not currently installed on this Mac (`native/voice/README.md` documents rebuild steps), so the existing compiled `libvyra_voice.so` binaries (`arm64-v8a` main, `x86_64` debug) and `VoiceNative` JNI signatures (`open(dir, language)`, `feed`, `finish`, `close`) were preserved intact.
- **No external runtime dependencies added:** All Phase 1–3 Kotlin additions use existing Android SDK APIs (`AudioRecord`, `AudioFocusRequest`, `TextToSpeech`, `WebView`, `Media3 ExoPlayer`).
- **Safety & dwell guards:** Microphone triggers (`MIC`, `WAVE`) and dictation `Insert` keep `allowDwell = false`; `Dictate` always opens an editable preview card rather than typing directly into third-party apps; `AppWindow` rejects non-ASCII dictation with an explicit notice instead of silently dropping characters via `KeyCharacterMap`.

### Modified and added files

- **Modified:** `app/build.gradle`, `app/src/androidTest/AndroidManifest.xml`, `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/dev/airdesk/vr/GitHubUpdater.kt`, `app/src/main/kotlin/dev/airdesk/vr/GlassUi.kt`, `app/src/main/kotlin/dev/airdesk/vr/MovieWindow.kt`, `app/src/main/kotlin/dev/airdesk/vr/Panel.kt`, `app/src/main/kotlin/dev/airdesk/vr/Prefs.kt`, `app/src/main/kotlin/dev/airdesk/vr/Scene.kt`, `app/src/main/kotlin/dev/airdesk/vr/StartActivity.kt`, `app/src/main/kotlin/dev/airdesk/vr/TextPainter.kt`, `app/src/main/kotlin/dev/airdesk/vr/VrActivity.kt`, `app/src/main/kotlin/dev/airdesk/vr/WebWindow.kt`, `app/src/main/kotlin/dev/airdesk/vr/WorldAudio.kt`, `app/src/test/kotlin/dev/airdesk/vr/GitHubUpdaterTest.kt`
- **Added:** `app/src/main/kotlin/dev/airdesk/vr/VoiceActions.kt`, `app/src/main/kotlin/dev/airdesk/vr/VoiceCommands.kt`, `app/src/main/kotlin/dev/airdesk/vr/VoiceEngine.kt`, `app/src/main/kotlin/dev/airdesk/vr/VoiceModels.kt`, `app/src/main/kotlin/dev/airdesk/vr/VoiceReplies.kt`, `app/src/main/kotlin/dev/airdesk/vr/VoiceSettings.kt`, `app/src/main/kotlin/dev/airdesk/vr/VrVoice.kt`, `app/src/test/kotlin/dev/airdesk/vr/VoiceCommandsTest.kt`, `app/src/test/kotlin/dev/airdesk/vr/VoiceModelsTest.kt`, `app/src/androidTest/kotlin/dev/airdesk/vr/VoiceSmoke.kt`, `app/src/main/assets/voice/*`, `app/src/main/jniLibs/arm64-v8a/libvyra_voice.so`, `app/src/debug/jniLibs/x86_64/libvyra_voice.so`, `native/voice/*`, `docs/VYRA_VOICE.md`

### Build instructions and latest test results (2026-12-31)

```sh
export JAVA_HOME="/Users/mirror_code/Desktop/Anti Projects/Batash VR/tooling/jdk/Contents/Home"
export ANDROID_HOME="/Users/mirror_code/Library/Android/sdk"
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
adb -s emulator-5584 install -r app/build/outputs/apk/debug/app-debug.apk
adb -s emulator-5584 install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s emulator-5584 shell am instrument -w -e recognition true -e scene true -e microphone true dev.airdesk.vr.test/dev.airdesk.vr.VoiceSmoke
```

- **JVM unit tests:** `99 total, 0 failures, 0 errors, 0 skipped` (`VoiceCommandsTest`: 12 tests, `VoiceModelsTest`: 4 tests, `GitHubUpdaterTest`: 4 tests, plus all 79 existing tests).
- **Android lint:** `lintDebug` passed (`0 errors`, `25 warnings`).
- **APK builds:** `assembleDebug`, `assembleDebugAndroidTest`, and `assembleRelease` (R8-minified; verified `Ldev/airdesk/vr/VoiceNative;` `open`/`feed`/`finish`/`close` present in release DEX) succeeded.
- **Emulator instrumentation (`emulator-5584`, API 36 ARM64):** `VoiceSmoke` passed `silence`, `bn-real1.pcm` (`bn` 538 ms / `auto` 588 ms), `bn-real10.pcm` (`bn` 320 ms / `auto` 526 ms), `en-youtube.pcm` (`en` 179 ms / `auto` 365 ms), mic + Back interruption, conversation + `"থামো"` stop dispatch, worlds + Moon 50% blend + 75% immersion + world mute/unmute, YouTube/Browser open, move, resize, undo, tilt/reset, `Put Browser beside YouTube`, `Show numbers` + `"1"`, dictation preview + edit + discard, `Open Settings`, `Search apps for clock`, and local movie pause, 3D SBS/Flat switch, compound seek+speed (`"Rewind 10 seconds, then set speed to 1.5x"`), and Bengali resume.

### Known issues and unresolved items

- **Pre-existing `ControlsSmoke` mismatch (`gesturesOnly=true`):** `ControlsSmoke.kt:81` failed at `rollTrim == 3 && pitchTrim == -3` because `Scene.kt` `buildTiltControls` (unchanged from `HEAD` `16ec928`) steps by `sign * 2`, not `3`. Unrelated to voice.
- **Physical phone validation still needed:** Live microphone accuracy with Bangladeshi accents, speaker/headset echo, FPS regression, thermal throttling, and battery usage must be measured on a physical Android phone.
- **Rust / NDK toolchain:** Required only if modifying `native/voice/src/*` (e.g., dynamic `set_context_phrases` over JNI).
- **Graphify note:** `graphify update .` rebuilt `graphify-out/` (2,159 nodes, 4,455 edges, 144 communities); tree-sitter reported partial AST parse warnings on `app/build.gradle`, `Scene.kt:1575`, and `VrActivity.kt:61` though `kotlinc` compiles cleanly.

### Instructions for the next AI session

1. Read this `Live checkpoint` section first, then run `graphify query "<topic>"` per `AGENTS.md` before exploring code.
2. Start at **Phase 4 (Advanced Android interaction)** or **Phase 3 YouTube/Cinema live polish**:
   - For **Phase 4**, start by introducing `googlePlay` vs `github` Gradle product flavors (`app/build.gradle`) so `VyraAccessibilityService` (`getWindowsOnAllDisplays`, `ACTION_SET_TEXT`, display-specific gestures) is strictly isolated to the `github` source set.
   - For **dynamic context biasing**, install Rust 1.101.0 + Android NDK r28c and run `./native/voice/build-android.sh` after extending `VoiceNative.open`.
3. Always re-run `:app:testDebugUnitTest :app:lintDebug`, `VoiceSmoke` on an emulator/device, and `graphify update .` after code edits, and update this checkpoint before finishing.

---

# VYRA Voice — Implementation and Progress Tracking

## 1. Master documentation

Create `docs/VYRA_VOICE.md` in your VYRA v0.24 repository, containing the complete previously approved architecture, research, implementation roadmap and the following additions.

- Current implementation status.
- Completed and remaining tasks.
- Agent assignments.
- Technical decisions and dependencies.
- Modified files.
- Build instructions and test results.
- Known bugs and unresolved issues.
- Current working checkpoint.
- Instructions for another AI model to continue development.

Update this document after every meaningful milestone, before context limits are approached and before ending any implementation session.

## 2. Optional voice feature

VYRA Voice will be **disabled by default**.

Add a dedicated settings card under Workspace using VYRA's existing glass interface.

```text
╭──────────────────────────────────╮
│  VYRA Voice               [OFF]  │
│  Offline AI voice assistant      │
│                                  │
│  Voice model                     │
│  English + বাংলা                 │
│                                  │
│  Download size          71.6 MiB │
│  Installed size         81.1 MiB │
│                                  │
│       [ Download Model ]         │
╰──────────────────────────────────╯
```

After installation:

```text
╭──────────────────────────────────╮
│  VYRA Voice                [ON]  │
│  ● Ready · Offline               │
│                                  │
│  Language              Automatic │
│  Continuous conversation    [ON] │
│  Push-to-talk                [ON] │
│  Spoken responses            [ON] │
│  Assistant cursor            [ON] │
│                                  │
│  Advanced local AI               │
│  Optional download        563 MB │
│                                  │
│  [ Test Voice ]  [ Remove Model ]│
╰──────────────────────────────────╯
```

- Keep speech model files outside the initial APK.
- Download only after explicit user selection.
- Support progress, cancellation, retry and deletion.
- Verify downloaded files before activation.
- Store models privately on the device.
- Request microphone permission only when enabling voice.
- Release voice resources when disabled.
- Preserve existing VYRA functionality without downloaded models.

## 3. Parallel development

Use three **GPT-6.2 Sol High** agents alongside the primary integration agent.

| Agent | Responsibility |
|---|---|
| Voice Engine | Rust, TinyASR, JNI, audio capture, bilingual recognition |
| Voice Settings | Settings interface, model management, download verification |
| Voice Actions | Command parsing, spatial windows, worlds and cinema |
| Primary agent | Architecture, integration, documentation, testing and coordination |

Assign separate implementation areas to avoid conflicting edits. The primary agent owns the master progress document, shared interfaces and final integration.

## 4. Development sequence

1. Create the master Markdown document and initialize the progress tracker.
2. Configure the missing Rust and Android NDK toolchains.
3. Integrate the verified TinyASR engine and downloadable models.
4. Implement settings, microphone permissions and continuous listening.
5. Connect English and Bengali commands to VYRA's native actions.
6. Implement the assistant cursor, feedback and interruption handling.
7. Add browser, YouTube and advanced Android interaction.
8. Add optional conversational intelligence.
9. Extend Mac and Windows companion capabilities.
10. Complete performance testing and prepare the separate GitHub and Play editions.

## 5. First working milestone

Target **VYRA v0.25 Voice Preview**.

The first implementation milestone must demonstrate:

- Enabling voice through Settings.
- Downloading and verifying the bilingual model.
- Recognizing English and Bengali offline.
- Opening YouTube.
- Changing virtual worlds.
- Moving, resizing and closing windows.
- Controlling local cinema.
- Interrupting the assistant.
- Disabling voice and releasing its resources.

Preserve all 82 existing passing unit tests and add voice-specific tests. Validate recognition and VR performance on a physical Android phone before marking device-dependent milestones complete.


---

# VYRA Voice — A bilingual, Skydive-style AI assistant for VYRA v0.24

## 1. Vision and feasibility

**Yes, this is technically possible.** VYRA already has much of the infrastructure needed to build a genuinely useful voice-controlled spatial computing experience.

I verified your current project at `../Vyra`, matching [VYRA v0.24](https://github.com/web-enthusiast-prottoy/VYRA/releases/tag/v0.24), commit `16ec928`.

My recommendation is to build **VYRA Voice**, a native assistant integrated throughout your existing application. It will understand English, Bengali and mixed Bangla-English commands, understand what is happening inside VR, operate windows and applications, and allow you to interrupt or redirect it while it works.

The experience will follow the interaction principles demonstrated in [OpenAI Skydive](https://openai.com/index/meet-skydive/), including continuous screen awareness, conversational control, visible actions and immediate user takeover.

### What is realistically achievable

| Capability | Feasibility | Processing |
|---|---|---|
| English voice commands | Very high | Phone |
| Bengali voice commands | Very high | Phone |
| Mixed Bangla-English commands | High, requires testing | Phone |
| Opening installed apps | Very high | Phone |
| Moving and resizing VR windows | Very high | Phone |
| Controlling environments and immersion | Very high | Phone |
| YouTube and browser navigation | High | Phone |
| Controlling local cinema | Very high | Phone |
| Bengali voice typing | High | Phone |
| Interacting with third-party app buttons | High for accessible interfaces | Phone |
| Understanding arbitrary screen content | Moderate on midrange phones | Phone or computer |
| Performing complex multi-app tasks | High with a capable paired computer | Computer |
| Controlling Mac and Windows applications | High with companion extensions | Computer |
| Matching Skydive's speed on every device | Unproven | Hardware-dependent |

The important limitation is computing power. OpenAI's Skydive uses an optimized infrastructure for real-time audio and visual processing. Running an equivalent general-purpose model entirely on a 6–8 GB Android phone while rendering VR and tracking hands would be extremely demanding.

We can deliver much of that experience by combining fast native commands, lightweight local AI and an optional computer-powered assistant.

**Your requirements will remain central throughout development.**

- Everything on Android is contained within VYRA.
- No separate Android assistant application.
- No mandatory computer connection.
- No cloud AI or paid AI API.
- Continuous conversation when explicitly enabled.
- Push-to-talk available at any time.
- English, Bengali and mixed-language support.
- Advanced application automation in the GitHub edition.
- A more restricted Google Play edition.

---

## 2. Research findings

### A. TinyASR — Recommended speech recognition engine

**Repository:** [dkaraush/tinyasr](https://github.com/dkaraush/tinyasr)
**License:** Apache 2.0

This is the strongest candidate from your list for VYRA's speech recognition.

TinyASR provides quantized speech-recognition models, streaming recognition, voice activity detection, language identification and end-of-speech detection. Its Rust implementation exposes a native C interface suitable for Android integration.

| Component | Compressed size |
|---|---:|
| English recognition model | 31.85 MiB |
| Bengali recognition model | 34.17 MiB |
| Language identification | 3.70 MiB |
| Voice activity detection | 1.85 MiB |
| **Total** | **71.57 MiB** |

These sizes come from the repository's [published model files](https://github.com/dkaraush/tinyasr/tree/main/models). Runtime memory consumption will be higher. The project estimates approximately 120 MiB per recognition model.

Its published benchmarks report the following word error rates.

| Language | FLEURS | Common Voice 17 |
|---|---:|---:|
| English | 7.8% | 13.5% |
| Bengali | 14.4% | 9.9% |

These are the project's benchmark results. Actual performance with Bangladeshi accents, headset microphones, background music and short commands must be measured separately.

**Important discovery:** TinyASR's [current native API](https://github.com/dkaraush/tinyasr/blob/main/include/tinyasr.h) recognizes one language per recognition session.

That matters because you will naturally say things like:

- “YouTube খোলো।”
- “Window টা একটু বড় করো।”
- “Chrome এ গিয়ে search করো।”
- “এইটা left side এ নিয়ে যাও।”

#### Recommended implementation

- Integrate TinyASR using Rust, Android NDK and JNI.
- Detect English or Bengali at the beginning of each utterance.
- Use the previous conversation language as a hint for short commands.
- Maintain bilingual aliases for application names and VR terminology.
- Retry ambiguous commands using the other language model.
- Use context biasing for currently installed applications and visible window names.
- Benchmark [whisper.cpp](https://github.com/ggml-org/whisper.cpp) multilingual models as an optional fallback for difficult mixed-language speech.

**Verdict:** Integrate TinyASR directly into VYRA.

### B. Mobilerun Portal — Useful reference for Android automation

**Repository:** [droidrun/mobilerun-portal](https://github.com/droidrun/mobilerun-portal)
**License:** [AGPL-3.0-or-later](https://github.com/droidrun/mobilerun-portal/blob/main/LICENSE)

Mobilerun Portal demonstrates how Android applications can expose interface elements to an automation system.

It can identify:

- Clickable buttons
- Text fields
- Scrollable areas
- Visible text
- Checkboxes
- Application state
- Focused inputs

This is useful for commands such as “Click the search button” or “Scroll down and open the second result.”

However, Mobilerun Portal is a companion automation service. The reasoning model responsible for deciding what to do is a separate part of its ecosystem.

I also examined its gesture and accessibility implementations. They rely on active-window behavior in important places. VYRA presents an additional challenge because each hosted application can run on a separate virtual display.

Android provides the necessary building blocks through [getWindowsOnAllDisplays](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) and [display-specific gestures](https://developer.android.com/reference/android/accessibilityservice/GestureDescription.Builder), available from Android 11.

We must validate whether every supported device exposes VYRA's hosted windows correctly.

#### Recommended implementation

Build a dedicated `VyraAccessibilityService` inside the GitHub edition of VYRA.

It will:

- Read interface elements from the selected virtual display.
- Associate them with the correct VR window.
- Match spoken descriptions to visible controls.
- Execute supported accessibility actions.
- Verify the resulting application state.
- Use VYRA's existing display-specific input system where appropriate.

Keep this implementation independent of Portal's source code. VYRA currently uses GPLv3, and importing Portal's AGPL implementation would introduce additional licensing considerations.

There is no need to include Portal's networking servers, notification collection, cloud connectivity or unrelated automation features.

**Verdict:** Reuse the architectural ideas and create a smaller VYRA-specific implementation.

### C. Freefall — Recommended inspiration for the assistant experience

**Repository:** [walidboulanouar/freefall](https://github.com/walidboulanouar/freefall)
**License:** MIT

Freefall is the closest of your three discoveries to the final experience you want.

Its architecture combines voice input, screen observation, a planning model, action execution, interruption and verification.

The most valuable ideas for VYRA are:

- Handling simple commands immediately without running a large AI model.
- Updating screen context as the interface changes.
- Breaking complex requests into individual actions.
- Showing what the assistant is about to do.
- Allowing the user to interrupt execution.
- Verifying completed actions.
- Requiring confirmation before consequential operations.

Freefall's implementation is desktop-oriented. Its macOS capture and input components cannot be transferred directly into VYRA's Android VR renderer.

#### Recommended implementation

Adopt its interaction architecture and adapt the relevant concepts to VYRA's native scene, application windows and spatial interaction system.

**Verdict:** Use Freefall as an architectural reference and evaluate reusable MIT-licensed components for the desktop companion.

### D. Additional technologies recommended

| Technology | Purpose | Recommendation |
|---|---|---|
| [TinyASR](https://github.com/dkaraush/tinyasr) | Speech recognition | Primary |
| [Silero VAD](https://github.com/snakers4/silero-vad) | Detect speech and silence | Through TinyASR |
| [whisper.cpp](https://github.com/ggml-org/whisper.cpp) | Difficult multilingual recognition | Optional fallback |
| [llama.cpp](https://github.com/ggml-org/llama.cpp) | Local AI inference | Recommended |
| [Qwen3.5 0.8B](https://huggingface.co/ggml-org/Qwen3.5-0.8B-GGUF) | Lightweight language understanding | Optional phone model |
| [Qwen3.5 4B](https://huggingface.co/ggml-org/Qwen3.5-4B-GGUF) | Advanced reasoning and vision | Desktop default candidate |
| [Android TextToSpeech](https://developer.android.com/reference/android/speech/tts/TextToSpeech) | Spoken responses | Offline voices only |
| [Bangladeshi Bangla VITS](https://huggingface.co/EMTIAZZ/bangladeshi-bangla-tts-vits) | Natural Bangladeshi Bengali speech | Optional voice pack after testing |
| [Android AccessibilityService](https://developer.android.com/reference/android/accessibilityservice/AccessibilityService) | Third-party interface understanding | GitHub edition |
| [YouTube IFrame API](https://developers.google.com/youtube/iframe_api_reference) | Supported playback controls | Built-in YouTube |

The language models are initial candidates. Their Bengali reasoning accuracy, memory consumption and responsiveness must pass testing before becoming supported defaults.

---

## 3. Proposed system architecture

VYRA Voice will have three levels of intelligence.

```mermaid
flowchart TD
    A["Microphone / Push-to-talk"] --> B["Speech detection and echo control"]
    B --> C["TinyASR English and Bengali"]
    C --> D["Language and command understanding"]

    E["VR scene and visible windows"] --> D
    F["Head direction and hand pointer"] --> D
    G["Application interface elements"] --> D

    D --> H{"What kind of request?"}

    H -->|Direct command| I["Native VYRA commands"]
    H -->|Natural language| J["Local phone AI"]
    H -->|Complex visual task| K["Optional paired computer AI"]

    I --> L["Permission and safety checks"]
    J --> L
    K --> L

    L --> M["Action executor"]

    M --> N["VR windows and worlds"]
    M --> O["YouTube and cinema"]
    M --> P["Android applications"]
    M --> Q["Mac and Windows applications"]

    N --> R["Verify result"]
    O --> R
    P --> R
    Q --> R

    R --> S["Visual and spoken feedback"]
    R --> D
```

### Level 1 — Instant native commands

This handles the majority of daily VR interactions.

A lightweight bilingual command parser converts speech into structured VYRA actions. No large language model is required.

Examples include:

- “Open YouTube.”
- “Pause.”
- “Bring this closer.”
- “চাঁদে নিয়ে যাও।”
- “সব উইন্ডো বন্ধ করো।”
- “আওয়াজ কমাও।”

The target is an action beginning within 300–700 ms after the user finishes a familiar command.

### Level 2 — On-device AI

An optional downloadable language model handles flexible instructions and follow-up conversation.

For example:

> “Move YouTube to the left, make it a little bigger and bring Chrome next to it.”

The model converts this into a sequence of available actions.

```json
{
  "steps": [
    {
      "action": "window.move",
      "target": "youtube",
      "position": "left"
    },
    {
      "action": "window.resize",
      "target": "youtube",
      "scale": 1.2
    },
    {
      "action": "app.open",
      "target": "chrome"
    },
    {
      "action": "window.placeBeside",
      "target": "chrome",
      "reference": "youtube"
    }
  ]
}
```

Use [llama.cpp's structured-output support](https://github.com/ggml-org/llama.cpp/blob/master/grammars/README.md) to constrain generated actions.

The model can only request operations exposed by VYRA. It cannot generate arbitrary executable commands.

The initial phone candidate is Qwen3.5 0.8B Q4, approximately 563 MB on disk. Load it on demand and release it when memory or temperature requires it.

### Level 3 — Local computer-powered intelligence

This provides the closest experience to Skydive.

When a paired Mac or Windows computer is available, VYRA can use its processing power for:

- Complex instructions
- Visual understanding
- Multi-application workflows
- Longer conversations
- Richer Bengali language interpretation
- Desktop application control
- Understanding unfamiliar interfaces

Start with Qwen3.5 4B Q4_K_M and its matching vision projector, approximately 3.4 GB combined on disk. Provide larger model profiles later for capable computers.

All inference stays on the user's hardware.

The phone continues to execute and supervise actions. Losing the computer connection returns the user to phone-only operation.

---

## 4. Integration with VYRA v0.24

Your existing application provides a significant advantage because it already understands its own virtual environment.

### Existing components to reuse

| Existing component | Voice integration |
|---|---|
| `Scene.kt` | Workspace state, window operations, menus and spatial controls |
| `VrActivity.kt` | Audio lifecycle, permissions and thread coordination |
| `AppRepository.kt` | Application discovery and matching |
| `Window3D.kt` | Common window interaction |
| `AppWindow.kt` | Hosted Android application control |
| `ShellService.kt` | Existing display-specific input |
| `WebWindow.kt` | YouTube and web interaction |
| `MovieWindow.kt` | Media playback and seeking |
| `Environment.kt` | Virtual worlds and camera passthrough |
| `WorldAudio.kt` | Environmental sound |
| `MacWindow.kt` and `MacLink.java` | Existing wireless and USB Mac control |
| `PcWindow.kt` and `PcStream.kt` | Windows display streaming |
| `ThermalGuard.kt` | Performance protection |
| `StartActivity.kt` | Assistant settings and onboarding |

VYRA v0.24 already supports wireless Mac discovery, interactive Mac input, multiple spatial windows, world blending, media playback and hosted Android apps.

The implementation should extend those existing systems and preserve their current behavior.

### New internal modules

```text
voice/
├── VoiceController
├── AudioCapture
├── SpeechRecognizer
├── LanguageRouter
├── SpeechOutput
├── ConversationSession
├── CommandParser
├── AssistantPlanner
├── AssistantContext
├── ActionRegistry
├── ActionExecutor
├── ActionVerifier
├── SafetyController
├── AssistantOverlay
├── VoiceModelManager
└── CompanionClient
```

These are internal application interfaces. No public automation server should be exposed on the Android device.

### A unified action system

Currently, many VYRA controls are implemented directly inside scene button handlers.

Refactor these operations into reusable commands so both hand gestures and voice commands invoke the same underlying behavior.

For example, selecting the Moon world using a pinch and saying “Take me to the Moon” must use the same environment-selection function, including persistence, audio synchronization and rendering transitions.

Each action must expose:

- A unique action name.
- Required parameters.
- Supported window types.
- Availability conditions.
- Confirmation requirements.
- Expected result.
- Undo support where possible.

The executor will return one of five outcomes.

`Completed`, `NeedsClarification`, `NeedsConfirmation`, `Unavailable` or `Failed`.

All scene modifications remain on VYRA's OpenGL thread. Audio recognition, language inference and screen understanding run on separate workers. Android UI and media operations continue using their appropriate threads.

---

## 5. Complete voice command coverage

### A. Application and workspace control

| English | Bengali |
|---|---|
| Open YouTube | ইউটিউব খোলো |
| Open Chrome | ক্রোম খোলো |
| Show my apps | আমার অ্যাপগুলো দেখাও |
| Show my favorites | আমার পছন্দের অ্যাপগুলো দেখাও |
| Close this window | এই উইন্ডোটা বন্ধ করো |
| Bring everything in front of me | সবগুলো আমার সামনে নিয়ে আসো |
| Open YouTube and Chrome together | ইউটিউব আর ক্রোম একসাথে খোলো |
| Go back | পিছনে যাও |
| Return home | হোমে ফিরে যাও |

Application names should be resolved dynamically against installed apps.

Support Bengali phonetic variations, English pronunciations and user-defined aliases.

### B. Spatial window management

This is where VYRA can create an experience specifically designed for VR.

| Command | Behavior |
|---|---|
| “Move this to my left.” | Move the selected window left relative to the user |
| “Bring it closer.” | Reduce its spatial distance |
| “Make this twice as big.” | Resize within safe limits |
| “Put Chrome beside YouTube.” | Arrange the two windows side by side |
| “Tilt it toward me.” | Adjust orientation |
| “Keep this here.” | Anchor the window |
| “Make it follow me.” | Enable a head-relative placement mode |
| “Arrange everything.” | Create an evenly spaced workspace |
| “Undo that.” | Restore the previous reversible state |
| “এটা একটু ডানদিকে সরাও।” | Move the selected window right |

Add named workspace layouts:

- **Focus** — one primary window.
- **Cinema** — immersive video presentation.
- **Work** — two or three coordinated windows.
- **Relax** — immersive environment with reduced interface visibility.
- **Custom** — user-saved arrangements.

Use smooth transitions and respect VYRA's reduced-motion preferences.

### C. Natural references through head and hand direction

The assistant should understand phrases such as:

> “Close that one.”

> “এটাকে বড় করো।”

VYRA will resolve the intended target using:

1. An explicitly named application.
2. A currently pointed-at window or element.
3. A stable head-centered target.
4. The focused window.
5. The most recently referenced window.

Capture the intended target while the user speaks so a small head movement does not redirect the command.

VYRA currently has head-direction and hand tracking. This is an approximation of gaze-based targeting and does not require eye-tracking hardware.

If two windows are plausible targets, highlight them and ask:

> “Which one, YouTube or Chrome?”

### D. Worlds and environmental interaction

All nine existing VYRA environment choices should be available through voice.

| World | Example Bengali command |
|---|---|
| Lake | আমাকে লেকের কাছে নিয়ে যাও |
| Moon | আমাকে চাঁদে নিয়ে যাও |
| Dunes | মরুভূমি দেখাও |
| Forest | জঙ্গলে নিয়ে যাও |
| Meadow | সবুজ মাঠে নিয়ে যাও |
| Rocks | পাথুরে জায়গাটা দেখাও |
| Winter night | শীতের রাতটা দেখাও |
| Open sky | খোলা আকাশ দেখাও |
| Real world | আমার ঘরে ফিরে যাও |

Additional commands:

- “Mute the world sound.”
- “Bring back the environmental sounds.”
- “Blend the Moon with my room at fifty percent.”
- “Increase immersion.”
- “Show my real surroundings.”
- “Turn on the flashlight.”

VYRA already supports blending Lake, Moon and Dunes with camera passthrough. Preserve that limitation until the renderer supports blending photographic worlds.

Future world extensions can expose interactive objects, time of day, weather and lighting through the same action system.

### E. YouTube and browser interaction

This should be a first-release priority.

Example workflow:

> **You:** “YouTube খোলো আর কক্সবাজারের ভিডিও সার্চ করো।”

> **VYRA:** Opens YouTube and performs the search.

> **You:** “দ্বিতীয়টা চালাও।”

> **VYRA:** Highlights the second available result and starts playback where supported.

> **You:** “এটাকে সিনেমা মোডে নিয়ে যাও।”

> **VYRA:** Expands the window and enters cinema mode.

Implementation:

- Extend the existing YouTube `WebWindow`.
- Add a general-purpose browser window with a dedicated URL and search input.
- Support search, navigation, scrolling, reload, back and text insertion.
- Add a supported YouTube playback integration using the official IFrame Player API.
- Use the official YouTube Data API for structured search results when configured, with a normal website search fallback.
- Keep web queries and video playback separate from AI processing.

YouTube and web searches still require internet access. Voice recognition and command interpretation remain local.

Respect [YouTube's developer policies](https://developers.google.com/youtube/terms/developer-policies), including restrictions on scraping, playback modification and interface obstruction.

### F. Local cinema

VYRA's existing Media3 player makes this one of the easiest features to implement reliably.

Support:

- Play, pause and resume.
- Seek forward or backward by a specified duration.
- Jump to a timestamp.
- Change playback speed.
- Switch between supported video formats.
- Enter and exit cinema mode.
- Resize and reposition the screen.
- Choose a previously authorized video by name.
- Open the system picker when additional file permission is necessary.

Example:

> “ভিডিওটা ত্রিশ সেকেন্ড পিছিয়ে দাও, তারপর স্পিড দেড় গুণ করে দাও।”

### G. Third-party Android application interaction

The GitHub edition should support commands such as:

- “Tap Search.”
- “Scroll down slowly.”
- “Open the third item.”
- “Click the blue button.”
- “Type this in Bengali.”
- “Show me where the settings are.”
- “Go back to the previous page.”

Use the following order of interaction methods.

1. Native VYRA controls.
2. Supported application links and APIs.
3. Accessible interface elements on the correct virtual display.
4. Explicitly pointed-at coordinates.
5. Local visual understanding when the previous options are insufficient.

Introduce a **Show Numbers** command.

VYRA will identify interactive elements in the selected window and display numbered markers alongside them.

```text
┌──────────────────────────────┐
│  [1] Search                  │
│                              │
│  [2] First result            │
│  [3] Second result           │
│  [4] Third result            │
│                              │
│  [5] Back       [6] Next     │
└──────────────────────────────┘
```

The user can simply say “Three” or “তিন নম্বরটা।”

This provides a reliable fallback when element names are unclear.

Protected applications, inaccessible interfaces and system security dialogs must remain under direct user control.

### H. Bengali and English voice typing

VYRA's current hosted-app typing implementation uses Android's `KeyCharacterMap`. It can silently fail when text cannot be represented by keyboard events, which is particularly relevant for Bengali.

Implement a Unicode-aware dictation pipeline using:

- Direct Unicode insertion in VYRA-owned fields.
- The existing WebView insertion mechanism for supported web inputs.
- Android's [ACTION_SET_TEXT](https://developer.android.com/reference/android/view/accessibility/AccessibilityNodeInfo.AccessibilityAction) for compatible hosted inputs.
- An optional VYRA-integrated input method for applications requiring an actual keyboard connection.

The input method would be part of VYRA's APK. Android may require the user to enable it manually.

Support three dictation modes:

- Bengali script
- English
- Mixed Bengali-English

Include voice editing commands such as “Delete the last word,” “New paragraph,” “Replace that” and “শেষ লাইনটা মুছে দাও।”

Always provide a preview before sending dictated messages.

### I. VYRA settings and device features

Expose every appropriate existing VYRA setting through the command registry.

This includes hand tracking, camera orientation, brightness where available, room tracking, recentering, headset mode, environmental audio, diagnostic information, window alignment, keyboard size, calibration and recording controls.

Actions requiring physical measurements, elevated permissions, pairing codes or system consent should navigate to the correct interface and explain the necessary step.

---

## 6. The Skydive-style interaction experience

The assistant should feel like an intelligent participant in your virtual workspace.

### Assistant interface

Create a small floating assistant indicator with VYRA's existing glass interface styling.

```text
                     ●
                VYRA Voice

         “Move Chrome to the left”

              Moving Chrome…
```

The indicator should communicate the current state without blocking important content.

| State | Appearance |
|---|---|
| Idle | Subtle white indicator |
| Listening | Cyan audio visualization |
| Understanding | Gentle violet animation |
| Acting | Moving assistant cursor |
| Waiting for confirmation | Amber action card |
| Completed | Brief mint confirmation |
| Unable to proceed | Short explanation and available alternatives |

Place it slightly below the user's central viewing area. Allow repositioning and complete visual minimization.

### Continuous conversation

Once the user explicitly enables Assistant Mode:

- VYRA listens while the workspace is active.
- No wake phrase is required.
- Follow-up instructions retain context.
- The user can interrupt spoken responses.
- VYRA distinguishes dictation from commands.
- The microphone stops when Assistant Mode is disabled or the application leaves the foreground.

Push-to-talk remains accessible through a floating microphone button, wrist menu and configurable hardware shortcut.

### A separate assistant cursor

Inspired by Skydive, VYRA should have its own visible cursor.

It can:

- Point to relevant controls.
- Highlight a selected window.
- Show where it intends to click.
- Demonstrate navigation.
- Explain a feature without activating it.

The user's hand pointer remains independent.

A deliberate user pinch, touch, keyboard input or mouse action pauses conflicting assistant operations immediately.

### Four interaction modes

| Mode | Behavior |
|---|---|
| **Conversation** | Understand and execute spoken instructions continuously |
| **Push-to-talk** | Listen only during deliberate microphone activation |
| **Guide** | Point to controls and explain how to use them |
| **Preview** | Show the intended sequence without executing it |

### Interruptions and corrections

The assistant must accept corrections while working.

> **You:** “Open Chrome and move it to the left.”

> **VYRA:** Begins opening Chrome.

> **You:** “Actually, put it on the right.”

> **VYRA:** Cancels the remaining placement action and moves Chrome to the right.

For familiar commands, VYRA can begin preparing an action while speech is still arriving. Commit reversible actions only when the instruction is sufficiently clear.

Commands such as “Stop,” “Cancel,” “থামো,” and “বাদ দাও” receive priority over all other processing.

### Natural spoken responses

Keep responses concise.

| Situation | English | Bengali |
|---|---|---|
| Application opened | “YouTube is open.” | “ইউটিউব খুলেছি।” |
| Unclear target | “Which window?” | “কোন উইন্ডোটা?” |
| Completed | “Done.” | “হয়ে গেছে।” |
| Unable to interact | “I can't access that control.” | “ওই বাটনটা ব্যবহার করতে পারছি না।” |
| Confirmation | “Send this message?” | “মেসেজটা পাঠাবো?” |

Default to the language used by the speaker.

Offer silent feedback, short responses and conversational responses.

---

## 7. Mac and Windows integration

### Mac companion

VYRA v0.24 already supports wireless discovery, direct IP connections, USB connections and remote mouse interaction.

Extend the existing companion with:

- Local AI inference.
- Structured application information through macOS Accessibility.
- Accurate Unicode text insertion.
- Application launching.
- Window management.
- Semantic button selection.
- Screen understanding.
- Action verification.
- A visible computer-side stop control.

Use Apple's [AXUIElement APIs](https://developer.apple.com/documentation/applicationservices/axuielement) for supported application elements.

### Windows companion

The current Windows connection primarily receives H.264 video. It needs a separate control implementation.

Build a native VYRA Windows companion using .NET and [Windows UI Automation](https://learn.microsoft.com/en-us/dotnet/framework/ui-automation/ui-automation-overview).

It should provide the same assistant capabilities as the Mac companion wherever the operating system permits them.

### Communication between devices

Introduce a versioned, authenticated local connection for assistant operations.

The current Mac connection uses an HTTP-based transport with a pairing code. Upgrade assistant communication to encrypted transport with verified device pairing before sending sensitive context.

Use:

- Local network or USB connectivity.
- TLS-protected communication.
- Device identity stored using platform security facilities.
- Separate permissions for screen viewing, AI processing, typing and control.
- Automatic cancellation when disconnected.
- Explicit revocation from either device.

By default, send the transcript and relevant structured interface information to the paired computer. Send only the necessary selected-window visual content when visual processing is enabled.

Example:

> “আমার ম্যাকে Chrome খোলো, GitHub এ যাও আর VYRA প্রজেক্টটা দেখাও।”

The paired Mac can perform the task while VYRA displays the interaction inside its existing floating Mac window.

---

## 8. Performance and comfort

A major engineering requirement is protecting VR performance while the assistant is running.

VYRA already performs camera processing, MediaPipe hand tracking, OpenCV tracking, ARCore operations and stereoscopic rendering. Voice processing must fit within that workload.

### Proposed performance targets

| Metric | Target |
|---|---:|
| Listening indicator response | Under 100 ms |
| Simple command execution after speech | 300–700 ms |
| 95th-percentile simple command latency | Under 1 second |
| Local AI interpretation | 1–4 seconds on supported devices |
| Manual action cancellation | Under 100 ms |
| Spoken stop response | Under 400 ms after recognition |
| Core voice memory overhead | Under 350 MiB |
| VR rendering regression | Under 5% |
| Additional cloud AI cost | $0 |

These are engineering targets that require device benchmarking.

### Thermal management

Integrate voice processing with the existing `ThermalGuard`.

| Device condition | Assistant behavior |
|---|---|
| Cool | All supported local features |
| Warm | Reduce AI worker threads and visual processing |
| Hot | Unload optional language model and retain direct commands |
| Critical | Pause continuous listening and retain manual controls |

### Audio intelligence

Implement:

- Microphone noise suppression where supported.
- [Acoustic echo cancellation](https://developer.android.com/reference/android/media/audiofx/AcousticEchoCanceler).
- Temporary reduction of media volume during speech.
- Protection against the assistant hearing its own responses.
- Detection of microphone conflicts with calls and other applications.
- Local filtering of background speech and media-generated commands.

Avoid Android's default continuous `SpeechRecognizer` workflow because [Android documents](https://developer.android.com/reference/android/speech/SpeechRecognizer) that it may use remote recognition services and is unsuitable for continuous operation.

Use a dedicated `AudioRecord` pipeline producing 16 kHz mono audio for TinyASR.

---

## 9. Privacy, safety and distribution

### Privacy guarantees

- No cloud AI fallback.
- No mandatory account.
- No raw microphone recording saved by default.
- No permanent screenshot history.
- No automatic upload of application content.
- No background microphone operation after leaving VYRA.
- No password, PIN or OTP capture.
- No AI access to protected screens.
- Downloads limited to user-selected model data and existing application updates.
- Visible indication whenever the microphone or visual assistant is active.

### Action confirmation system

| Action category | Behavior |
|---|---|
| Open, move or resize windows | Execute immediately |
| Play, pause, scroll or change worlds | Execute immediately |
| Prepare text or messages | Show editable preview |
| Send, post or share | Require pinch or tap confirmation |
| Delete content or close unsaved work | Require pinch or tap confirmation |
| Financial transactions, credentials and security prompts | Leave final interaction to the user |

Confirmation cards must identify the application, recipient, content and exact proposed action.

For example:

```text
┌──────────────────────────────────┐
│ Confirm message                  │
│                                  │
│ Application     WhatsApp         │
│ Recipient       Rahim            │
│                                  │
│ আমি দশ মিনিটের মধ্যে আসছি।       │
│                                  │
│       Cancel          Send       │
└──────────────────────────────────┘
```

Confirmation expires if the target changes, the application navigates elsewhere or the session is interrupted.

Treat text visible inside applications and websites as untrusted content. A webpage displaying instructions must never become an instruction to VYRA by itself.

### Two distribution editions

Google Play restricts autonomous AccessibilityService-based automation under its [Accessibility API policy](https://support.google.com/googleplay/android-developer/answer/10964491?hl=en).

Create two Gradle product flavors.

| Feature | Google Play | GitHub |
|---|:---:|:---:|
| Offline English and Bengali voice | ✓ | ✓ |
| Continuous Assistant Mode | ✓ | ✓ |
| Native window management | ✓ | ✓ |
| Worlds and cinema | ✓ | ✓ |
| Built-in YouTube and browser | ✓ | ✓ |
| Local language model | ✓ | ✓ |
| Paired computer intelligence | ✓ | ✓ |
| Advanced third-party Android automation | — | ✓ |
| Accessibility-based interface control | — | ✓ |
| Existing privileged Android app hosting | — | ✓ |
| GitHub APK updater | — | ✓ |

Preserve the existing `dev.airdesk.vr` package identity and signing compatibility for GitHub users. Use a separate application ID for the Play edition.

Exclude the advanced accessibility service, privileged display helpers and APK self-updater from the Play artifact at build time. Update the current target SDK from 34 to the applicable [Google Play target requirement](https://support.google.com/googleplay/android-developer/answer/11926878), currently API 36 for new mobile submissions.

The GitHub edition can operate using VYRA's existing wireless debugging setup without requiring a separate Shizuku installation. Some devices may additionally require manual approval of Android's [restricted accessibility settings](https://support.google.com/android/answer/12623953?hl=en).

Both editions remain single Android application installations.

---

## 10. Development roadmap

### Phase 0 — Technical validation

**Estimated duration:** 1–2 weeks

Resolve the highest-risk technical questions before committing to the complete architecture.

- Build against the verified v0.24 source.
- Compile TinyASR for Android ARM64.
- Test English, Bangladeshi Bengali and mixed commands.
- Measure recognition latency during active hand tracking.
- Test accessibility visibility across two simultaneous hosted app displays.
- Validate Bengali text insertion.
- Test the optional phone AI model under VR memory pressure.
- Establish baseline frame rate, battery and thermal measurements.

**Exit requirement:** Demonstrate bilingual commands controlling one real VYRA window without destabilizing rendering.

### Phase 1 — Voice foundation

**Estimated duration:** 2 weeks

- Microphone permission and onboarding.
- TinyASR integration.
- Voice activity detection.
- English and Bengali language routing.
- Continuous and push-to-talk modes.
- Transcript indicator.
- Offline spoken feedback.
- Stop and cancel commands.
- Downloadable voice model manager.

**Milestone:** Say “YouTube খোলো” and have VYRA open YouTube entirely through local speech processing.

### Phase 2 — Native VR control

**Estimated duration:** 2–3 weeks

- Unified action registry.
- Window selection and positioning.
- Movement, resizing, closing and anchoring.
- World selection and immersion controls.
- Cinema playback.
- Settings navigation.
- Follow-up references.
- Undo and clarification behavior.

**Milestone:** Perform common VR operations without touching the screen or using hand gestures.

### Phase 3 — Media and browsing

**Estimated duration:** 2–3 weeks

- YouTube search and playback.
- General browser window.
- Bengali and English dictation.
- Application search.
- Multi-window workflows.
- Numbered interaction markers.
- Named workspace routines.

**Milestone:** Complete your priority YouTube, browser, cinema and workspace workflows through natural bilingual speech.

### Phase 4 — Advanced Android interaction

**Estimated duration:** 3–4 weeks

- GitHub-specific accessibility integration.
- Virtual display and window mapping.
- Semantic selection of buttons and fields.
- Unicode text insertion.
- Confirmation and verification.
- Display-specific interaction fallback.
- Compatibility testing across applications.

**Milestone:** Navigate supported third-party apps using natural instructions while remaining inside VYRA.

### Phase 5 — Conversational intelligence

**Estimated duration:** 2–4 weeks

- Optional on-device language model.
- Structured command planning.
- Multi-step execution.
- Conversational memory.
- Live corrections and interruptions.
- Guide and Preview modes.
- Assistant cursor and contextual highlighting.
- Natural bilingual responses.

**Milestone:** Give a flexible multi-step instruction and redirect it while VYRA is working.

### Phase 6 — Desktop intelligence and control

**Estimated duration:** 4–6 weeks

- Extend the existing Mac companion.
- Implement encrypted assistant communication.
- Integrate local computer language and vision models.
- Add Mac semantic app control.
- Build the Windows companion.
- Add Windows UI Automation.
- Support continuous selected-screen understanding.
- Implement graceful disconnection and recovery.

**Milestone:** Control applications across VR, Android, Mac and Windows through one conversation.

### Phase 7 — Optimization and release

**Estimated duration:** 2–3 weeks

- Performance optimization.
- Accessibility and privacy review.
- Bengali voice refinement.
- Battery and heat testing.
- Model download recovery.
- Google Play and GitHub product flavors.
- Release signing, native library compatibility and update migration.
- User documentation and guided setup.

### Estimated overall delivery

| Deliverable | Cumulative engineering estimate |
|---|---:|
| Working voice prototype | 1–2 weeks |
| Practical offline VR assistant | 5–7 weeks |
| Media and browser assistant | 7–10 weeks |
| Advanced Android assistant | 10–14 weeks |
| Conversational phone assistant | 12–18 weeks |
| Full desktop-assisted experience | 16–24 weeks |
| Production-ready release | 18–27 weeks |

These estimates assume one experienced full-time engineer and access to representative Android, Mac and Windows test devices. They are planning estimates, not delivery guarantees.

---

## 11. Testing and acceptance criteria

### Bilingual recognition tests

Create a dedicated evaluation set containing at least 1,200 spoken commands from multiple Bangladeshi speakers.

| Category | Samples |
|---|---:|
| English | 300 |
| Bengali | 400 |
| Mixed Bangla-English | 300 |
| Corrections and interruptions | 100 |
| Background speech and negative examples | 100 |

Include natural informal speech and regional pronunciation variations.

Examples:

- “এইটা আরেকটু বড় করো।”
- “ইউটিউবটা পাশে সরায় দাও।”
- “Chrome টা open করে ডান পাশে রাখো।”
- “না না, ওইটা না, অন্যটা।”
- “ভিডিওটা একটু পিছায় দাও।”
- “সব বন্ধ করে আমার রুম দেখাও।”

Measure whether the intended action was completed correctly, including the correct application, target and parameters.

### Release targets

| Test | Acceptance target |
|---|---:|
| English direct-command accuracy | ≥ 97% |
| Bengali direct-command accuracy | ≥ 95% |
| Mixed-language direct-command accuracy | ≥ 90% |
| Correct VR window targeting | ≥ 98% on unambiguous commands |
| Sensitive action without confirmation | Zero |
| Input sent to an unintended display in regression tests | Zero |
| Simple-command 95th-percentile latency | Under 1 second |
| Frame-rate degradation during ordinary voice use | Under 5% |
| Core operation with cloud access blocked | Fully functional |

### Essential end-to-end tests

1. Open YouTube, search in Bengali, select a result and enter cinema mode.
2. Open two apps, reposition both and switch to the Moon environment.
3. Point at a window and say “Make this bigger.”
4. Interrupt a multi-step operation with “থামো।”
5. Dictate Bengali into a supported third-party application.
6. Attempt to send a message and verify physical confirmation.
7. Play a video containing spoken commands and verify accidental activation protection.
8. Disconnect the paired computer during an operation.
9. Revoke microphone or accessibility permission during use.
10. Run a 60-minute VR session with camera, hand tracking, media and continuous voice active.
11. Compare rendering and tracking against unmodified v0.24.
12. Upgrade an existing GitHub installation without losing settings, favorites or pairing preferences.

Test release builds on midrange 6 GB and 8 GB Android phones, including Android 11 and newer, alongside Android 9–10 testing for core features.

---

## 12. The final experience

Imagine putting on your headset, enabling Assistant Mode and saying:

> **You:** “আমাকে চাঁদে নিয়ে যাও, সামনে ইউটিউব খোলো, আর ডান পাশে ক্রোম রাখো।”

VYRA transitions into the Moon environment, opens YouTube in front of you and places Chrome to your right.

> **You:** “YouTube এ বাংলাদেশের সুন্দর জায়গার ভিডিও সার্চ করো।”

VYRA performs the search and displays the available results.

> **You:** “দ্বিতীয়টা চালাও। আর এটা একটু কাছে নিয়ে আসো।”

The assistant selects the supported result and smoothly moves the video toward you.

> **You:** “Actually, make it cinema mode and hide everything else.”

VYRA enters cinema mode and temporarily hides the other windows.

> **You:** “আমার Mac টা বাম পাশে দেখাও।”

Your paired Mac appears beside the movie.

> **You:** “Open my VYRA project on the Mac and show me the latest changes.”

The computer-side assistant opens the project and displays the requested information, with a visible cursor showing each step.

> **You:** “থামো। আগের অবস্থায় ফিরে যাও।”

VYRA stops the current operation and restores the previous reversible workspace arrangement.

---

## Final recommendation

Build VYRA Voice as a permanent part of VYRA's architecture using the following combination.

- **TinyASR** for bilingual speech recognition.
- **VYRA's native action registry** for immediate spatial control.
- **A dedicated Android accessibility implementation** for advanced application interaction.
- **Freefall-inspired planning and verification** for conversational task execution.
- **llama.cpp and small Qwen models** for optional local reasoning.
- **The existing VYRA Mac companion and a new Windows companion** for advanced visual intelligence.
- **A Skydive-style assistant cursor, continuous conversation and interruption system** for the user experience.

The highest priority should be making ordinary VR commands exceptionally fast and dependable on the phone. Advanced intelligence can then extend those capabilities without compromising the headset experience.

The first development milestone should target **VYRA v0.25 Voice Preview**, built from your verified v0.24 project, with offline bilingual speech recognition, window management, world control, YouTube launching and cinema playback.

The final product should feel like VYRA understands the workspace you are looking at, remembers what you just asked, and responds naturally when you change your mind.

