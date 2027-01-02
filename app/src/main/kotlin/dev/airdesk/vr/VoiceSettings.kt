package dev.airdesk.vr

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import java.io.File

class VoiceSettings(context: Context) {
    private val app = context.applicationContext
    private val prefs = Prefs(app)
    val modelDir = File(app.noBackupFilesDir, "voice-models")
    val ready: Boolean get() = VoiceModels.installed(modelDir)
    val microphoneGranted: Boolean
        get() = app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    var enabled: Boolean
        get() = prefs.voiceEnabled && microphoneGranted
        set(value) {
            prefs.voiceEnabled = value && microphoneGranted
            if (!prefs.voiceEnabled) prefs.voiceWake = false
        }

    var wake: Boolean
        get() = enabled && prefs.voiceWake
        set(value) { prefs.voiceWake = value && enabled }

    var continuous: Boolean
        get() = prefs.voiceContinuous
        set(value) { prefs.voiceContinuous = value }

    var spoken: Boolean
        get() = prefs.voiceSpoken
        set(value) { prefs.voiceSpoken = value }

    var language: String
        get() = prefs.voiceLanguage.takeIf { it in languages } ?: "auto"
        set(value) {
            require(value in languages)
            prefs.voiceLanguage = value
        }

    companion object {
        val languages = mapOf("auto" to "Automatic", "en" to "English", "bn" to "বাংলা")
    }
}
