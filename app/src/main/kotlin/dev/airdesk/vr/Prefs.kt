package dev.airdesk.vr

import android.content.Context
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** VYRA preferences stored privately on device. */
class Prefs(context: Context) {
    private val store = context.applicationContext.getSharedPreferences("vyra", Context.MODE_PRIVATE)

    var stereo by bool("stereo", true)
    var dwell by bool("dwell", false)
    var hands by bool("hands", true)
    // Missing keys use automatic tracking. Keep explicit opt-outs across upgrades.
    var room by bool("roomArCore", true)
    var diagnostics by bool("trackingDiagnostics", false)
    var handPointer by bool("handPointer", false)
    /** 0 Lake, 1 Moon, 2 Dunes, 3 Real world camera (default), 4+ Photo panoramas. */
    var environment by int("environment", Environment.CAMERA, 0..Environment.MAX_KIND)
    /** Mute procedural ambient soundscapes for virtual worlds. */
    var worldMuted by bool("worldMuted", false)
    var wristMenu by bool("wristMenu", true)
    /** When false (default), showing open palm directly opens the full App Launcher grid. */
    var compactPalmBar by bool("compactPalmBar", false)
    /** Default vertical window pitch trim (degrees) applied to newly opened windows. */
    var defaultPitchTrim by int("defaultPitchTrim", 0, -30..30)
    /** Automatically check & download newer VYRA releases from GitHub. */
    var autoUpdate by bool("autoUpdate", true)
    var lastUpdateCheckMs by long("lastUpdateCheckMs", 0L)
    var demo by bool("demo", false)
    var blendKind by int("blendKind", 0, 0..2)
    var ipdMm by int("ipd", 63, 54..74)
    var lensMm by int("lens", 42, 32..60)
    var distortion by int("distortion", 100, 0..160)
    /** Interactive iOS-style hand calibration & setup wizard completion flag. */
    var tutorialDone by bool("tutorialV2Done", false)
    /** Manual camera orientation overrides for phones with quirky HAL sensor mounts. */
    var cameraFlip180 by bool("cameraFlip180", false)
    var cameraMirror by bool("cameraMirror", false)
    /** Use ultra-wide back camera zoom (< 1.0x) when supported by the device. */
    var wideCamera by bool("wideCamera", false)
    /** Sticky handheld world stabilization + synchronized camera passthrough reprojection. */
    var stickyWorld by bool("stickyWorld", true)
    /** Limit legacy wide calibrations while preserving tighter user settings. */
    var pinchPct by int("pinchPctV3", 9, 5..14)
    /** Hold threshold (ms) separating quick pinch clicks from intentional drags/holds. */
    var holdMs by int("holdMs", 220, 150..400)
    /** Saved 3D Vision Pro keyboard scale percentage. */
    var keyboardScalePct by int("keyboardScalePct", 100, 65..155)
    /** Starred favorite app components for quick filtering in the Apps grid. */
    var favoriteApps: Set<String>
        get() = store.getStringSet("favoriteApps", emptySet())?.toSet() ?: emptySet()
        set(value) { store.edit().putStringSet("favoriteApps", HashSet(value)).apply() }
    /** PC/Mac target: 8-digit pairing code (mac/VYRA.app), "usb", or "host[:port]" (H.264 TCP stream). */
    var pcAddress by string("pcAddress", "")
    var pcAuto by bool("pcAuto", false)
    var voiceEnabled by bool("voiceEnabled", false)
    var voiceWake by bool("voiceWake", false)
    var voiceGesture by bool("voiceGesture", true)
    var voiceContinuous by bool("voiceContinuous", false)
    var voiceCursor by bool("voiceCursor", true)
    var voiceSpoken by bool("voiceSpoken", false)
    var voiceLanguage by string("voiceLanguage", "auto")

    private fun string(key: String, default: String) = object : ReadWriteProperty<Prefs, String> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getString(key, default) ?: default
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: String) =
            store.edit().putString(key, value).apply()
    }

    private fun bool(key: String, default: Boolean) = object : ReadWriteProperty<Prefs, Boolean> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getBoolean(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Boolean) =
            store.edit().putBoolean(key, value).apply()
    }

    private fun int(key: String, default: Int, range: IntRange) = object : ReadWriteProperty<Prefs, Int> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getInt(key, default).coerceIn(range)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Int) =
            store.edit().putInt(key, value.coerceIn(range)).apply()
    }

    private fun long(key: String, default: Long) = object : ReadWriteProperty<Prefs, Long> {
        override fun getValue(thisRef: Prefs, property: KProperty<*>) = store.getLong(key, default)
        override fun setValue(thisRef: Prefs, property: KProperty<*>, value: Long) =
            store.edit().putLong(key, value).apply()
    }
}
