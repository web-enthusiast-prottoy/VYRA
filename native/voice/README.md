# VYRA Voice native engine

The app packages the compiled JNI library for arm64-v8a and a debug-only
x86_64 build. Gradle uses these binaries directly. It needs neither Rust nor
the NDK. The models are downloaded separately by the app.

## Rebuilding

Install Rust 1.101.0 and Android NDK r28c (28.2.13676358). With that Rust
toolchain active, set `ANDROID_NDK_HOME` to the NDK directory and run from
the repository root.

```sh
rustup target add aarch64-linux-android x86_64-linux-android
./native/voice/build-android.sh
```

The script checks out the source files from the pinned
[TinyASR revision](https://github.com/dkaraush/tinyasr/tree/c2e03f26442ab2e4b9e14c3919a85eede2f86d84)
with Git's blob filter. The checkout and build cache are local to this
directory. Cargo resolves the remaining dependencies from Cargo.lock.
The linker targets Android API 28 and 16 KiB alignment. The resulting
`libvyra_voice.so` files go into the main and debug JNI directories.

## Recognition

The Kotlin VoiceEngine owns a session on a single worker. The Rust engine
accepts 512 mono PCM16 samples per frame at 16 kHz. Silero VAD retains
320 ms of lead-in. Two voiced frames start an utterance. Silence ends it
after 512 ms for short commands or 704 ms for longer speech. The buffer
holds at most ten seconds. In Automatic mode TinyLID selects English or
Bengali for each utterance, with the last language as a hint on short,
uncertain speech. An empty result triggers a second pass with the other
model. Explicit language selection loads only that language.

`VoiceEngine.transcribe(modelDir, language, pcm)` runs the same recognition
path synchronously for prerecorded PCM on a worker. It returns the first
utterance or an empty string for silence.
