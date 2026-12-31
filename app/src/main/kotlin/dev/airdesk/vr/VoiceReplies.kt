package dev.airdesk.vr

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED
import java.util.Locale

/** Optional offline spoken feedback in the speaker's language. Never requests a voice download. */
internal class VoiceReplies(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var speaker: TextToSpeech? = null
    private var request = 0

    fun speak(message: String, bangla: Boolean = false) {
        close()
        if (message.isBlank()) return
        val id = request
        val targetLang = if (bangla) "bn" else Locale.ENGLISH.language
        speaker = TextToSpeech(context) { result ->
            main.post {
                if (id != request) return@post
                val tts = speaker ?: return@post
                if (result != TextToSpeech.SUCCESS) return@post close()
                val local = tts.voices.orEmpty().filter {
                    it.locale.language == targetLang &&
                        !it.isNetworkConnectionRequired && KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.maxByOrNull { it.quality } ?: return@post close()
                if (tts.setVoice(local) != TextToSpeech.SUCCESS || tts.voice?.isNetworkConnectionRequired != false) {
                    return@post close()
                }
                tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "vyra-command")
                main.postDelayed({ if (id == request) close() }, 10_000L)
            }
        }
    }

    fun close() {
        request++
        speaker?.stop()
        speaker?.shutdown()
        speaker = null
    }
}

/** Concise bilingual status phrases matching the speaker's language (English or Bengali). */
internal object VoiceFeedback {
    fun say(bangla: Boolean, en: String, bn: String): String = if (bangla) bn else en

    fun worldName(world: VoiceCommands.World, bangla: Boolean): String = if (!bangla) {
        world.name.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }
    } else when (world) {
        VoiceCommands.World.LAKE -> "লেক"
        VoiceCommands.World.MOON -> "চাঁদ"
        VoiceCommands.World.DUNES -> "মরুভূমি"
        VoiceCommands.World.FOREST -> "জঙ্গল"
        VoiceCommands.World.MEADOW -> "সবুজ মাঠ"
        VoiceCommands.World.ROCKS -> "পাথুরে জায়গা"
        VoiceCommands.World.WINTER_NIGHT -> "শীতের রাত"
        VoiceCommands.World.OPEN_SKY -> "খোলা আকাশ"
        VoiceCommands.World.REAL -> "বাস্তব জগৎ"
    }
}
