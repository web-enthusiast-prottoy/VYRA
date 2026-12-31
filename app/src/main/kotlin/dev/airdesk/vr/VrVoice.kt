package dev.airdesk.vr

import android.content.Context
import android.os.Handler
import android.os.Looper

/** The activity owns the microphone. Only the render thread touches the scene. */
internal class VrVoice(
    context: Context,
    private val render: ((Scene) -> Unit) -> Unit,
    private val onDuck: (Boolean) -> Unit = {},
) {
    private val settings = VoiceSettings(context)
    private val replies = VoiceReplies(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private var foreground = false
    private var engine: VoiceEngine? = null
    // Invalidates callbacks already in either queue, even if the user immediately starts again.
    @Volatile private var generation = 0L

    val active get() = engine != null
    val available get() = settings.enabled && settings.ready

    fun resume() {
        foreground = true
        syncControls()
    }

    fun syncControls() {
        val enabled = foreground && available
        val continuous = enabled && settings.continuous
        if (active && !enabled) stop()
        render { it.configureVoice(enabled, continuous) }
    }

    fun pause() {
        foreground = false
        stop()
    }

    fun stop(message: String? = null) {
        generation++
        replies.close()
        engine?.close()
        engine = null
        onDuck(false)
        render {
            it.clearVoiceTarget()
            it.showVoiceState(null)
            if (message != null) it.toast(message)
        }
    }

    fun start(continuous: Boolean) {
        if (active || !foreground) return
        if (!available || (continuous && !settings.continuous)) {
            syncControls()
            render { it.toast("Check VYRA Voice in Workspace") }
            return
        }
        replies.close()
        val token = ++generation
        fun deliver(block: () -> Unit) {
            main.post {
                if (token != generation) return@post
                if (!foreground || !available) stop() else block()
            }
        }
        fun update(block: (Scene) -> Unit) = render { if (token == generation) block(it) }

        onDuck(true)
        update { it.showVoiceState("Starting…") }
        val session = VoiceEngine(settings.modelDir, settings.language,
            onState = { state ->
                deliver {
                    update { scene ->
                        if (state == "speech") scene.captureVoiceTarget()
                        if (state == "listening") scene.clearVoiceTarget()
                        scene.showVoiceState(when (state) {
                            "loading" -> "Starting…"
                            "speech" -> "Hearing you…"
                            "recognizing" -> "Understanding…"
                            else -> if (continuous) "Conversation" else "Listening"
                        })
                    }
                }
            },
            onText = { text ->
                deliver {
                    if (VoiceCommands.isStopListening(text)) {
                        stop(if (VoiceCommands.isBangla(text)) "ভয়েস বন্ধ" else "Voice off")
                    } else {
                        if (!continuous) {
                            engine?.close()
                            engine = null
                            onDuck(false)
                        }
                        update { scene ->
                            if (!continuous) scene.showVoiceState(null)
                            try {
                                val result = scene.executeVoiceResult(text)
                                if (result.message.isNotBlank()) {
                                    scene.showVoiceOutcome(text, result)
                                    if (!continuous) deliver {
                                        if (settings.spoken) {
                                            replies.speak(result.message, VoiceCommands.isBangla(text))
                                        }
                                    }
                                }
                            } finally {
                                scene.clearVoiceTarget()
                            }
                        }
                    }
                }
            },
            onError = { message -> deliver { stop(message) } },
        )
        engine = session
        session.start(continuous)
    }
}
