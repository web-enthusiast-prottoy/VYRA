package dev.airdesk.vr

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import java.util.concurrent.Executors

/** Optional offline spoken feedback in the speaker's language. Never requests a voice download. */
internal class VoiceReplies(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var speaker: TextToSpeech? = null
    private var playback: AudioTrack? = null
    private var completion: (() -> Unit)? = null
    @Volatile private var request = 0

    fun speak(message: String, bangla: Boolean = false, onFinished: () -> Unit = {}) {
        close()
        if (message.isBlank()) return onFinished()
        completion = onFinished
        val id = request
        val dir = VoiceReplyModels.dir(context)
        if (bangla || !VoiceReplyModels.installed(dir)) {
            speakSystem(message, bangla, id)
            return
        }
        worker.execute {
            if (id != request) return@execute
            val pcm = try {
                NeuralSpeech.synthesize(dir, message)
            } catch (_: Exception) {
                null
            } catch (_: LinkageError) {
                null
            }
            main.post {
                if (id != request) return@post
                if (pcm == null || !play(pcm, id)) speakSystem(message, false, id)
            }
        }
    }

    private fun play(pcm: ShortArray, id: Int): Boolean {
        return try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build())
                .setAudioFormat(AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .setSampleRate(NeuralSpeech.SAMPLE_RATE)
                    .build())
                .setBufferSizeInBytes(pcm.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            playback = track
            check(track.write(pcm, 0, pcm.size) == pcm.size)
            track.play()
            main.postDelayed({ finish(id) }, pcm.size * 1000L / NeuralSpeech.SAMPLE_RATE + 300)
            true
        } catch (_: RuntimeException) {
            playback?.release()
            playback = null
            false
        }
    }

    private fun speakSystem(message: String, bangla: Boolean, id: Int) {
        val targetLang = if (bangla) "bn" else Locale.ENGLISH.language
        main.postDelayed({ finish(id) }, 10_000L)
        speaker = TextToSpeech(context) { result ->
            main.post {
                if (id != request) return@post
                val tts = speaker ?: return@post
                if (result != TextToSpeech.SUCCESS) return@post finish(id)
                val local = tts.voices.orEmpty().filter {
                    it.locale.language == targetLang &&
                        !it.isNetworkConnectionRequired && KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
                }.maxByOrNull { it.quality } ?: return@post finish(id)
                if (tts.setVoice(local) != TextToSpeech.SUCCESS || tts.voice?.isNetworkConnectionRequired != false) {
                    return@post finish(id)
                }
                tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String) = Unit
                    override fun onDone(utteranceId: String) { main.post { finish(id) } }
                    @Deprecated("Legacy Android TTS callback")
                    override fun onError(utteranceId: String) { main.post { finish(id) } }
                })
                if (tts.speak(message, TextToSpeech.QUEUE_FLUSH, null, "vyra-command") != TextToSpeech.SUCCESS) {
                    finish(id)
                }
            }
        }
    }

    private fun finish(id: Int) {
        if (id != request) return
        val callback = completion
        close()
        callback?.invoke()
    }

    fun close() {
        request++
        completion = null
        main.removeCallbacksAndMessages(null)
        playback?.release()
        playback = null
        speaker?.stop()
        speaker?.shutdown()
        speaker = null
    }

    private companion object {
        val worker = Executors.newSingleThreadExecutor { Thread(it, "VyraReplies") }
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
