package dev.airdesk.vr

import android.content.Context
import android.os.Handler
import android.os.Looper

/** The activity owns the microphone. Only the render thread touches the scene. */
internal class VrVoice(
    context: Context,
    private val render: ((Scene) -> Unit) -> Unit,
    private val onDuck: (Boolean) -> Unit = {},
    private val canCapture: () -> Boolean,
) {
    private val settings = VoiceSettings(context)
    private val replies = VoiceReplies(context.applicationContext)
    private val main = Handler(Looper.getMainLooper())
    private var foreground = false
    @Volatile private var engine: VoiceEngine? = null
    val inputLevel get() = engine?.inputLevel ?: 0f
    private var wakePaused = false
    private var conversation = false
    private var spoken = false
    private var replying = false
    // Invalidates callbacks already in either queue, even if the user immediately starts again.
    @Volatile private var generation = 0L

    val active get() = engine != null || replying
    var listening = false
        private set
    val available get() = settings.enabled && settings.ready

    fun resume() {
        foreground = true
        wakePaused = false
        syncControls()
    }

    fun syncControls() {
        val enabled = foreground && available
        val continuous = enabled && settings.continuous
        val wake = enabled && settings.wake
        if (active && (!enabled || !canCapture())) endSession()
        render { it.configureVoice(enabled, continuous, wake) }
        if (wake && !active && !wakePaused && canCapture()) arm()
    }

    fun sceneChanged() {
        if (active) endSession()
        syncControls()
    }

    fun pause() {
        foreground = false
        stop()
    }

    fun stop(message: String? = null) {
        wakePaused = true
        endSession(message)
    }

    private fun endSession(message: String? = null) {
        generation++
        replies.close()
        engine?.close()
        engine = null
        listening = false
        replying = false
        onDuck(false)
        render {
            it.clearVoiceTarget()
            it.showVoiceState(null)
            if (message != null) it.toast(message)
        }
    }

    fun arm() {
        if (active || !foreground || !canCapture() || !available || !settings.wake) return
        wakePaused = false
        begin(wake = true)
    }

    fun start(continuous: Boolean) {
        if (listening || !foreground || !canCapture()) return
        if (!available || (continuous && !settings.continuous)) {
            syncControls()
            render { it.toast("Check VYRA Voice in Workspace") }
            return
        }
        val armed = engine
        if (armed != null) {
            listening = true
            conversation = continuous
            spoken = !continuous && settings.spoken
            armed.activate(continuous, spoken)
            return
        }
        begin(wake = false, continuous = continuous)
    }

    private fun begin(wake: Boolean, continuous: Boolean = false) {
        replies.close()
        replying = false
        listening = !wake
        conversation = continuous
        spoken = !continuous && settings.spoken
        val token = ++generation
        fun deliver(block: () -> Unit) {
            main.post {
                if (token != generation) return@post
                if (!foreground || !canCapture() || !available || (wake && !settings.wake)) stop() else block()
            }
        }
        fun update(block: (Scene) -> Unit) = render { if (token == generation) block(it) }

        if (!wake) onDuck(true)
        update { it.showVoiceState("Starting…") }
        val session = VoiceEngine(settings.modelDir, settings.language,
            onState = { state ->
                deliver {
                    if (state != "loading") {
                        listening = state != "armed"
                        if (!listening) spoken = settings.spoken
                        if (wake) onDuck(listening)
                    }
                    update { scene ->
                        if (state == "speech") scene.captureVoiceTarget()
                        if (state == "listening" || state == "armed") scene.clearVoiceTarget()
                        scene.showVoiceState(when (state) {
                            "loading" -> "Starting…"
                            "armed" -> VoiceWake.ARMED
                            "speech" -> "Hearing you…"
                            "recognizing" -> "Understanding…"
                            else -> if (conversation) "Conversation" else "Listening"
                        })
                    }
                }
            },
            onText = { text ->
                deliver {
                    if (VoiceCommands.isStopListening(text)) {
                        stop(if (VoiceCommands.isBangla(text)) "ভয়েস বন্ধ" else "Voice off")
                    } else {
                        val oneShot = !conversation && (!wake || spoken)
                        if (oneShot) {
                            engine?.close()
                            engine = null
                            listening = false
                            replying = wake
                            onDuck(false)
                        }
                        update { scene ->
                            if (oneShot) scene.showVoiceState(null)
                            try {
                                val result = scene.executeVoiceResult(text)
                                if (result.message.isNotBlank()) {
                                    scene.showVoiceOutcome(text, result)
                                }
                                if (oneShot) deliver {
                                    fun finished() {
                                        if (token != generation) return
                                        replying = false
                                        if (wake) arm()
                                    }
                                    if (spoken && settings.spoken && result.message.isNotBlank()) {
                                        replies.speak(result.message, VoiceCommands.isBangla(text), ::finished)
                                    } else finished()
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
        session.start(continuous, wake, speakAfterWake = wake && spoken)
    }
}
