# ---- Shizuku & Wireless Debugging ADB ----
-keep class dev.airdesk.vr.ShellService { <init>(android.content.Context); *; }
-keep class dev.airdesk.vr.DisplayBridge { public static void main(java.lang.String[]); *; }
-keep class dev.airdesk.vr.PairingReply { *; }
-keep class dev.airdesk.vr.IShellService { *; }
-keep class dev.airdesk.vr.IShellService$Stub { *; }
-keep class dev.airdesk.vr.IShellService$Stub$Proxy { *; }
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-keep class dev.rikka.** { *; }
-dontwarn io.github.muntashirakon.adb.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn androidx.media3.**

# ---- MediaPipe ----
-keep class com.google.mediapipe.** { *; }
-dontwarn com.google.mediapipe.**

# ---- Flogger (used by MediaPipe) ----
-keep class com.google.common.flogger.** { *; }
-dontwarn com.google.common.flogger.**

# ---- Protocol Buffers (Lite, used by MediaPipe) ----
-keep class com.google.protobuf.** { *; }
-keep class * extends com.google.protobuf.GeneratedMessageLite { *; }
-dontwarn com.google.protobuf.**

# ---- ARCore ----
-keep class com.google.ar.core.** { *; }
-dontwarn com.google.ar.**

# ONNX Runtime's JNI bridge looks up its Java classes and methods by name.
-keep class ai.onnxruntime.** { *; }

-renamesourcefileattribute SourceFile
