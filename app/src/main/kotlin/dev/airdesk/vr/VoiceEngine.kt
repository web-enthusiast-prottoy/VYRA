package dev.airdesk.vr

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import androidx.annotation.Keep
import java.io.File
import java.util.concurrent.Executors

/** One explicitly activated listening session. Callbacks run on the voice worker. */
class VoiceEngine(
    private val modelDir: File,
    private val language: String,
    private val onState: (String) -> Unit,
    private val onText: (String) -> Unit,
    private val onError: (String) -> Unit,
) : AutoCloseable {
    @Volatile private var closed = false
    @Volatile private var microphone: AudioRecord? = null
    // The renderer samples this value once per frame. Never queue microphone buffers on the GL thread.
    @Volatile internal var inputLevel = 0f
        private set
    private var started = false
    private enum class Activation { ONE_SHOT, SPOKEN, CONVERSATION }
    @Volatile private var activation: Activation? = null

    @Synchronized
    fun start(continuous: Boolean, wake: Boolean = false, speakAfterWake: Boolean = false) {
        if (closed || started) return
        started = true
        worker.execute {
            if (closed) return@execute
            try {
                emit(onState, "loading")
                VoiceNative.open(modelDir.absolutePath, language)
                try {
                    if (!closed) listen(continuous, wake, speakAfterWake)
                } finally {
                    VoiceNative.close()
                }
            } catch (error: Exception) {
                emit(onError, when (error) {
                    is SecurityException -> "Microphone permission required"
                    else -> error.message ?: "Voice unavailable"
                })
            } catch (_: UnsatisfiedLinkError) {
                emit(onError, "Voice engine unavailable")
            } finally {
                close()
            }
        }
    }

    /** Manual or gesture activation reuses the warm models, discarding pending background speech. */
    fun activate(continuous: Boolean, spoken: Boolean = false) {
        activation = when {
            continuous -> Activation.CONVERSATION
            spoken -> Activation.SPOKEN
            else -> Activation.ONE_SHOT
        }
    }

    @Synchronized
    private fun emit(callback: (String) -> Unit, value: String) {
        if (!closed) callback(value)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val active = microphone ?: return
        // A continuous session may be decoding on the worker. Stop capture independently.
        Thread({ stopCapture(active) }, "VyraVoiceStop").start()
    }

    @SuppressLint("MissingPermission")
    private fun listen(continuous: Boolean, wake: Boolean, speakAfterWake: Boolean) {
        val minBytes = AudioRecord.getMinBufferSize(RATE, MONO, PCM)
        check(minBytes > 0) { "16 kHz microphone unavailable" }
        val record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, MONO, PCM,
            maxOf(minBytes, RATE * 2 * 3),
        )
        val echo = runCatching { AcousticEchoCanceler.create(record.audioSessionId) }.getOrNull()
        val noise = runCatching { NoiseSuppressor.create(record.audioSessionId) }.getOrNull()
        try {
            check(record.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
            runCatching { echo?.enabled = true }
            runCatching { noise?.enabled = true }
            synchronized(record) {
                if (closed) return
                microphone = record
                record.startRecording()
            }
            check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone busy" }
            val frame = ShortArray(FRAME)
            var idleSamples = 0
            var speaking = false
            var rearm = wake
            var waiting = wake
            var conversation = continuous
            var frames = 0
            emit(onState, if (waiting) "armed" else "listening")
            while (!closed) {
                activation?.let {
                    activation = null
                    VoiceNative.reset()
                    waiting = false
                    conversation = it == Activation.CONVERSATION
                    // A spoken one-shot must fully close the mic before playback.
                    rearm = it == Activation.ONE_SHOT
                    idleSamples = 0
                    speaking = false
                    emit(onState, "listening")
                }
                val count = record.read(frame, 0, frame.size, AudioRecord.READ_BLOCKING)
                if (closed) break
                check(count == frame.size) { "Microphone disconnected" }
                if (Build.VERSION.SDK_INT >= 29 && frames++ % 8 == 0) {
                    check(record.activeRecordingConfiguration?.isClientSilenced != true) { "Microphone busy" }
                }
                if (!waiting) {
                    var energy = 0f
                    for (sample in frame) energy += sample.toFloat() * sample
                    val rms = kotlin.math.sqrt(energy / count) / 32768f
                    inputLevel = ((rms - .004f) * 13f).coerceIn(0f, 1f)
                }
                when (VoiceNative.feed(frame)) {
                    SPEECH -> {
                        speaking = true
                        if (!waiting) emit(onState, "speech")
                    }
                    END -> {
                        if (!rearm && !conversation) stopCapture(record)
                        if (closed) break
                        if (!waiting) emit(onState, "recognizing")
                        var text = VoiceNative.finish(waiting)
                        if (closed) break
                        if (activation != null) continue
                        if (waiting) {
                            text = VoiceWake.command(text) ?: continue
                            rearm = !speakAfterWake
                            waiting = false
                            idleSamples = 0
                            speaking = false
                            if (text.isBlank()) {
                                emit(onState, "listening")
                                continue
                            }
                            if (!rearm) stopCapture(record)
                            emit(onState, "speech")
                        }
                        if (text.isNotBlank()) emit(onText, text)
                        else if (!rearm && !conversation) emit(onError, "No speech recognized")
                        if (!rearm && !conversation) break
                        waiting = !conversation
                        emit(onState, if (waiting) "armed" else "listening")
                    }
                }
                if (!waiting && !conversation && !speaking) {
                    idleSamples += count
                    if (idleSamples >= RATE * 10) {
                        check(wake) { "No speech detected" }
                        rearm = true
                        waiting = true
                        emit(onState, "armed")
                    }
                }
            }
        } finally {
            stopCapture(record)
            echo?.release()
            noise?.release()
            record.release()
        }
    }

    private fun stopCapture(record: AudioRecord) {
        synchronized(record) {
            if (microphone === record) {
                microphone = null
                runCatching { record.stop() }
            }
        }
    }

    companion object {
        private const val RATE = 16_000
        private const val MONO = AudioFormat.CHANNEL_IN_MONO
        private const val PCM = AudioFormat.ENCODING_PCM_16BIT
        private const val FRAME = 512
        private const val SPEECH = 1
        private const val END = 2
        // Serialize microphone sessions and keep their native models on the same worker.
        private val worker = Executors.newSingleThreadExecutor { Thread(it, "VyraVoice") }

        /** Decode the first utterance of 16 kHz mono PCM synchronously on the calling worker. */
        fun transcribe(modelDir: File, language: String, pcm: ShortArray, wake: Boolean = false): String {
            VoiceNative.open(modelDir.absolutePath, language)
            try {
                val frame = ShortArray(FRAME)
                for (offset in pcm.indices step FRAME) {
                    val count = minOf(FRAME, pcm.size - offset)
                    pcm.copyInto(frame, 0, offset, offset + count)
                    if (count < FRAME) frame.fill(0, count)
                    if (VoiceNative.feed(frame) == END) break
                }
                val text = VoiceNative.finish(wake)
                return if (wake) VoiceWake.command(text).orEmpty() else text
            } finally {
                VoiceNative.close()
            }
        }
    }
}

@Keep
private object VoiceNative {
    init { System.loadLibrary("vyra_voice") }
    external fun open(dir: String, language: String)
    external fun feed(frame: ShortArray): Int
    external fun finish(wake: Boolean): String
    external fun reset()
    external fun close()
}
