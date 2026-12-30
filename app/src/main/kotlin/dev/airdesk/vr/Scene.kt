package dev.airdesk.vr

import android.content.Context
import android.net.Uri
import android.opengl.GLES11Ext
import android.opengl.GLES30.*
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin

/** Spatial VR UI (Loomis-style OpenGL ES 3.0 scene) + interactive 4-step hand tutorial. GL thread only. */
class Scene(
    private val context: Context,
    private val prefs: Prefs,
    private val shell: ShellClient,
    private val thermal: ThermalGuard,
    private val room: Room,
    private val host: Host,
) {
    interface Host {
        fun openWindow(window: AppWindow)
        fun closeWindow(window: AppWindow)
        fun openYouTube(): WebWindow
        fun openMovieWindow(uri: Uri, title: String): MovieWindow
        fun openCinemaPicker()
        fun canConnectShell(): Boolean
        fun playClick()
        fun launchOnPhone(component: String)
        fun settingsChanged()
        fun setFlashlight(enabled: Boolean)
        fun setHolding(holding: Boolean)
        fun syncWorldAudio(kind: Int, level: Float, muted: Boolean)
        fun recenter()
        fun rescan()
        fun saveRoom(text: String)
        fun reconnect()
        fun volume(step: Int): String
        fun exit()
        fun onGl(block: () -> Unit)
    }

    private enum class Tab { APPS, ENVIRONMENTS, SETTINGS, PC }

    private var settingsTab = 0
    private var lastAudioKind = -2
    private var lastAudioLevel = -1f
    private var lastAudioMuted = false
    private var wasCalibratingPinch = false
    val isCalibratingPinch: Boolean get() = tutorial.active && tutorial.step == TutorialController.Step.PINCH_CLICK
    private var holdEngaged = false
    private var closingDamp = false
    private var keyboardBaseScale = 1f
    private var keyboardPreviewScale = -1f

    private val quad = Program(Shaders.QUAD_V, Shaders.quadF(false))
    private val quadExternal = Program(Shaders.QUAD_V, Shaders.quadF(true))
    private val unit = Gl.buffer(floatArrayOf(-.5f, -.5f, .5f, -.5f, -.5f, .5f, .5f, .5f))
    val environment = Environment(::drawUnit, context.applicationContext.assets)
    private val text = TextPainter(context)
    val tutorial = TutorialController()

    private val launcherPose = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var centerPending = true
    private var poseReady = false
    private var usingRoomPose = false
    private val home = Panel(dist = 2f)
    private val tabs = Panel(dist = 2f)
    private var statusAt = 0L
    private val timeFormat = DateFormat.getTimeInstance(DateFormat.SHORT)
    private val status = Panel(dist = 2f)
    private val toast = Panel(pitch = -23f, dist = 1.5f)
    private val darkPrompt = Panel(pitch = -9f, dist = 1.55f)
    private val scan = Panel(pitch = -11f, dist = 1.6f)
    private val tutorialPanel = Panel(dist = 1.85f)
    private val wrist = Panel(dist = 1.2f)
    private val keyboard = Panel(pitch = -16f, dist = 1.45f, free = true)
    private var keyboardVisible = false
    private var keyboardShift = false
    private var keyboardSymbols = false
    private var keyboardPreview = ""
    private var keyboardPopKey = ""
    private var keyboardPopX = 0f
    private var keyboardPopY = 0f
    private var keyboardPopUntil = 0L
    private var hoverTooltipEl: Element? = null
    private var hoverTooltipPanel: Panel? = null
    private var hoverTooltipText = ""
    private var hoverTooltipSince = 0L
    private var hoverTooltipAlpha = 0f
    private var wristUntil = 0L
    private var palmSince = 0L
    private var cinema: Window3D? = null
    private var cinemaBack = FloatArray(8)
    private var immersion = 0
    private var scanning = false
    private var locating = false
    private var scanShown = -1
    private var toastText = ""
    private val wallProgram = Program(Shaders.WALL_V, Shaders.WALL_F)
    private var wallAlpha = 0f
    private var toastUntil = 0L
    private var darkPromptVisible = false
    private var darkSinceMs = 0L
    private var brightSinceMs = 0L
    private var darkPromptDismissedUntil = 0L
    private var apps: List<AppEntry> = emptyList()
    private var tab = Tab.APPS
    private var page = 0
    private var pageAnim = 0f
    private var pageCount = 1
    private var statusText = ""
    private val thumbnails = IntArray(Environment.MAX_KIND + 1)

    private val windows = ArrayList<Window3D>()
    private var focused: Window3D? = null
    private var homeVisible = true
    private val waiting = mutableSetOf<AppWindow>()
    private var pcWindow: PcWindow? = null
    private var macWindow: MacWindow? = null
    private var webWindow: WebWindow? = null
    private var movieWindow: MovieWindow? = null
    private var appQuery = ""
    private var onlyFavorites = false
    private var appSearchActive = false
    private var pcHost = ""
    private var pcPort = PcStreamProtocol.DEFAULT_PORT
    private var macCode = ""
    private var macHost: String? = null
    private var macPort = PcStreamProtocol.MAC_PORT
    private var pcFailuresSeen = 0
    private var pcHiddenSince = 0L
    private var prevEnvBeforeTutorial = prefs.environment

    // Tutorial interactive element refs
    private var tutorialAimTarget: Element? = null
    private var tutorialClickBtn: Element? = null
    private var tutorialClosenessFill: Element? = null
    private var tutorialSliderTrack: Element? = null
    private var tutorialLastClosenessBucket = -1

    // Pointer
    private class Hit(val panel: Panel, val element: Element?, val x: Float, val y: Float, val t: Float)

    private val ray = floatArrayOf(0f, 0f, -1f)
    private var pointerActive = true
    private var hit: Hit? = null
    private var pressed: Hit? = null
    private var isDown = false
    private var clickFiredOnDown = false
    private var downAt = 0L
    private var longFired = false
    private var swiped = false
    private var grabYaw = 0f
    private var grabPitch = 0f
    private var grabDistance = 2f
    private var pressYaw = 0f
    private var pressPitch = 0f
    private val eye = FloatArray(3)

    // Hand tracking smoothing
    private var handSeen = false
    private var handFresh = false
    private var handPressed = false
    private var closeness = 0f
    private val tipTarget = FloatArray(10)
    private val tips = FloatArray(10)
    private val jointTarget = FloatArray(42)
    private val joints = FloatArray(42)
    private var jointsReady = false
    private var jointsFresh = false
    private val handNow = FloatArray(2)
    private val handPressAt = FloatArray(2)
    private val aimXs = FloatArray(16)
    private val aimYs = FloatArray(16)
    private val aimTimes = LongArray(16)
    private var aimCount = 0
    private val aimAt = FloatArray(2)
    private var aimTime = 0L
    private var closingAt = 0L
    private val handShift = FloatArray(2)
    private var handDepth = 0f
    private var smoothHandDepth = 0f
    private var depthAtPress = 0f
    private var grabSmoothInit = false
    private var grabSmoothYaw = 0f
    private var grabSmoothPitch = 0f
    private var grabVelYaw = 0f
    private var grabVelPitch = 0f
    private var lastFrameDt = 1f / 60f
    private val headNow = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private var headGaze = false
    private var gazeStart: FloatArray? = null
    private var dwell = 0f
    private var dwellElement: Element? = null
    private val dwellRay = FloatArray(3)
    private var dwellSpent = false

    private val tmp = FloatArray(3)
    private val model = FloatArray(16)
    private val headInv = FloatArray(16)

    init {
        for (i in thumbnails.indices) if (i != Environment.CAMERA) thumbnails[i] = environment.thumbnail(i)
        environment.camFlip = prefs.cameraFlip180
        environment.camMirror = prefs.cameraMirror
        environment.select(prefs.environment)
        refreshPcConfig()
        buildTabs()
        buildHome()
        if (!prefs.tutorialDone) {
            startTutorial(notifyHost = false)
        } else if (prefs.pcAuto && (macCode.isNotEmpty() || pcHost.isNotEmpty())) {
            openRemoteScreen()
        }
    }

    private fun refreshPcConfig() {
        val raw = prefs.pcAddress.trim()
        val mac = PcStreamProtocol.parseMacTarget(raw)
        if (mac != null) {
            macCode = mac.code; macHost = mac.host; macPort = mac.port
            pcHost = ""; pcPort = PcStreamProtocol.DEFAULT_PORT
        } else {
            macCode = ""; macHost = null; macPort = PcStreamProtocol.MAC_PORT
            val parsed = PcStreamProtocol.parseAddress(raw)
            if (parsed != null) { pcHost = parsed.first; pcPort = parsed.second }
            else { pcHost = ""; pcPort = PcStreamProtocol.DEFAULT_PORT }
        }
    }

    // ---------------------------------------------------------------- Tutorial

    fun startTutorial(notifyHost: Boolean = true) {
        prevEnvBeforeTutorial = prefs.environment
        tutorial.start()
        environment.select(Environment.CAMERA)
        val yaw = rayYaw()
        tutorialPanel.yaw = yaw
        tutorialPanel.targetYaw = yaw
        tutorialPanel.pitch = 0f
        tutorialPanel.targetPitch = 0f
        tutorialPanel.alpha = 0f
        tutorialPanel.visible = true
        buildTutorial()
        if (notifyHost) host.settingsChanged()
    }

    private fun exitTutorial(markDone: Boolean) {
        if (!tutorial.active) return
        if (markDone) {
            tutorial.finish()
            prefs.tutorialDone = true
            prefs.holdMs = tutorial.recommendedHoldMs
        } else {
            tutorial.skip()
            prefs.tutorialDone = true
        }
        tutorialPanel.visible = false
        wasCalibratingPinch = false
        tutorialAimTarget = null
        tutorialClickBtn = null
        tutorialClosenessFill = null
        tutorialSliderTrack = null
        environment.select(prevEnvBeforeTutorial)
        recentered()
        host.settingsChanged()
        toast(if (markDone) "Ready! Pinch an app or use the toolbar below" else "Tutorial skipped · replay anytime in Settings")
    }

    private fun buildTutorial(): Unit = tutorialPanel.rebuild {
        tutorial.dirty = false
        val calNow = isCalibratingPinch
        if (calNow != wasCalibratingPinch) {
            wasCalibratingPinch = calNow
            host.settingsChanged()
        }
        tutorialAimTarget = null
        tutorialClickBtn = null
        tutorialClosenessFill = null
        tutorialSliderTrack = null
        val step = tutorial.step
        val stepIdx = when (step) {
            TutorialController.Step.SHOW_HAND -> 1
            TutorialController.Step.AIM_TARGET -> 2
            TutorialController.Step.PINCH_CLICK -> 3
            TutorialController.Step.PINCH_SLIDE -> 4
            TutorialController.Step.COMPLETE -> 4
        }

        // Top compact iOS-style calibration card so the center stays clear for watching your own hand.
        val cardW = 1.24f
        val cardH = when (step) {
            TutorialController.Step.SHOW_HAND -> 0.48f
            TutorialController.Step.AIM_TARGET -> 0.58f
            TutorialController.Step.PINCH_CLICK -> 0.62f
            TutorialController.Step.PINCH_SLIDE -> 0.60f
            TutorialController.Step.COMPLETE -> 0.62f
        }
        tutorialPanel.add(Element(0f, 0.08f, cardW, cardH, Shaders.GLASS).apply {
            radius = 0.09f; color = floatArrayOf(0f, 0f, 0f, 0f)
        })
        tutorialPanel.add(Element(0f, 0.08f, cardW, cardH, Shaders.SOLID).apply {
            radius = 0.09f; color = floatArrayOf(0.08f, 0.09f, 0.14f, 0.42f); z = 0.001f
        })

        // iOS step badge & progress pills
        label(tutorialPanel, if (step == TutorialController.Step.COMPLETE) "CALIBRATION COMPLETE" else "HAND SETUP  ·  $stepIdx OF 4", 0f, 0.08f + cardH / 2f - 0.045f, 0.025f, 700, 26f, alpha = 0.62f).z = 0.008f
        for (i in 1..4) {
            val dx = (i - 2.5f) * 0.072f
            val active = i <= stepIdx
            tutorialPanel.add(Element(dx, 0.08f + cardH / 2f - 0.084f, if (i == stepIdx && step != TutorialController.Step.COMPLETE) 0.056f else 0.022f, 0.018f, Shaders.SOLID).apply {
                radius = 0.009f
                color = if (active) floatArrayOf(0.32f, 0.72f, 1f, 0.98f) else floatArrayOf(1f, 1f, 1f, 0.22f)
                z = 0.008f
            })
        }

        when (step) {
            TutorialController.Step.SHOW_HAND -> {
                label(tutorialPanel, "Show your hand", 0f, 0.165f, 0.060f, 700, 26f).z = 0.008f
                label(
                    tutorialPanel,
                    if (handSeen) "Hand detected! Hold steady…" else "Hold one hand in front of the rear camera",
                    0f, 0.085f, 0.034f, 500, 40f, alpha = 0.92f,
                ).z = 0.008f
                tutorialPanel.add(Element(0f, -0.015f, 0.74f, 0.026f, Shaders.SOLID).apply {
                    radius = 0.013f; color = floatArrayOf(1f, 1f, 1f, 0.18f); z = 0.006f
                })
                val fill = 0.74f * tutorial.progress.coerceAtLeast(0.04f)
                tutorialPanel.add(Element(-0.37f + fill / 2f, -0.015f, fill, 0.026f, Shaders.SOLID).apply {
                    radius = 0.013f
                    color = if (handSeen) floatArrayOf(0.24f, 0.86f, 0.50f, 0.98f) else floatArrayOf(0.36f, 0.72f, 1f, 0.72f)
                    z = 0.009f
                })
                label(tutorialPanel, "Subtle fingertip dots will track your index & thumb", 0f, -0.092f, 0.029f, 450, 44f, alpha = 0.76f).z = 0.008f
            }

            TutorialController.Step.AIM_TARGET -> {
                label(tutorialPanel, "Point & aim", 0f, 0.225f, 0.058f, 700, 26f).z = 0.008f
                val targetWord = if (tutorial.aimTargetIndex == 0) "left" else "right"
                label(tutorialPanel, if (prefs.stereo && !prefs.handPointer) "Look at the $targetWord glowing ring" else "Move your hand to aim at the $targetWord glowing ring", 0f, 0.15f, 0.033f, 500, 44f, alpha = 0.92f).z = 0.008f
                val tx = tutorial.aimTargetX()
                val target = Element(tx, -0.02f, 0.18f, 0.18f, Shaders.SOLID).apply {
                    radius = 0.09f
                    color = floatArrayOf(0.36f, 0.72f, 1f, 0.30f)
                    hitPad = 0.04f
                    z = 0.009f
                    onClick = {}
                }
                tutorialAimTarget = target
                tutorialPanel.add(target)
                tutorialPanel.add(Element(tx, -0.02f, 0.19f, 0.19f, Shaders.RING).apply {
                    z = 0.012f
                    color = floatArrayOf(0.38f, 0.85f, 1f, 1f)
                })
                val dotSize = 0.05f + 0.035f * tutorial.progress
                tutorialPanel.add(Element(tx, -0.02f, dotSize, dotSize, Shaders.SOLID).apply {
                    radius = dotSize / 2f
                    color = if (tutorial.progress > 0.15f) floatArrayOf(0.24f, 0.88f, 0.52f, 0.98f) else floatArrayOf(1f, 1f, 1f, 0.92f)
                    z = 0.014f
                })
                label(tutorialPanel, "${tutorial.aimTargetIndex + 1} / 2 targets", 0f, -0.145f, 0.030f, 500, 24f, alpha = 0.76f).z = 0.008f
            }

            TutorialController.Step.PINCH_CLICK -> {
                val clickIdx = tutorial.clickTargetIndex
                label(tutorialPanel, "Pinch calibration  ·  ${clickIdx + 1} / ${TutorialController.CLICK_TARGETS}", 0f, 0.235f, 0.054f, 700, 30f).z = 0.008f
                label(tutorialPanel, "Pinch and release each glowing pill to tune your trigger & hold speed", 0f, 0.16f, 0.032f, 500, 48f, alpha = 0.90f).z = 0.008f
                val targetXs = floatArrayOf(-0.32f, 0f, 0.32f)
                targetXs.forEachIndexed { idx, xPos ->
                    if (idx == clickIdx) {
                        val btn = Element(xPos, -0.005f, 0.28f, 0.135f, Shaders.SOLID).apply {
                            radius = 0.0675f
                            color = if (handPressed) floatArrayOf(0.22f, 0.86f, 0.48f, 0.96f) else floatArrayOf(0.24f, 0.56f, 1f, 0.56f)
                            hitPad = 0.035f
                            lift = 0.04f
                            z = 0.01f
                            onClick = {
                                val tapDur = if (downAt > 0L) (SystemClock.uptimeMillis() - downAt).coerceIn(40L, 450L) else 0L
                                tutorial.onPinchClickButton(tapDur)
                                if (tutorial.step != TutorialController.Step.PINCH_CLICK) {
                                    prefs.holdMs = tutorial.recommendedHoldMs
                                }
                                buildTutorial()
                            }
                        }
                        tutorialClickBtn = btn
                        tutorialPanel.add(btn)
                        tutorialPanel.add(Element(xPos, -0.005f, 0.30f, 0.155f, Shaders.RING).apply {
                            z = 0.011f; color = floatArrayOf(0.45f, 0.85f, 1f, 0.90f)
                        })
                        label(tutorialPanel, "Pinch", xPos, -0.005f, 0.042f, 700, 14f).z = 0.015f
                    } else {
                        val done = idx < clickIdx
                        tutorialPanel.add(Element(xPos, -0.005f, 0.24f, 0.115f, Shaders.SOLID).apply {
                            radius = 0.0575f
                            color = if (done) floatArrayOf(0.20f, 0.78f, 0.40f, 0.28f) else floatArrayOf(1f, 1f, 1f, 0.09f)
                            z = 0.007f
                        })
                        if (done) {
                            tutorialPanel.add(Element(xPos, -0.005f, 0.052f, 0.052f, Shaders.IMAGE).apply {
                                tex = text.glyph(Glyph.CHECK).id; z = 0.011f
                            })
                        }
                    }
                }
                tutorialPanel.add(Element(0f, -0.125f, 0.60f, 0.024f, Shaders.SOLID).apply {
                    radius = 0.012f; color = floatArrayOf(1f, 1f, 1f, 0.18f); z = 0.007f
                })
                val barPct = if (handPressed) 1f else (closeness * 0.90f).coerceAtLeast(0.04f)
                val cw = 0.60f * barPct
                val fillBar = Element(-0.30f + cw / 2f, -0.125f, cw, 0.024f, Shaders.SOLID).apply {
                    radius = 0.012f
                    color = if (handPressed) floatArrayOf(0.24f, 0.90f, 0.50f, 1f) else floatArrayOf(0.36f, 0.72f, 1f, 0.92f)
                    z = 0.009f
                }
                tutorialClosenessFill = fillBar
                tutorialPanel.add(fillBar)
                label(tutorialPanel, if (handSeen) "Touch thumb & index together firmly" else "Bring your hand back into view", 0f, -0.178f, 0.028f, 450, 44f, alpha = 0.78f).z = 0.008f
            }

            TutorialController.Step.PINCH_SLIDE -> {
                label(tutorialPanel, "Pinch & hold to slide", 0f, 0.23f, 0.056f, 700, 28f).z = 0.008f
                label(tutorialPanel, "Hold pinch for a moment on the knob, then drag right past 65%", 0f, 0.155f, 0.032f, 500, 48f, alpha = 0.90f).z = 0.008f
                val trackW = 0.82f
                val track = Element(0f, -0.015f, trackW, 0.06f, Shaders.SOLID).apply {
                    radius = 0.03f
                    color = floatArrayOf(1f, 1f, 1f, 0.20f)
                    slider = true
                    hitPad = 0.06f
                    z = 0.007f
                }
                tutorialSliderTrack = track
                tutorialPanel.add(track)
                val fillW = (trackW * tutorial.sliderValue).coerceAtLeast(0.06f)
                tutorialPanel.add(Element(-trackW / 2f + fillW / 2f, -0.015f, fillW, 0.06f, Shaders.SOLID).apply {
                    radius = 0.03f
                    color = floatArrayOf(0.24f, 0.84f, 0.52f, 0.92f)
                    z = 0.009f
                })
                val knobX = -trackW / 2f + trackW * tutorial.sliderValue
                tutorialPanel.add(Element(knobX, -0.015f, 0.115f, 0.115f, Shaders.SOLID).apply {
                    radius = 0.0575f
                    color = floatArrayOf(1f, 1f, 1f, 0.98f)
                    slider = true
                    hitPad = 0.04f
                    z = 0.012f
                })
                val pct = (tutorial.sliderValue * 100f).toInt()
                label(tutorialPanel, "Slide to 65%  ·  $pct%", 0f, -0.14f, 0.034f, 600, 26f, alpha = 0.9f).z = 0.008f
            }

            TutorialController.Step.COMPLETE -> {
                tutorialPanel.add(Element(0f, 0.195f, 0.125f, 0.125f, Shaders.SOLID).apply {
                    radius = 0.0625f; color = floatArrayOf(0.20f, 0.80f, 0.44f, 0.96f); z = 0.008f
                })
                tutorialPanel.add(Element(0f, 0.195f, 0.070f, 0.070f, Shaders.IMAGE).apply {
                    tex = text.glyph(Glyph.CHECK).id; z = 0.012f
                })
                label(tutorialPanel, "Calibrated for your hand", 0f, 0.075f, 0.058f, 700, 28f).z = 0.008f
                label(tutorialPanel, "Trigger: ${prefs.pinchPct}%  ·  Tap/Hold split: ${tutorial.recommendedHoldMs} ms", 0f, -0.002f, 0.033f, 550, 44f, alpha = 0.88f).z = 0.008f
                tutorialPanel.add(Element(-0.18f, -0.12f, 0.35f, 0.105f, Shaders.SOLID).apply {
                    radius = 0.0525f; color = floatArrayOf(1f, 1f, 1f, 0.96f); hitPad = 0.015f; z = 0.01f
                    onClick = { exitTutorial(true) }
                })
                label(tutorialPanel, "Continue", -0.18f, -0.12f, 0.042f, 700, 18f).apply {
                    color = floatArrayOf(0.08f, 0.09f, 0.14f, 1f); z = 0.013f
                }
                tutorialPanel.add(Element(0.20f, -0.12f, 0.32f, 0.105f, Shaders.SOLID).apply {
                    radius = 0.0525f; color = floatArrayOf(1f, 1f, 1f, 0.18f); hitPad = 0.015f; z = 0.01f
                    onClick = { tutorial.start(); buildTutorial() }
                })
                label(tutorialPanel, "Recalibrate", 0.20f, -0.12f, 0.038f, 600, 18f).z = 0.013f
            }
        }

        // Persistent bottom helper bar: fix camera orientation in 1 tap or skip tutorial.
        val barY = -0.34f
        tutorialPanel.add(Element(0f, barY, 0.88f, 0.115f, Shaders.GLASS).apply {
            radius = 0.0575f; color = floatArrayOf(0f, 0f, 0f, 0.12f)
        })
        fun helperBtn(labelText: String, x: Float, w: Float, active: Boolean = false, action: () -> Unit) {
            tutorialPanel.add(Element(x, barY, w, 0.082f, Shaders.SOLID).apply {
                radius = 0.041f
                color = if (active) floatArrayOf(0.24f, 0.78f, 0.40f, 0.92f) else floatArrayOf(1f, 1f, 1f, 0.14f)
                hitPad = 0.012f; z = 0.008f
                onClick = action
            })
            label(tutorialPanel, labelText, x, barY, 0.032f, 600, 18f).z = 0.012f
        }
        helperBtn(if (prefs.cameraFlip180) "Flip 180° ON" else "Flip 180°", -0.27f, 0.28f, prefs.cameraFlip180) {
            prefs.cameraFlip180 = !prefs.cameraFlip180
            environment.camFlip = prefs.cameraFlip180
            host.settingsChanged()
            buildTutorial()
        }
        helperBtn(if (prefs.cameraMirror) "Mirror ON" else "Mirror", 0.02f, 0.25f, prefs.cameraMirror) {
            prefs.cameraMirror = !prefs.cameraMirror
            environment.camMirror = prefs.cameraMirror
            host.settingsChanged()
            buildTutorial()
        }
        helperBtn("Skip", 0.29f, 0.22f, false) { exitTutorial(false) }
    }

    // ---------------------------------------------------------------- UI construction

    fun setApps(list: List<AppEntry>) {
        apps = list
        buildHome()
    }

    private fun label(
        panel: Panel, value: String, x: Float, y: Float, em: Float,
        weight: Int = 500, maxEm: Float = 40f, align: Float = 0f, alpha: Float = 1f,
    ): Element {
        val t = text.text(value, weight, maxEm)
        val h = em * t.height / TextPainter.PX
        val w = h * t.width / t.height
        return panel.add(Element(x - align * w / 2f, y, w, h, Shaders.IMAGE).apply {
            tex = t.id
            color = floatArrayOf(1f, 1f, 1f, alpha)
        })
    }

    private fun button(
        panel: Panel, glyph: Glyph, x: Float, y: Float, size: Float,
        selected: Boolean = false, glass: Boolean = false, pill: Boolean = false, tooltip: String? = null, action: () -> Unit,
    ) {
        val base = if (glass) Element(x, y, size, size, Shaders.GLASS).apply { color = floatArrayOf(0f, 0f, 0f, 0f) }
        else Element(x, y, size, size, Shaders.SOLID).apply {
            color = when {
                selected -> floatArrayOf(1f, 1f, 1f, 0.28f)
                pill -> floatArrayOf(0.05f, 0.06f, 0.10f, 0.72f)
                else -> floatArrayOf(1f, 1f, 1f, 0f)
            }
        }
        base.radius = size / 2
        base.tooltip = tooltip
        base.onClick = action
        panel.add(base)
        panel.add(Element(x, y, size * 0.5f, size * 0.5f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.008f })
    }

    private fun buildTabs(): Unit = tabs.rebuild {
        tabs.add(Element(0f, 0f, 0.89f, 0.19f, Shaders.GLASS).apply { radius = 0.095f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        button(tabs, Glyph.APPS, -0.34f, 0f, 0.15f, tab == Tab.APPS, tooltip = "Apps") { show(Tab.APPS) }
        button(tabs, Glyph.SCREEN, -0.17f, 0f, 0.15f, tab == Tab.PC, tooltip = "YouTube & PC") { show(Tab.PC) }
        button(tabs, Glyph.ENVIRONMENT, 0f, 0f, 0.15f, tab == Tab.ENVIRONMENTS, tooltip = "Worlds") { show(Tab.ENVIRONMENTS) }
        button(tabs, Glyph.SETTINGS, 0.17f, 0f, 0.15f, tab == Tab.SETTINGS, tooltip = "Settings") { show(Tab.SETTINGS) }
        button(tabs, Glyph.EXIT, 0.34f, 0f, 0.15f, tooltip = "Exit VYRA") { host.exit() }
    }

    private fun show(next: Tab) {
        tab = next
        buildTabs()
        home.elements.clear()
        home.alpha = 0f
        buildHome()
    }

    private fun buildHome(): Unit = home.rebuild {
        when (tab) {
            Tab.APPS -> buildApps()
            Tab.ENVIRONMENTS -> buildEnvironments()
            Tab.SETTINGS -> buildSettings()
            Tab.PC -> buildPc()
        }
    }

    private fun buildApps() {
        val barY = 0.56f
        val hasWindows = windows.isNotEmpty()
        val hasFilter = appQuery.isNotEmpty() || onlyFavorites || appSearchActive
        val favX = if (hasWindows) -0.45f else -0.36f
        val favW = if (hasWindows) 0.30f else 0.34f
        home.add(Element(favX, barY, favW, 0.082f, Shaders.GLASS).apply {
            radius = 0.041f
            color = if (onlyFavorites) floatArrayOf(0.95f, 0.72f, 0.18f, 0.28f) else floatArrayOf(0f, 0f, 0f, 0f)
            hitPad = 0.012f
            tooltip = if (onlyFavorites) "Show all apps" else "Show favorites"
            onClick = { onlyFavorites = !onlyFavorites; page = 0; buildHome() }
        })
        home.add(Element(favX - favW / 2f + 0.046f, barY, 0.038f, 0.038f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.STAR).id; z = 0.008f
        })
        label(home, if (onlyFavorites) "Favorites" else "All Apps", favX + 0.025f, barY, 0.032f, 650).z = 0.008f

        val searchX = when {
            hasWindows && hasFilter -> 0.02f
            hasWindows -> 0.10f
            hasFilter -> 0.10f
            else -> 0.18f
        }
        val searchW = when {
            hasWindows && hasFilter -> 0.44f
            hasWindows -> 0.58f
            hasFilter -> 0.50f
            else -> 0.66f
        }
        home.add(Element(searchX, barY, searchW, 0.082f, Shaders.GLASS).apply {
            radius = 0.041f
            color = if (appSearchActive) floatArrayOf(0.24f, 0.56f, 1f, 0.28f) else floatArrayOf(0f, 0f, 0f, 0f)
            hitPad = 0.012f
            tooltip = "Search installed apps"
            onClick = { showAppSearchKeyboard() }
        })
        home.add(Element(searchX - searchW / 2f + 0.048f, barY, 0.038f, 0.038f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.SEARCH).id; z = 0.008f
        })
        label(
            home,
            if (appQuery.isNotEmpty()) appQuery else "Search apps",
            searchX + 0.025f,
            barY,
            0.033f,
            600,
            maxEm = 15f,
            alpha = if (appQuery.isNotEmpty()) 0.98f else 0.72f,
        ).z = 0.008f

        if (hasFilter) {
            val clearX = if (hasWindows) 0.34f else 0.45f
            home.add(Element(clearX, barY, 0.12f, 0.082f, Shaders.GLASS).apply {
                radius = 0.041f; color = floatArrayOf(1f, 1f, 1f, 0.12f); hitPad = 0.012f
                tooltip = "Clear filter"
                onClick = {
                    appQuery = ""; onlyFavorites = false; appSearchActive = false
                    hideKeyboard(); page = 0; buildHome()
                }
            })
            home.add(Element(clearX, barY, 0.034f, 0.034f, Shaders.IMAGE).apply {
                tex = text.glyph(Glyph.CLOSE).id; z = 0.008f
            })
        }
        if (hasWindows) {
            val closeX = 0.53f
            home.add(Element(closeX, barY, 0.16f, 0.082f, Shaders.SOLID).apply {
                radius = 0.041f; color = floatArrayOf(1f, 1f, 1f, 0.18f); hitPad = 0.014f
                tooltip = "Return to open windows"
                onClick = { setHome(false) }
            })
            label(home, "Done", closeX, barY, 0.032f, 650).z = 0.008f
        }

        if (apps.isEmpty()) {
            label(home, "Loading apps…", 0f, 0f, 0.05f)
            return
        }
        val filtered = AppRepository.filterApps(apps, appQuery, onlyFavorites, prefs.favoriteApps)
        if (filtered.isEmpty()) {
            label(home, if (onlyFavorites) "No favorite apps yet" else "No apps match \"$appQuery\"", 0f, 0.04f, 0.042f, 600, alpha = 0.85f)
            pageCount = 1; page = 0
            return
        }
        val favs = prefs.favoriteApps
        val pages = filtered.chunked(PER_PAGE)
        pageCount = pages.size
        page = page.coerceIn(0, pageCount - 1)
        pages.forEachIndexed { p, list ->
            list.forEachIndexed { i, app ->
                val (gx, gy) = slot(i)
                if (app.backTex == 0) {
                    app.backTex = Gl.texture(app.back)
                    app.frontTex = Gl.texture(app.front)
                }
                home.add(Element(gx, gy + 0.03f, 0.205f, 0.205f, Shaders.IMAGE).apply {
                    radius = 0.1025f
                    tex = app.backTex
                    front = app.frontTex
                    lift = 0.07f
                    hitPad = 0.03f
                    page = p
                    onClick = { open(app) }
                    onLong = { host.launchOnPhone(app.component) }
                })
                val title = if (app.component in favs) "★ ${app.label}" else app.label
                label(home, title, gx, gy - 0.115f, 0.037f, 550, 7.6f).page = p
            }
        }
        if (pageCount > 1) {
            val step = minOf(0.052f, 0.85f / pageCount)
            val dotY = -0.585f
            repeat(pageCount) { p ->
                val x = (p - (pageCount - 1) / 2f) * step
                val selected = p == page
                val diameter = if (selected) .018f else .011f
                home.add(Element(x, dotY, step, 0.060f, Shaders.SOLID).apply {
                    radius = minOf(step, h) / 2
                    color = floatArrayOf(1f, 1f, 1f, 0f)
                    onClick = { goTo(p) }
                })
                home.add(Element(x, dotY, diameter, diameter, Shaders.SOLID).apply {
                    radius = diameter / 2
                    color = floatArrayOf(1f, 1f, 1f, if (selected) .86f else .28f)
                    z = .005f
                })
            }
        }
    }

    private fun goTo(target: Int) {
        if (pageCount <= 1) return
        val next = ((target % pageCount) + pageCount) % pageCount
        if (next == page) return
        if (target < 0) pageAnim = next + 1f
        else if (target >= pageCount) pageAnim = next - 1f
        page = next
        buildHome()
    }

    private fun buildEnvironments() {
        val muted = prefs.worldMuted
        home.add(Element(0f, 0.455f, 1.34f, 0.115f, Shaders.GLASS).apply {
            radius = 0.0575f; color = floatArrayOf(0f, 0f, 0f, 0f)
        })
        label(
            home,
            if (prefs.environment == Environment.CAMERA && immersion == 0) "Worlds  ·  Live + Sound"
            else if (muted) "Worlds  ·  Live (Muted)"
            else "Worlds  ·  Live + Sound",
            -0.58f, 0.455f, 0.040f, 650, align = -1f,
        ).z = 0.006f
        home.add(Element(0.45f, 0.455f, 0.36f, 0.084f, Shaders.SOLID).apply {
            radius = 0.042f
            color = if (muted) floatArrayOf(0.85f, 0.34f, 0.34f, 0.30f) else floatArrayOf(0.24f, 0.62f, 1f, 0.28f)
            hitPad = 0.012f; z = 0.006f
            tooltip = if (muted) "Unmute world sound" else "Mute world sound"
            onClick = { toggleWorldMute() }
        })
        home.add(Element(0.325f, 0.455f, 0.042f, 0.042f, Shaders.IMAGE).apply {
            tex = text.glyph(if (muted) Glyph.MUTE else Glyph.VOLUME).id; z = 0.01f
        })
        label(home, if (muted) "Muted" else "Sound On", 0.495f, 0.455f, 0.035f, 650).z = 0.01f

        val entries = listOf(0 to "Lake", 1 to "Moon", 2 to "Dunes") +
            Environment.PHOTO_NAMES.mapIndexed { i, name -> (Environment.PHOTO_BASE + i) to name } +
            (Environment.CAMERA to "Real world")
        entries.forEachIndexed { i, (kind, name) ->
            val x = ((i % 3) - 1) * 0.46f
            val y = 0.22f - (i / 3) * 0.295f
            val card = if (kind != Environment.CAMERA) Element(x, y, 0.42f, 0.255f, Shaders.IMAGE).apply { tex = thumbnails[kind] }
            else Element(x, y, 0.42f, 0.255f, Shaders.GLASS).apply { color = floatArrayOf(0f, 0f, 0f, 0f) }
            card.radius = 0.045f
            card.lift = 0.05f
            card.onClick = {
                prefs.environment = kind
                environment.select(kind)
                if (kind != Environment.CAMERA) { immersion = 0; environment.immersion = 0f }
                statusText = ""
                syncWorldAudioNow()
                host.settingsChanged()
                buildHome()
            }
            home.add(card)
            val selected = prefs.environment == kind
            label(home, if (selected) "● $name" else name, x, y - 0.085f, 0.036f, 650).apply { z = 0.01f; lift = 0.05f }
        }
        if (prefs.environment != Environment.CAMERA) return
        val y = -0.58f
        home.add(Element(0f, y, 1.26f, 0.14f, Shaders.GLASS).apply { radius = 0.07f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        label(home, "Blend", -0.57f, y, 0.042f, 600, align = -1f).z = 0.005f
        for ((k, name) in listOf("Lake", "Moon", "Dunes").withIndex()) {
            val x = -0.2f + k * 0.17f
            home.add(Element(x, y, 0.15f, 0.085f, Shaders.SOLID).apply {
                radius = 0.0425f
                color = floatArrayOf(1f, 1f, 1f, if (prefs.blendKind == k) 0.32f else 0.1f)
                hitPad = 0.01f
                onClick = {
                    prefs.blendKind = k
                    environment.immersionKind = k
                    if (immersion == 0) setImmersion(50)
                    syncWorldAudioNow()
                    buildHome()
                }
            })
            label(home, name, x, y, 0.036f, 600).z = 0.008f
        }
        for ((glyph, x, d) in listOf(Triple(Glyph.MINUS, 0.3f, -25), Triple(Glyph.PLUS, 0.55f, 25))) {
            home.add(Element(x, y, 0.095f, 0.095f, Shaders.SOLID).apply {
                radius = 0.0475f; color = floatArrayOf(1f, 1f, 1f, 0.14f); hitPad = 0.012f
                tooltip = if (d < 0) "Less" else "More"
                onClick = { setImmersion(immersion + d); buildHome() }
            })
            home.add(Element(x, y, 0.048f, 0.048f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.008f })
        }
        label(home, "$immersion%", 0.425f, y, 0.04f, 650).z = 0.005f
    }

    private fun toggleWorldMute() {
        prefs.worldMuted = !prefs.worldMuted
        statusText = ""
        syncWorldAudioNow()
        if (homeVisible && (tab == Tab.ENVIRONMENTS || tab == Tab.SETTINGS)) buildHome()
        if (wrist.visible) {
            wristUntil = maxOf(wristUntil, SystemClock.uptimeMillis() + 5500)
            buildWrist()
        }
        toast(if (prefs.worldMuted) "World sound muted" else "World sound unmuted")
    }

    private fun syncWorldAudioNow() {
        val audioKind = when {
            tutorial.active || scanning || locating -> -1
            prefs.environment == Environment.CAMERA -> if (immersion > 0) prefs.blendKind else -1
            else -> prefs.environment
        }
        val audioLevel = when {
            audioKind < 0 -> 0f
            prefs.environment == Environment.CAMERA -> immersion / 100f
            else -> environment.fade
        }
        val muted = prefs.worldMuted
        if (audioKind != lastAudioKind || abs(audioLevel - lastAudioLevel) > 0.02f || muted != lastAudioMuted) {
            lastAudioKind = audioKind
            lastAudioLevel = audioLevel
            lastAudioMuted = muted
            host.syncWorldAudio(audioKind, audioLevel, muted)
        }
    }

    private fun setImmersion(percent: Int) {
        val next = percent.coerceIn(0, 100)
        if (prefs.environment != Environment.CAMERA) return
        if (immersion == 0 && next > 0) environment.immersionToward(deg(atan2(headNow[8], headNow[10])))
        immersion = next
        environment.immersionKind = prefs.blendKind
        environment.immersion = next / 100f
        statusText = ""
        syncWorldAudioNow()
    }

    private var flashlight = false

    fun updateFlashlight(enabled: Boolean, error: String?) {
        if (flashlight != enabled) {
            flashlight = enabled
            if (tab == Tab.SETTINGS) buildHome()
        }
        if (error != null) toast(error)
    }

    private fun buildSettings() {
        val w = 1.48f
        val totalH = 1.44f
        home.add(Element(0f, 0f, w, totalH, Shaders.GLASS).apply { radius = 0.095f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        home.add(Element(0f, 0f, w, totalH, Shaders.SOLID).apply { radius = 0.095f; color = floatArrayOf(0.06f, 0.07f, 0.10f, 0.36f); z = 0.001f })

        fun changed() {
            environment.camFlip = prefs.cameraFlip180
            environment.camMirror = prefs.cameraMirror
            host.settingsChanged()
            buildHome()
        }

        // Header + iOS segmented control
        label(home, "Settings", -w / 2 + 0.10f, 0.61f, 0.056f, weight = 700, align = -1f).z = 0.006f
        val segW = 1.28f
        val segY = 0.495f
        home.add(Element(0f, segY, segW, 0.086f, Shaders.SOLID).apply {
            radius = 0.043f; color = floatArrayOf(1f, 1f, 1f, 0.10f); z = 0.002f
        })
        val tabNames = arrayOf("Gestures", "Display", "Camera")
        val itemW = (segW - 0.02f) / tabNames.size
        tabNames.forEachIndexed { idx, name ->
            val sx = (idx - 1) * itemW
            val active = settingsTab == idx
            home.add(Element(sx, segY, itemW - 0.008f, 0.072f, Shaders.SOLID).apply {
                radius = 0.036f
                color = if (active) floatArrayOf(1f, 1f, 1f, 0.24f) else floatArrayOf(1f, 1f, 1f, 0.001f)
                z = 0.004f
                hitPad = 0.008f
                onClick = {
                    if (settingsTab != idx) {
                        settingsTab = idx
                        buildHome()
                    }
                }
            })
            label(home, name, sx, segY, 0.038f, weight = if (active) 700 else 500, alpha = if (active) 1f else 0.72f).z = 0.009f
        }

        val cardW = 1.32f
        val rowH = if (settingsTab == 1) 0.092f else 0.116f
        var curY = 0.39f

        fun sectionTitle(textStr: String) {
            curY -= 0.032f
            label(home, textStr, -cardW / 2 + 0.04f, curY, 0.029f, weight = 600, align = -1f, alpha = 0.56f).z = 0.006f
            curY -= 0.036f
        }

        fun groupCard(count: Int, block: ((Int) -> Float) -> Unit) {
            val boxH = count * rowH + 0.02f
            val boxCy = curY - boxH / 2f
            home.add(Element(0f, boxCy, cardW, boxH, Shaders.SOLID).apply {
                radius = 0.046f; color = floatArrayOf(1f, 1f, 1f, 0.085f); z = 0.002f
            })
            var rowIdx = 0
            block {
                val ry = curY - 0.01f - (rowIdx + 0.5f) * rowH
                if (rowIdx > 0) {
                    home.add(Element(0.02f, ry + rowH / 2f, cardW - 0.10f, 0.0025f, Shaders.SOLID).apply {
                        color = floatArrayOf(1f, 1f, 1f, 0.10f); z = 0.004f
                    })
                }
                rowIdx++
                ry
            }
            curY -= boxH + 0.018f
        }

        fun toggleRow(ry: Float, title: String, value: Boolean, refresh: Boolean = true, set: (Boolean) -> Unit) {
            label(home, title, -cardW / 2 + 0.055f, ry, 0.040f, weight = 500, align = -1f).z = 0.007f
            val sx = cardW / 2 - 0.125f
            home.add(Element(sx, ry, 0.150f, 0.082f, Shaders.SOLID).apply {
                radius = 0.041f
                color = if (value) floatArrayOf(0.20f, 0.78f, 0.35f, 1f) else floatArrayOf(1f, 1f, 1f, 0.20f)
                z = 0.005f
                hitPad = 0.014f
                onClick = {
                    set(!value)
                    if (refresh) changed()
                }
            })
            home.add(Element(sx + if (value) 0.032f else -0.032f, ry, 0.066f, 0.066f, Shaders.SOLID).apply {
                radius = 0.033f; z = 0.011f
            })
        }

        fun stepperRow(ry: Float, title: String, value: String, change: (Int) -> Unit) {
            label(home, title, -cardW / 2 + 0.055f, ry, 0.040f, weight = 500, align = -1f).z = 0.007f
            for ((glyph, x, d) in listOf(Triple(Glyph.MINUS, cardW / 2 - 0.39f, -1), Triple(Glyph.PLUS, cardW / 2 - 0.09f, 1))) {
                home.add(Element(x, ry, 0.082f, 0.082f, Shaders.SOLID).apply {
                    radius = 0.041f; color = floatArrayOf(1f, 1f, 1f, 0.15f); z = 0.005f; hitPad = 0.01f
                    tooltip = if (d < 0) "Decrease" else "Increase"
                    onClick = { change(d); changed() }
                })
                home.add(Element(x, ry, 0.040f, 0.040f, Shaders.IMAGE).apply { tex = text.glyph(glyph).id; z = 0.01f })
            }
            label(home, value, cardW / 2 - 0.24f, ry, 0.037f, 600).z = 0.007f
        }

        when (settingsTab) {
            0 -> {
                sectionTitle("PINCH & CALIBRATION")
                groupCard(3) { nextY ->
                    toggleRow(nextY(0), "Hand tracking (pinch)", prefs.hands) { prefs.hands = it }
                    stepperRow(nextY(1), "Pinch trigger", "${prefs.pinchPct}%") { prefs.pinchPct += it * 2 }
                    stepperRow(nextY(2), "Tap / Hold split", "${prefs.holdMs} ms") { prefs.holdMs += it * 20 }
                }
                sectionTitle("POINTER & MENUS")
                groupCard(4) { nextY ->
                    toggleRow(nextY(0), "Gaze to select", prefs.dwell) { prefs.dwell = it }
                    toggleRow(nextY(1), "Aim with hand in headset", prefs.handPointer) { prefs.handPointer = it }
                    toggleRow(nextY(2), "Open palm opens All Apps", prefs.wristMenu) { prefs.wristMenu = it }
                    toggleRow(nextY(3), "Compact palm strip only", prefs.compactPalmBar) { prefs.compactPalmBar = it }
                }
            }
            1 -> {
                sectionTitle("SPATIAL WORLD")
                groupCard(4) { nextY ->
                    toggleRow(nextY(0), "VR headset view", prefs.stereo) { prefs.stereo = it }
                    toggleRow(nextY(1), "Sticky world (AR lock)", prefs.stickyWorld) { prefs.stickyWorld = it }
                    toggleRow(nextY(2), "World ambient sound", !prefs.worldMuted) {
                        prefs.worldMuted = !it; statusText = ""; syncWorldAudioNow()
                    }
                    stepperRow(nextY(3), "Volume", host.volume(0)) { host.volume(it) }
                }
                sectionTitle("OPTICS & RECORDING")
                groupCard(4) { nextY ->
                    stepperRow(nextY(0), "Eye distance (IPD)", "${prefs.ipdMm} mm") { prefs.ipdMm += it }
                    stepperRow(nextY(1), "Field of view", "${100 * 42 / prefs.lensMm}%") { prefs.lensMm -= it * 2 }
                    stepperRow(nextY(2), "Lens correction", "${prefs.distortion}%") { prefs.distortion += it * 10 }
                    toggleRow(nextY(3), "Record demo video (1080p)", prefs.demo) { prefs.demo = it }
                }
            }
            else -> {
                sectionTitle("CAMERA & PASSTHROUGH")
                groupCard(4) { nextY ->
                    toggleRow(nextY(0), "Wide camera (CameraX)", prefs.wideCamera) { prefs.wideCamera = it }
                    toggleRow(nextY(1), "Flip camera 180°", prefs.cameraFlip180) { prefs.cameraFlip180 = it }
                    toggleRow(nextY(2), "Mirror camera left/right", prefs.cameraMirror) { prefs.cameraMirror = it }
                    toggleRow(nextY(3), "Flashlight", flashlight, refresh = false) { host.setFlashlight(it) }
                }
            }
        }

        val btnY = -0.59f
        val items = buildList<Triple<String, Boolean, () -> Unit>> {
            add(Triple("Recalibrate", true) { startTutorial() })
            add(Triple("Recenter", false) { host.recenter() })
            if (room.active) add(Triple("Rescan", false) { host.rescan() })
        }
        val bw = if (items.size == 3) 0.39f else 0.54f
        val gap = if (items.size == 3) 0.43f else 0.60f
        items.forEachIndexed { i, (title, accent, action) ->
            val x = (i - (items.size - 1) / 2f) * gap
            home.add(Element(x, btnY, bw, 0.092f, Shaders.SOLID).apply {
                radius = 0.046f
                color = if (accent) floatArrayOf(0.20f, 0.52f, 1.0f, 0.34f) else floatArrayOf(1f, 1f, 1f, 0.14f)
                z = 0.004f
                hitPad = 0.012f
                onClick = action
            })
            label(home, title, x, btnY, 0.038f, 600).z = 0.01f
        }
    }

    // ---------------------------------------------------------------- PC / Mac screen

    private fun buildPc() {
        refreshPcConfig()
        val w = 1.36f
        home.add(Element(0f, 0f, w, 1.06f, Shaders.GLASS).apply { radius = 0.09f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        label(home, "Media  ·  YouTube  ·  Mac / PC", 0f, 0.40f, 0.054f, 700).z = 0.005f
        home.add(Element(-0.305f, 0.255f, 0.56f, 0.115f, Shaders.SOLID).apply {
            radius = 0.0575f; color = floatArrayOf(0.92f, 0.14f, 0.20f, 0.94f); hitPad = 0.015f
            onClick = { openYouTube() }
        })
        label(home, "Open YouTube VR", -0.305f, 0.255f, 0.036f, 650, 26f).z = 0.008f
        home.add(Element(0.305f, 0.255f, 0.56f, 0.115f, Shaders.SOLID).apply {
            radius = 0.0575f; color = floatArrayOf(0.24f, 0.46f, 0.98f, 0.90f); hitPad = 0.015f
            onClick = { host.openCinemaPicker() }
        })
        label(home, "Local Cinema (Video)", 0.305f, 0.255f, 0.036f, 650, 26f).z = 0.008f
        val placeText = when {
            macCode.isNotEmpty() && macHost != null -> "Mac over Wi-Fi ($macHost)"
            macCode.isNotEmpty() -> "Mac companion (Wi-Fi or USB)"
            pcHost.isEmpty() -> "No Mac code or PC address set yet"
            PcStreamProtocol.isUsb(pcHost) -> "PC over USB cable"
            else -> "PC at $pcHost:$pcPort"
        }
        label(home, placeText, 0f, 0.125f, 0.037f, 550, 32f, alpha = 0.9f).z = 0.005f
        val activeWin: Window3D? = macWindow?.takeIf { !it.closed } ?: pcWindow?.takeIf { !it.closed }
        if (activeWin == null) {
            val sub = if (macCode.isEmpty() && pcHost.isEmpty()) "Enter code@IP, 8-digit Mac code, usb, or IP on the start screen" else "Not open"
            label(home, sub, 0f, 0.02f, 0.033f, 500, 38f, alpha = 0.85f).z = 0.005f
            home.add(Element(0f, -0.095f, 0.56f, 0.11f, Shaders.SOLID).apply {
                radius = 0.055f; color = floatArrayOf(1f, 1f, 1f, 0.2f); hitPad = 0.015f
                onClick = { openRemoteScreen() }
            })
            label(home, if (macCode.isNotEmpty()) "Open Mac screen" else "Open PC screen", 0f, -0.095f, 0.043f, 650, 24f).z = 0.008f
        } else {
            val state = when (activeWin) {
                is MacWindow -> if (activeWin.videoW > 0) "${activeWin.detail}  ·  ${activeWin.videoW}×${activeWin.videoH}" else activeWin.detail
                is PcWindow -> if (activeWin.streaming && activeWin.videoWidth > 0) "${activeWin.status}  ·  ${activeWin.videoWidth}×${activeWin.videoHeight}" else activeWin.status
                else -> ""
            }
            label(home, state, 0f, 0.02f, 0.035f, 500, 35f, alpha = 0.9f).z = 0.005f
            val actions = listOf(
                Triple(-0.165f, "Reconnect") {
                    when (activeWin) {
                        is MacWindow -> activeWin.reconnect()
                        is PcWindow -> activeWin.reconnect()
                    }
                },
                Triple(0.165f, "Close window") { close(activeWin) },
            )
            for ((x, caption, action) in actions) {
                home.add(Element(x, -0.095f, 0.31f, 0.11f, Shaders.SOLID).apply {
                    radius = 0.055f; color = floatArrayOf(1f, 1f, 1f, 0.18f); hitPad = 0.012f
                    onClick = action
                })
                label(home, caption, x, -0.095f, 0.039f, 600, 21f).z = 0.008f
            }
        }
        val hint = when {
            macCode.isNotEmpty() -> "Open VYRA.app on your Mac and click Start sharing over Wi-Fi."
            PcStreamProtocol.isUsb(pcHost) -> "Run start-pc-stream-usb.bat on your PC and keep USB connected."
            else -> "Enter code@IP from VYRA.app on Mac, or PC IP / usb on the start screen."
        }
        label(home, hint, 0f, -0.23f, 0.030f, 500, 42f, alpha = 0.75f).z = 0.005f
        val y = -0.36f
        val auto = prefs.pcAuto
        label(home, "Open screen when VR starts", -w / 2 + 0.09f, y, 0.042f, align = -1f).z = 0.005f
        home.add(Element(w / 2 - 0.15f, y, 0.15f, 0.085f, Shaders.SOLID).apply {
            radius = 0.0425f
            color = if (auto) floatArrayOf(0.2f, 0.78f, 0.35f, 1f) else floatArrayOf(1f, 1f, 1f, 0.18f)
            hitPad = 0.02f
            onClick = { prefs.pcAuto = !auto; host.settingsChanged(); buildHome() }
        })
        home.add(Element(w / 2 - 0.15f + if (auto) 0.0325f else -0.0325f, y, 0.07f, 0.07f, Shaders.SOLID).apply { radius = 0.035f; z = 0.01f })
    }

    private fun openRemoteScreen() {
        refreshPcConfig()
        if (macCode.isNotEmpty()) openMac() else openPc()
    }

    private fun openMac() {
        macWindow?.takeIf { !it.closed }?.let { win ->
            windows.remove(win); windows.add(win)
            arrange(); setHome(false); return
        }
        val existing = windows.toList()
        val win = MacWindow(context, macCode, macHost, macPort, host::onGl)
        win.onChanged = {
            if (!win.closed && macWindow === win) {
                buildWindow(win)
                if (tab == Tab.PC && homeVisible) buildHome()
            }
        }
        win.onBadCode = {
            if (macWindow === win) {
                toast("Check your 8-digit Mac pairing code")
                close(win)
            }
        }
        macWindow = win
        windows.add(win)
        buildWindow(win)
        win.setActive(true)
        openWithSlideLayout(win, existing)
        setHome(false)
    }

    private fun openPc() {
        pcWindow?.takeIf { !it.closed }?.let { win ->
            windows.remove(win); windows.add(win)
            arrange(); setHome(false); return
        }
        if (pcHost.isEmpty()) {
            toast("Set your Mac code or PC address on the start screen first"); return
        }
        val win = PcWindow(pcHost, pcPort, host::onGl)
        win.onChanged = {
            if (!win.closed && pcWindow === win) {
                buildWindow(win)
                if (tab == Tab.PC && homeVisible) buildHome()
                if (win.failures > pcFailuresSeen) {
                    pcFailuresSeen = win.failures
                    toast(win.status)
                }
            }
        }
        val existing = windows.toList()
        pcFailuresSeen = 0
        pcWindow = win
        windows.add(win)
        buildWindow(win)
        win.setActive(true)
        openWithSlideLayout(win, existing)
        setHome(false)
    }

    fun onPcPause() {
        pcWindow?.takeIf { !it.closed }?.setActive(false)
        macWindow?.takeIf { !it.closed }?.setActive(false)
        webWindow?.takeIf { !it.closed }?.setActive(false)
    }

    fun onPcResume() {
        pcWindow?.takeIf { !it.closed }?.setActive(true)
        macWindow?.takeIf { !it.closed }?.setActive(true)
        webWindow?.takeIf { !it.closed }?.setActive(true)
    }

    private fun refreshStatus() {
        val now = SystemClock.uptimeMillis()
        if (now < statusAt) return
        statusAt = now + 250L
        val time = timeFormat.format(Date())
        val battery = thermal.batteryPercent
        val temp = thermal.batteryTemp.toInt()
        val finding = room.active && !room.tracked
        val sound = prefs.environment != Environment.CAMERA || immersion > 0
        val muted = prefs.worldMuted
        val count = windows.size
        val value = "$time|$battery|$temp|$finding|${prefs.hands}|$handSeen|$count|$sound|$muted"
        if (value == statusText) return
        statusText = value
        status.rebuild {
            val white = floatArrayOf(1f, 1f, 1f, 1f)
            val mint = floatArrayOf(.39f, 1f, .75f, 1f)
            val amber = floatArrayOf(1f, .73f, .32f, 1f)
            val width = .68f + (if (prefs.hands) .10f else 0f) + (if (finding) .10f else 0f) +
                (if (count > 0) .39f else .12f) + (if (sound) .12f else 0f)
            status.add(Element(0f, 0f, width, .125f, Shaders.GLASS).apply {
                radius = h / 2; color = floatArrayOf(.025f, .035f, .06f, .42f); blocks = false
            })
            var left = -width / 2
            fun icon(glyph: Glyph, x: Float, tint: FloatArray = white, size: Float = .060f) {
                status.add(Element(x, 0f, size, size, Shaders.IMAGE).apply {
                    tex = text.glyph(glyph).id; z = .007f; color = tint
                })
            }
            fun divider(x: Float) {
                status.add(Element(x, 0f, .0035f, .052f, Shaders.SOLID).apply {
                    color = floatArrayOf(1f, 1f, 1f, .30f); z = .004f
                })
            }
            label(status, time, left + .145f, 0f, .042f, 650, 5.7f).z = .007f
            divider(left + .282f)
            val batteryX = left + .347f
            icon(Glyph.BATTERY, batteryX, if (battery in 0..19) amber else white, .075f)
            if (battery > 0) {
                val fill = .039f * battery.coerceAtMost(100) / 100
                status.add(Element(batteryX - .024f + fill / 2, 0f, fill, .021f, Shaders.SOLID).apply {
                    color = if (battery < 20) amber else mint; radius = minOf(w / 2, .004f); z = .009f
                })
            }
            label(status, if (battery < 0) "–" else "$battery%", left + .445f, 0f, .038f, 600).z = .007f
            icon(Glyph.TEMPERATURE, left + .537f, if (temp >= 40) amber else white)
            label(status, "$temp°C", left + .612f, 0f, .038f, 600).z = .007f
            left += .66f
            if (finding) {
                icon(Glyph.RECENTER, left + .05f, amber)
                left += .10f
            }
            if (prefs.hands) {
                icon(Glyph.HAND, left + .05f, if (handSeen) mint else white, .065f)
                left += .10f
            }
            if (count > 0 || sound) divider(left + .012f)
            if (count > 0) {
                status.add(Element(left + .087f, 0f, .14f, .105f, Shaders.SOLID).apply {
                    radius = h / 2; color = floatArrayOf(1f, 1f, 1f, 0f)
                    tooltip = "Open windows"; onClick = { setHome(false) }
                })
                icon(Glyph.SCREEN, left + .063f)
                label(status, count.toString(), left + .12f, 0f, .038f, 600).z = .007f
                button(status, Glyph.ARRANGE, left + .215f, 0f, .11f, tooltip = "Gather windows") { gather() }
                button(status, Glyph.RECENTER, left + .335f, 0f, .11f, tooltip = "Recenter view") { host.recenter() }
                left += .39f
            } else {
                button(status, Glyph.RECENTER, left + .069f, 0f, .11f, tooltip = "Recenter view") { host.recenter() }
                left += .12f
            }
            if (sound) {
                button(status, if (muted) Glyph.MUTE else Glyph.VOLUME, left + .069f, 0f, .11f,
                    tooltip = if (muted) "Unmute world sound" else "Mute world sound") { toggleWorldMute() }
            }
        }
    }

    fun toast(message: String) {
        toastText = message
        toast.rebuild {
            val t = text.text(message, 600, 34f)
            val h = 0.04f * t.height / TextPainter.PX
            val w = h * t.width / t.height
            toast.add(Element(0f, 0f, w + 0.12f, 0.11f, Shaders.GLASS).apply {
                radius = 0.055f; color = floatArrayOf(0f, 0f, 0f, 0.2f); blocks = false
            })
            label(toast, message, 0f, 0f, 0.04f, 600, 34f).z = 0.006f
        }
        toast.targetYaw = deg(atan2(headNow[8], headNow[10]))
        toast.yaw = toast.targetYaw
        toast.visible = true
        toastUntil = SystemClock.uptimeMillis() + 4200
    }

    // ---------------------------------------------------------------- Windows

    private fun open(app: AppEntry) {
        if (app.component == AppRepository.BUILTIN_YOUTUBE) {
            openYouTube()
            return
        }
        if (app.component == AppRepository.BUILTIN_CINEMA) {
            host.openCinemaPicker()
            return
        }
        windows.filterIsInstance<AppWindow>().firstOrNull { it.app === app }?.let {
            windows.remove(it); windows.add(it)
            arrange(); setHome(false); return
        }
        if (shell.service == null && !host.canConnectShell()) {
            toast(if (ShellClient.supported()) "Pair Wireless debugging or Shizuku in setup" else "App windows require Android 11+")
            return
        }
        val existing = windows.toList()
        val window = AppWindow(app, app.landscape, shell)
        window.onWantKeyboard = { host.onGl { if (!window.closed) showKeyboard(window) } }
        windows.add(window)
        buildWindow(window)
        openWithSlideLayout(window, existing)
        setHome(false)
        if (shell.service != null) {
            host.openWindow(window)
        } else {
            waiting.add(window)
            host.reconnect()
        }
    }

    /** Opens the built-in Shizuku-free YouTube WebView window (or brings it to the front). */
    fun openYouTube() {
        webWindow?.takeIf { !it.closed }?.let { win ->
            windows.remove(win); windows.add(win)
            arrange(); setHome(false); return
        }
        val existing = windows.toList()
        val win = host.openYouTube()
        win.onChanged = {
            if (!win.closed && webWindow === win) buildWindow(win)
        }
        win.onWantKeyboard = {
            host.onGl {
                if (!win.closed && !homeVisible) showKeyboard(win)
            }
        }
        webWindow = win
        windows.add(win)
        buildWindow(win)
        openWithSlideLayout(win, existing)
        setHome(false)
        if (windows.size > 1) toast("Opened YouTube (${windows.size} open)")
    }

    /** Opens a local video inside a 2D/3D hardware-accelerated ExoPlayer cinema window. */
    fun openMovie(uri: Uri, name: String) {
        movieWindow?.takeIf { !it.closed }?.let(::close)
        val existing = windows.toList()
        val win = host.openMovieWindow(uri, name)
        win.onChanged = {
            host.onGl { if (!win.closed && movieWindow === win) buildWindow(win) }
        }
        movieWindow = win
        windows.add(win)
        buildWindow(win)
        openWithSlideLayout(win, existing)
        setHome(false)
        toast("Playing $name")
    }

    fun pauseMedia() {
        movieWindow?.takeIf { !it.closed }?.pause()
    }

    fun onShellReady() {
        waiting.forEach(host::openWindow)
        waiting.clear()
    }

    fun onShellFailed(reason: String) {
        if (waiting.isEmpty()) return
        waiting.toList().forEach(::close)
        toast(reason)
    }

    fun onShellLost() {
        openWindows().forEach(::close)
        toast("App host disconnected · tap an app to retry")
    }

    private fun slotOf(w: Window3D): Triple<Float, Float, Float> {
        val dx = w.panel.targetPos[0] - eye[0]
        val dy = w.panel.targetPos[1] - eye[1]
        val dz = w.panel.targetPos[2] - eye[2]
        val d = hypot(hypot(dx, dy), dz).coerceAtLeast(0.1f)
        return Triple(deg(atan2(-dx, -dz)), deg(asin((dy / d).coerceIn(-1f, 1f))), d)
    }

    private fun minCenterSeparationDeg(a: Window3D, da: Float, b: Window3D, db: Float): Float {
        val halfA = deg(atan2(a.width * 0.5f, da.coerceAtLeast(0.8f)))
        val halfB = deg(atan2(b.width * 0.5f, db.coerceAtLeast(0.8f)))
        return (halfA + halfB + 5.5f).coerceIn(28f, 68f)
    }

    private fun overlapsAny(
        yaw: Float,
        pitch: Float,
        dist: Float,
        win: Window3D,
        others: List<Pair<Window3D, Triple<Float, Float, Float>>>,
    ): Boolean = others.any { (other, slot) ->
        abs(slot.third - dist) < 0.45f &&
            abs(slot.second - pitch) < 20f &&
            abs(angle(slot.first - yaw)) < minCenterSeparationDeg(other, slot.third, win, dist)
    }

    /**
     * Opens [newWin] with an iOS-style horizontal slide: if another window occupies the center,
     * smoothly slides that window left or right and glides [newWin] into the freed space beside it.
     */
    private fun openWithSlideLayout(newWin: Window3D, previous: List<Window3D>) {
        val center = if (homeVisible) home.yaw else deg(atan2(headNow[8], headNow[10]))
        val rawPitch = if (homeVisible) home.pitch else deg(asin((-headNow[9]).coerceIn(-1f, 1f)))
        val centerPitch = rawPitch.coerceIn(-12f, 16f)
        newWin.panel.pitchTrim = prefs.defaultPitchTrim

        val activeOthers = previous.filter { !it.closed && it !== newWin && it !== cinema }
        if (activeOthers.isEmpty()) {
            place(newWin, center, centerPitch, 2.0f)
            pin(newWin)
            newWin.panel.settle()
            newWin.panel.alpha = 0f
            newWin.panel.scale = newWin.panel.targetScale * 0.90f
            focused = newWin
            return
        }

        val takenPairs = activeOthers.map { it to slotOf(it) }.toMutableList()
        val frontBlocker = takenPairs
            .filter { (w, slot) ->
                abs(slot.third - 2.0f) < 0.65f &&
                    abs(slot.second - centerPitch) < 22f &&
                    abs(angle(slot.first - center)) < minCenterSeparationDeg(w, slot.third, newWin, 2.0f) * 0.72f
            }
            .minByOrNull { (_, slot) -> abs(angle(slot.first - center)) }

        var slideSide = 1f // +1: new window slides in on the right, blocker slides left (-1)
        var targetSlot: Triple<Float, Float, Float>? = null

        if (frontBlocker != null) {
            val (blocker, bSlot) = frontBlocker
            val otherPairs = takenPairs.filter { it.first !== blocker }
            val leftCrowd = otherPairs.count { angle(it.second.first - center) < 0f }
            val rightCrowd = otherPairs.size - leftCrowd
            slideSide = if (rightCrowd <= leftCrowd) 1f else -1f

            val sep = minCenterSeparationDeg(blocker, bSlot.third, newWin, bSlot.third)
            val halfSep = sep * 0.5f
            val blockerYaw = angle(center - slideSide * halfSep)
            val newYaw = angle(center + slideSide * halfSep)
            val blockerFits = !overlapsAny(blockerYaw, bSlot.second, bSlot.third, blocker, otherPairs)
            val newFits = !overlapsAny(newYaw, bSlot.second, bSlot.third, newWin, otherPairs)
            if (blockerFits && newFits) {
                room.releaseAnchor(blocker)
                place(blocker, blockerYaw, bSlot.second, bSlot.third)
                pin(blocker) // intentionally do not settle(): blocker glides smoothly aside
                targetSlot = Triple(newYaw, bSlot.second, bSlot.third)
            }
        }

        if (targetSlot == null) {
            // Pick nearest non-overlapping side slot using actual angular width of open windows.
            val sep = activeOthers.maxOf { (minCenterSeparationDeg(it, it.distance, newWin, 2.0f)) }.coerceAtLeast(38f)
            val yawCandidates = floatArrayOf(sep, -sep, 2f * sep, -2f * sep, 0f, 3f * sep, -3f * sep)
            for (d in floatArrayOf(2.0f, 2.65f, 3.35f, 4.1f)) {
                for (pOff in floatArrayOf(0f, 24f, -24f, 44f, -44f)) {
                    val pitch = (centerPitch + pOff).coerceIn(-80f, 80f)
                    for (yOff in yawCandidates) {
                        val yaw = angle(center + yOff * slideSide)
                        if (!overlapsAny(yaw, pitch, d, newWin, takenPairs)) {
                            targetSlot = Triple(yaw, pitch, d)
                            break
                        }
                    }
                    if (targetSlot != null) break
                }
                if (targetSlot != null) break
            }
        }

        val chosen = targetSlot ?: findFreeSlot(center, takenPairs.map { it.second }, centerPitch)
        place(newWin, chosen.first, chosen.second, chosen.third)
        pin(newWin)
        newWin.panel.settle()
        // Offset starting pose outward toward the incoming side so it slides cleanly into place.
        val enterSide = if (angle(chosen.first - center) >= -1f) 1f else -1f
        val rRad = rad(chosen.first)
        val rightX = cos(rRad)
        val rightZ = -sin(rRad)
        newWin.panel.pos[0] += rightX * enterSide * 0.44f
        newWin.panel.pos[2] += rightZ * enterSide * 0.44f
        newWin.panel.yaw = angle(chosen.first + enterSide * 10f)
        newWin.panel.alpha = 0f
        newWin.panel.scale = newWin.panel.targetScale * 0.88f
        focused = newWin
    }

    private fun arrange() {
        val center = if (homeVisible) home.yaw else deg(atan2(headNow[8], headNow[10]))
        val rawPitch = if (homeVisible) home.pitch else deg(asin((-headNow[9]).coerceIn(-1f, 1f)))
        val centerPitch = rawPitch.coerceIn(-12f, 16f)
        val taken = windows.filter { it.movedByUser || room.hasAnchor(it) }.map(::slotOf).toMutableList()
        for (w in windows.asReversed()) {
            if (w.movedByUser || room.hasAnchor(w)) continue
            val slot = findFreeSlot(center, taken, centerPitch)
            taken += slot
            place(w, slot.first, slot.second, slot.third)
            pin(w)
        }
        focused = windows.lastOrNull()
    }

    private fun buildWindow(win: Window3D): Unit = win.panel.rebuild {
        val p = win.panel
        val w = win.width
        val h = win.height
        val app = win as? AppWindow
        p.add(Element(0f, -0.02f, w, h, Shaders.SHADOW).apply { radius = 0.06f; z = -0.02f; color = floatArrayOf(0f, 0f, 0f, 0.45f) })
        p.add(Element(0f, 0f, w, h, Shaders.GLASS).apply { radius = 0.055f; color = floatArrayOf(0f, 0f, 0f, 0f) })
        p.add(Element(0f, 0.04f, 0.22f, 0.22f, Shaders.IMAGE).apply {
            radius = 0.11f
            if (app != null) { tex = app.app.backTex; front = app.app.frontTex } else tex = text.glyph(Glyph.SCREEN).id
        })
        label(p, win.title, 0f, -0.14f, 0.045f, 600, 12f)
        if (win is PcWindow) label(p, win.status, 0f, -0.25f, 0.036f, 500, 34f, alpha = 0.85f).z = 0.0008f
        if (win is MacWindow) label(p, win.detail, 0f, -0.25f, 0.036f, 500, 34f, alpha = 0.85f).z = 0.0008f
        if (win is WebWindow) label(p, win.pageStatus, 0f, -0.25f, 0.036f, 500, 34f, alpha = 0.85f).z = 0.0008f
        if (win is MovieWindow) label(p, win.statusText, 0f, -0.25f, 0.036f, 500, 34f, alpha = 0.85f).z = 0.0008f
        p.add(Element(0f, 0f, w, h, Shaders.IMAGE).apply { radius = 0.055f; tex = win.tex; window = win; alpha = if (win.hasFrame) 1f else 0f; z = 0.001f })

        win.firstControl = p.elements.size
        val controls = win.controls
        val gripY = -h / 2 - WindowControls.GRIP_Y
        p.add(Element(WindowControls.GRIP_X, gripY, WindowControls.GRIP_WIDTH, WindowControls.GRIP_HEIGHT, Shaders.SOLID).apply {
            radius = WindowControls.GRIP_HEIGHT / 2
            color = floatArrayOf(1f, 1f, 1f, 0f)
            grab = true; tooltip = "Pinch and drag to move"
        })
        p.add(Element(WindowControls.GRIP_X, gripY, WindowControls.GRIP_BAR_W, WindowControls.GRIP_BAR_H, Shaders.SOLID).apply {
            radius = WindowControls.GRIP_BAR_H / 2; color = floatArrayOf(1f, 1f, 1f, .92f); z = .005f
        })
        button(p, if (controls.expanded) Glyph.COLLAPSE else Glyph.MORE, WindowControls.TOGGLE_X, gripY, .148f,
            selected = controls.expanded, pill = true, tooltip = if (controls.expanded) "Hide controls" else "Window controls") {
            controls.setExpanded(!controls.expanded, SystemClock.uptimeMillis())
            win.controlsUntil = SystemClock.uptimeMillis() + CONTROLS_EXPANDED_MS
            buildWindow(win)
        }

        win.firstTool = p.elements.size
        val y = -h / 2 - WindowControls.ROW_Y
        if (controls.editingTilt) {
            buildTiltControls(win, y)
        } else {
            buildTools(win, y)
        }
        p.add(Element(win.width / 2 + .026f, -win.height / 2 - .027f, .115f, .115f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.CORNER).id; color = floatArrayOf(1f, 1f, 1f, .88f)
            corner = true; hitPad = .02f; z = .01f; tooltip = "Resize"
        })
        // A rebuild can happen between input events, before the next rendered frame.
        layoutTools(win)
    }

    private fun buildTiltControls(win: Window3D, y: Float) {
        val p = win.panel
        p.add(Element(0f, y, 1.72f, .172f, Shaders.SOLID).apply {
            radius = .086f; color = floatArrayOf(.05f, .06f, .095f, .78f)
        })
        fun stepper(x: Float, name: String, value: Int, apply: (Int) -> Unit) {
            label(p, "$name $value°", x, y, .038f, 600).z = .008f
            for (sign in listOf(-1, 1)) {
                button(p, if (sign < 0) Glyph.MINUS else Glyph.PLUS, x + sign * .182f, y, .128f,
                    tooltip = if (sign < 0) "Decrease $name" else "Increase $name") {
                    apply((value + sign * 2).coerceIn(-45, 45))
                    buildWindow(win)
                }
            }
        }
        stepper(-.565f, "Roll", p.rollTrim) { p.rollTrim = it }
        stepper(-.035f, "Pitch", p.pitchTrim) { p.pitchTrim = it }
        val isDefault = p.pitchTrim == prefs.defaultPitchTrim
        button(p, Glyph.STAR, .31f, y, .132f, selected = isDefault, tooltip = "Save pitch as default") {
            prefs.defaultPitchTrim = p.pitchTrim
            toast("Default tilt set (${p.pitchTrim}°)")
            buildWindow(win)
        }
        button(p, Glyph.RECENTER, .475f, y, .132f, tooltip = "Reset tilt") {
            p.rollTrim = 0; p.pitchTrim = 0; buildWindow(win)
        }
        button(p, Glyph.CHECK, .64f, y, .132f, selected = true, tooltip = "Done") {
            win.controls.editingTilt = false
            buildWindow(win)
        }
    }

    private fun buildTools(win: Window3D, y: Float) {
        val p = win.panel
        val count = when (win) {
            is AppWindow -> 12
            is WebWindow -> 11
            is MovieWindow -> 10
            else -> 9
        }
        val step = .142f
        p.add(Element(0f, y, count * step + .05f, .168f, Shaders.SOLID).apply {
            radius = .084f; color = floatArrayOf(.05f, .06f, .095f, .78f)
        })
        var index = 0
        fun tool(glyph: Glyph, title: String, selected: Boolean = false, action: () -> Unit) {
            val x = (index++ - (count - 1) / 2f) * step
            button(p, glyph, x, y, .134f, selected, tooltip = title, action = action)
        }
        tool(Glyph.APPS, "All apps", action = ::showAllApps)
        when (win) {
            is AppWindow -> tool(Glyph.BACK, "Back") { back(win) }
            is WebWindow -> tool(Glyph.BACK, "Back") { win.goBack() }
            is MovieWindow -> tool(Glyph.PLAY, if (win.playing) "Pause" else "Play", win.playing) { win.togglePlay() }
        }
        tool(Glyph.MINUS, "Smaller") { resize(win, -.12f) }
        tool(Glyph.PLUS, "Larger") { resize(win, .12f) }
        tool(Glyph.NEAR, "Pull closer") { push(win, 1 / 1.4f) }
        tool(Glyph.FAR, "Push further") { push(win, 1.4f) }
        tool(Glyph.TILT, "Adjust tilt") { win.controls.editingTilt = true; buildWindow(win) }
        when (win) {
            is AppWindow -> tool(Glyph.ROTATE, "Rotate") { if (win.flip(true)) buildWindow(win) }
            is PcWindow -> tool(Glyph.ROTATE, "Reconnect") { win.reconnect() }
            is MacWindow -> tool(Glyph.ROTATE, "Reconnect") { win.reconnect() }
            is WebWindow -> tool(Glyph.ROTATE, "Reload") { win.reload() }
            is MovieWindow -> tool(Glyph.ROTATE, "Restart -10s") { win.seekBy(-10_000L) }
        }
        tool(Glyph.CINEMA, "Cinema mode", cinema === win) { toggleCinema(win) }
        if (win is AppWindow || win is WebWindow) {
            tool(Glyph.KEYBOARD, "Keyboard", keyboardVisible && focused === win) { toggleKeyboard(win) }
        }
        if (win is AppWindow) {
            val isFav = win.app.component in prefs.favoriteApps
            tool(Glyph.STAR, if (isFav) "Remove favorite" else "Favorite app", isFav) {
                val next = prefs.favoriteApps.toMutableSet()
                if (!next.remove(win.app.component)) next.add(win.app.component)
                prefs.favoriteApps = next
                buildWindow(win)
                if (homeVisible && tab == Tab.APPS) buildHome()
            }
        }
        tool(Glyph.CLOSE, "Close") { close(win) }
        if (win is MovieWindow) {
            val y2 = y - 0.125f
            val barItems = listOf(
                Triple(-0.48f, "-10s") { win.seekBy(-10_000L) },
                Triple(-0.24f, if (win.playing) "Pause" else "Play") { win.togglePlay() },
                Triple(0.0f, "+10s") { win.seekBy(10_000L) },
                Triple(0.24f, win.speedLabel()) { win.nextSpeed() },
                Triple(0.48f, win.formatLabel()) { win.nextFormat() },
            )
            for ((px, title, act) in barItems) {
                p.add(Element(px, y2, 0.21f, 0.082f, Shaders.SOLID).apply {
                    radius = 0.041f; color = floatArrayOf(0.05f, 0.06f, 0.095f, 0.78f); hitPad = 0.012f
                    onClick = act
                })
                label(p, title, px, y2, 0.032f, 650).z = 0.008f
            }
        }
    }

    private fun updateControls(win: Window3D, now: Long, ease: Float) {
        val panel = win.panel
        if (!panel.visible || homeVisible) {
            win.controlsAlpha += (0f - win.controlsAlpha) * ease
            layoutTools(win)
            return
        }
        val held = isDown && pressed?.panel === panel && pressed?.element?.window == null
        val hoveringWin = hit?.panel === panel ||
            (pointerActive && panel.intersect(eye, ray, tmp) &&
                (overControls(win, tmp[0], tmp[1]) ||
                    (abs(tmp[0]) <= win.width / 2f && abs(tmp[1]) <= win.height / 2f)))
        if (held || hoveringWin) {
            win.controlsUntil = now + if (win.controls.expanded) CONTROLS_EXPANDED_MS else CONTROLS_MS
        }
        val activeNow = win.controls.editingTilt || now < win.controlsUntil
        val target = if (activeNow) 1f else WindowControls.IDLE_ALPHA
        win.controlsAlpha += (target - win.controlsAlpha) * ease
        if (!win.controls.editingTilt && now >= win.controlsUntil && win.controls.expanded) {
            win.controls.setExpanded(false, now)
            buildWindow(win)
        }
        win.controls.update(now)
        layoutTools(win)
    }

    private fun layoutTools(win: Window3D) {
        val elements = win.panel.elements
        val t = win.controls.reveal
        val tc = t.coerceIn(0f, 1f)
        val originX = WindowControls.TOGGLE_X
        val originY = -win.height / 2 - WindowControls.GRIP_Y
        for (i in win.firstControl until elements.size) {
            val e = elements[i]
            e.alpha = win.controlsAlpha
            if (i < win.firstTool) continue
            e.alpha *= tc
            e.disabled = !win.controls.expanded || t < .88f
            if (!e.corner) {
                e.x = originX + (e.restX - originX) * t
                e.y = originY + (e.restY - originY) * t
                e.drawScale = .28f + .72f * t
            }
        }
    }

    private fun overControls(win: Window3D, x: Float, y: Float): Boolean {
        val below = -y - win.height / 2f
        if (abs(x) < .46f && below in -.02f..0.25f) return true
        if (!win.controls.expanded) return false
        return (abs(x) < 1.02f && below in .03f..0.44f) ||
            (win is MovieWindow && abs(x) < .62f && below in .32f..0.52f) ||
            (abs(x - win.width / 2f) < .13f && below in -.075f..0.145f)
    }

    private fun place(win: Window3D, yaw: Float, pitch: Float, distance: Float) {
        val p = win.panel
        val dir = FloatArray(3)
        Panel.direction(yaw, pitch, dir)
        var d = distance.coerceIn(0.6f, Room.MAX_DISTANCE)
        p.targetYaw = yaw; p.targetPitch = pitch
        val wall = if (room.active) room.hit(eye, dir) else null
        if (wall != null && d > wall.distance - 0.35f) {
            d = (wall.distance - 0.05f).coerceAtLeast(0.5f)
            if (wall.vertical) {
                p.targetYaw = deg(atan2(wall.normal[0], wall.normal[2]))
                p.targetPitch = 0f
            }
        }
        for (i in 0..2) p.targetPos[i] = eye[i] + dir[i] * d
        win.distance = d
        p.targetScale = (d / 2f).pow(0.85f)
    }

    private fun pin(win: Window3D) {
        if (win.closed || win === cinema) return
        win.movedByUser = true
        if (room.active) room.commitAnchor(win)
    }

    private fun toggleCinema(win: Window3D) {
        if (cinema === win) { exitCinema(true); buildWindow(win); return }
        exitCinema(true)
        val p = win.panel
        cinemaBack = floatArrayOf(
            p.targetPos[0], p.targetPos[1], p.targetPos[2], p.targetYaw, p.targetPitch, p.targetScale, win.distance,
            if (win.movedByUser) 1f else 0f,
        )
        room.releaseAnchor(win)
        cinema = win; focused = win
        place(win, deg(atan2(headNow[8], headNow[10])), 3f, 4.5f)
        p.targetScale = (1.4f * win.distance / win.width).coerceIn(1f, 9f)
        environment.dim = 1f
        buildWindow(win)
        toast("Cinema mode. Press the screen button to exit")
    }

    private fun exitCinema(restore: Boolean) {
        val win = cinema ?: return
        cinema = null; environment.dim = 0f
        if (!restore || win.closed) return
        val p = win.panel; val s = cinemaBack
        for (i in 0..2) p.targetPos[i] = s[i]
        p.targetYaw = s[3]; p.targetPitch = s[4]; p.targetScale = s[5]
        win.distance = s[6]; win.movedByUser = s[7] > 0f
        pin(win)
        buildWindow(win)
    }

    private fun gather() {
        exitCinema(false)
        if (windows.isEmpty()) return
        val yaw = deg(atan2(headNow[8], headNow[10]))
        home.targetYaw = yaw
        home.targetPitch = deg(asin((-headNow[9]).coerceIn(-1f, 1f)))
        home.settle()
        room.releaseAllAnchors()
        windows.forEach { it.movedByUser = false }
        arrange(); setHome(false)
        toast("Windows gathered in front of you")
    }

    private fun openWrist() {
        var x = 0f; var top = -9f
        for (i in 0 until 10 step 2) { x += tipTarget[i] / 5; top = maxOf(top, tipTarget[i + 1]) }
        val dir = FloatArray(3)
        toWorld(x, top + 0.12f, dir)
        wrist.yaw = deg(atan2(-dir[0], -dir[2])); wrist.targetYaw = wrist.yaw
        wrist.pitch = deg(asin(dir[1].coerceIn(-1f, 1f))).coerceIn(-50f, 50f); wrist.targetPitch = wrist.pitch
        wrist.alpha = 0f; wrist.visible = true
        wristUntil = SystemClock.uptimeMillis() + 6500
        buildWrist()
    }

    private fun buildWrist(): Unit = wrist.rebuild {
        data class WristItem(val glyph: Glyph, val tip: String, val selected: Boolean = false, val action: () -> Unit)
        val real = prefs.environment == Environment.CAMERA
        val items = buildList {
            add(WristItem(Glyph.APPS, "All apps", action = ::showAllApps))
            add(WristItem(Glyph.ARRANGE, "Gather windows") {
                wrist.visible = false
                gather()
            })
            add(WristItem(Glyph.RECENTER, "Recenter view") {
                wrist.visible = false
                host.recenter()
            })
            add(WristItem(Glyph.PLAY, "Open YouTube") {
                wrist.visible = false
                openYouTube()
            })
            if (real) add(WristItem(Glyph.IMMERSE, "Immersion $immersion%") {
                setImmersion(if (immersion >= 100) 0 else if (immersion >= 50) 100 else 50)
                toast(if (immersion == 0) "Real world" else "Immersion $immersion%")
                if (tab == Tab.ENVIRONMENTS) buildHome()
                wristUntil = SystemClock.uptimeMillis() + 6500
                buildWrist()
            })
            if (!real || immersion > 0) add(
                WristItem(
                    if (prefs.worldMuted) Glyph.MUTE else Glyph.VOLUME,
                    if (prefs.worldMuted) "Unmute world sound" else "Mute world sound",
                    !prefs.worldMuted,
                ) { toggleWorldMute() }
            )
            add(WristItem(Glyph.PLUS, "Open another app", action = ::showAllApps))
        }
        val step = 0.16f
        val barW = items.size * step + 0.05f
        val barH = 0.17f
        val barY = 0f
        wrist.add(Element(0f, barY, barW, barH, Shaders.GLASS).apply {
            radius = barH / 2f; color = floatArrayOf(0f, 0f, 0f, 0.18f)
        })
        for ((i, item) in items.withIndex()) {
            val x = (i - (items.size - 1) / 2f) * step
            button(wrist, item.glyph, x, barY, 0.125f, selected = item.selected, glass = !item.selected, tooltip = item.tip) {
                item.action()
            }
        }
    }

    private fun showAllApps() {
        wrist.visible = false
        palmSince = 0L
        appQuery = ""
        onlyFavorites = false
        page = 0
        pageAnim = 0f
        val alreadyApps = tab == Tab.APPS
        setHome(true)
        if (alreadyApps) buildHome()
    }

    private fun push(win: Window3D, factor: Float) {
        val p = win.panel
        val to = FloatArray(3) { p.targetPos[it] - eye[it] }
        val d = hypot(hypot(to[0], to[1]), to[2]).coerceAtLeast(0.1f)
        win.movedByUser = true
        place(win, deg(atan2(-to[0], -to[2])), deg(asin(to[1] / d)), d * factor)
        pin(win)
        showDistance(win)
    }

    private fun showDistance(win: Window3D) {
        val text = String.format(Locale.getDefault(), "%.1f m", win.distance)
        if (text != toastText || !toast.visible) toast(text)
        toastUntil = SystemClock.uptimeMillis() + 1200
    }

    // ---------------------------------------------------------------- Room scanning

    fun selectEnvironment() {
        if (!scanning && !locating && !tutorial.active) environment.select(prefs.environment)
    }

    fun startScan() {
        scanning = true; locating = false
        room.beginScan(); scanShown = -1
        environment.select(Environment.CAMERA)
        scan.yaw = rayYaw(); scan.targetYaw = scan.yaw
    }

    fun startLocate() {
        if (!room.hasSavedMap) { startScan(); return }
        scanning = false; locating = true
        room.beginLocate(); scanShown = -1
        environment.select(Environment.CAMERA)
        scan.yaw = rayYaw(); scan.targetYaw = scan.yaw
        scan.rebuild {
            scan.add(Element(0f, 0f, 1.06f, 0.40f, Shaders.GLASS).apply { radius = 0.08f; color = floatArrayOf(0f, 0f, 0f, 0.15f) })
            label(scan, "Finding your saved room", 0f, 0.13f, 0.056f, 700).z = 0.005f
            label(scan, "Slowly look around at the walls and the floor", 0f, 0.06f, 0.036f, 500).z = 0.005f
            scan.add(Element(0f, 0f, 0.8f, 0.022f, Shaders.SOLID).apply { radius = 0.011f; color = floatArrayOf(1f, 1f, 1f, 0.2f); z = 0.004f })
            scan.add(Element(-0.2f, 0f, 0.4f, 0.022f, Shaders.SOLID).apply { radius = 0.011f; color = floatArrayOf(1f, 1f, 1f, 0.75f); z = 0.006f })
        }
    }

    private fun stopLocate(message: String) {
        locating = false; room.stopLocate(); room.findPlanes(false)
        environment.select(prefs.environment); recentered(); toast(message)
    }

    fun cancelScan(message: String) {
        when {
            scanning -> finishScan(message)
            locating -> stopLocate(message)
            else -> toast(message)
        }
    }

    private fun finishScan(message: String) {
        scanning = false; locating = false; room.findPlanes(false)
        val text = room.saveMap(); if (text != null) host.saveRoom(text)
        environment.select(prefs.environment); recentered(); toast(message)
    }

    private fun updateLocate() {
        val headYaw = deg(atan2(headNow[8], headNow[10]))
        if (abs(angle(headYaw - scan.targetYaw)) > 22f) scan.targetYaw = headYaw
        if (room.mapLocked) {
            locating = false; environment.select(prefs.environment); recentered()
            toast("Saved room ready")
        } else if (room.locateExpired) {
            locating = false; startScan()
        }
    }

    private fun updateScan() {
        val headYaw = deg(atan2(headNow[8], headNow[10]))
        if (abs(angle(headYaw - scan.targetYaw)) > 22f) scan.targetYaw = headYaw
        val value = (room.progress * 100).toInt()
        val shown = if (room.tracked) value else -2
        if (shown != scanShown) {
            scanShown = shown
            scan.rebuild {
                scan.add(Element(0f, 0f, 1.06f, 0.40f, Shaders.GLASS).apply { radius = 0.08f; color = floatArrayOf(0f, 0f, 0f, 0.15f) })
                label(scan, "Scan your room", 0f, 0.13f, 0.056f, 700).z = 0.005f
                label(scan, if (room.tracked) "Slowly look around at walls and floor" else "Move slightly side to side", 0f, 0.06f, 0.036f, 500).z = 0.005f
                scan.add(Element(0f, 0f, 0.8f, 0.022f, Shaders.SOLID).apply { radius = 0.011f; color = floatArrayOf(1f, 1f, 1f, 0.2f); z = 0.004f })
                val w = 0.8f * (value / 100f).coerceAtLeast(0.03f)
                scan.add(Element(-0.4f + w / 2, 0f, w, 0.022f, Shaders.SOLID).apply { radius = 0.011f; z = 0.006f })
                scan.add(Element(0f, -0.11f, 0.34f, 0.095f, Shaders.SOLID).apply {
                    radius = 0.0475f; color = floatArrayOf(1f, 1f, 1f, 0.22f)
                    onClick = { finishScan(if (room.walls.isEmpty()) "No surfaces found. You can rescan in Settings" else "Room saved") }
                })
                label(scan, if (value >= 35) "Enough" else "Skip", 0f, -0.11f, 0.042f, 600).z = 0.008f
            }
        }
        if (value >= 100) finishScan("Room saved")
    }

    private fun resize(win: Window3D, delta: Float) {
        win.size = (win.size + delta).coerceIn(0.5f, 2.5f)
        buildWindow(win)
    }

    fun close(win: Window3D) {
        if (pressed?.panel === win.panel) cancelInput()
        if (!windows.remove(win)) return
        room.releaseAnchor(win)
        if (cinema === win) exitCinema(false)
        if (pressed?.element?.window === win) pressed = null
        hit = null; win.closed = true
        if (win is AppWindow) {
            waiting.remove(win)
            host.closeWindow(win)
        }
        win.releaseTexture()
        if (win is PcWindow) pcWindow = null
        if (win is MacWindow) macWindow = null
        if (win is WebWindow) webWindow = null
        if (win is MovieWindow) movieWindow = null
        if (focused === win || windows.isEmpty()) hideKeyboard()
        arrange()
        if (windows.isEmpty()) setHome(true)
        else if (homeVisible && tab == Tab.PC) buildHome()
    }

    fun closeAll() = windows.toList().forEach(::close)
    fun openWindows(): List<AppWindow> = windows.filterIsInstance<AppWindow>()

    fun onDisplayRotated(displayId: Int) {
        val win = windows.filterIsInstance<AppWindow>().firstOrNull { it.displayId == displayId } ?: return
        if (win.flip(false)) buildWindow(win)
    }

    private fun back(win: AppWindow) {
        for (action in intArrayOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP))
            shell.call { it.key(win.displayId, action, KeyEvent.KEYCODE_BACK, 0) }
    }

    private fun setHome(visible: Boolean) {
        homeVisible = visible || windows.isEmpty()
        if (homeVisible) {
            hideKeyboard()
            exitCinema(true)
            windows.forEach { win ->
                if (win.controls.expanded) {
                    win.controls.setExpanded(false, SystemClock.uptimeMillis())
                    buildWindow(win)
                }
            }
            centerLauncher()
            if (tab != Tab.APPS) show(Tab.APPS)
        }
    }

    fun onBack() {
        if (tutorial.active) { exitTutorial(false); return }
        if (scanning) { finishScan("Scan skipped"); return }
        if (locating) { stopLocate("Saved room search stopped"); return }
        if (keyboardVisible) { hideKeyboard(); return }
        val web = focused as? WebWindow
        if (!homeVisible && web != null) { if (!web.goBack()) setHome(true); return }
        val win = focused as? AppWindow
        if (!homeVisible && win != null) back(win) else host.exit()
    }

    fun onHome() {
        if (tutorial.active || scanning) return
        if (windows.isNotEmpty()) setHome(!homeVisible)
    }

    fun onKey(action: Int, code: Int, meta: Int): Boolean {
        val win = focused as? AppWindow ?: return false
        if (homeVisible || tutorial.active) return false
        shell.call { it.key(win.displayId, action, code, meta) }
        return true
    }

    fun onScroll(h: Float, v: Float) {
        val target = hit ?: return
        val win = target.element?.window
        if (win != null) win.scroll(target.x / win.width + 0.5f, 0.5f - target.y / win.height, h, v)
        else if (homeVisible && tab == Tab.APPS && v != 0f) goTo(page + if (v < 0) 1 else -1)
    }

    fun centerLauncher() { centerPending = true }

    fun recentered() {
        centerLauncher()
        tutorialPanel.targetYaw = deg(atan2(headNow[8], headNow[10]))
        tutorialPanel.settle()
        arrange()
    }

    // ---------------------------------------------------------------- Pointer

    private fun rayYaw() = deg(atan2(-ray[0], -ray[2]))
    private fun rayPitch() = deg(asin(ray[1].coerceIn(-1f, 1f)))

    fun setRay(x: Float, y: Float, z: Float, active: Boolean) {
        pointerActive = active
        ray[0] = x; ray[1] = y; ray[2] = z
    }

    /** Fit the launcher and tutorial to the real lens crop without rescaling pinned windows. */
    fun fitControls(g: FrameGeometry, lens: LensGeometry?, sensorReady: Boolean, roomPose: Boolean) {
        if (roomPose != usingRoomPose) centerLauncher()
        usingRoomPose = roomPose
        poseReady = sensorReady || roomPose
        val x = if (lens == null) minOf(-g.left, g.right) else minOf(lens.outer, lens.inner) - .025f
        val y = lens?.vertical ?: minOf(-g.bottom, g.top)
        val scale = launcherScale(x, y)
        val helpScale = minOf(1f, x / .36f, y / .25f).coerceAtLeast(.1f)
        val nextBase = (scale * 1.05f).coerceIn(0.45f, 1.08f)
        val kbFactor = if (keyboardPreviewScale > 0f) keyboardPreviewScale else prefs.keyboardScalePct / 100f
        val kbTarget = nextBase * kbFactor
        if (home.targetScale == scale && tutorialPanel.targetScale == helpScale && abs(keyboard.targetScale - kbTarget) < 0.001f) return
        for (p in listOf(home, tabs, status, toast, darkPrompt, scan, wrist)) p.targetScale = scale
        keyboardBaseScale = nextBase
        keyboard.targetScale = kbTarget
        tutorialPanel.targetScale = helpScale
        toast.targetPitch = -23f * scale
        darkPrompt.targetPitch = -9f * scale
        scan.targetPitch = -11f * scale
    }

    fun setHead(position: FloatArray) = position.copyInto(eye)

    fun pointWithHand(head: FloatArray, dt: Float, stereo: Boolean, touching: Boolean) {
        head.copyInto(headNow)
        headGaze = stereo && !prefs.handPointer
        if (!handSeen || touching) return
        pointerActive = true
        if (handFresh) { tipTarget.copyInto(tips); handFresh = false }
        // Damp fingertip velocity strongly during the closing / pre-hold window so pinch flex doesn't pull the aim off target.
        val speedScale = when {
            closingDamp && !handPressed -> 0.14f
            handPressed && !holdEngaged -> 0.18f
            else -> 1f
        }
        for (i in 0 until 10 step 2) {
            val dx = tipTarget[i] - tips[i]
            val dy = tipTarget[i + 1] - tips[i + 1]
            val d = hypot(dx, dy)
            val k = 1f - exp(-dt * (6.5f + 95f * d) * speedScale)
            tips[i] += dx * k; tips[i + 1] += dy * k
        }
        if (jointsReady) {
            if (jointsFresh) { jointTarget.copyInto(joints); jointsFresh = false }
            for (i in 0 until 42 step 2) {
                val dx = jointTarget[i] - joints[i]
                val dy = jointTarget[i + 1] - joints[i + 1]
                val k = 1f - exp(-dt * (10f + 130f * hypot(dx, dy)))
                joints[i] += dx * k; joints[i + 1] += dy * k
            }
        }
        handNow[0] = (tips[0] + tips[2]) / 2
        handNow[1] = (tips[1] + tips[3]) / 2
        if (!handPressed) {
            val fade = exp(-dt * 8f)
            handShift[0] *= fade; handShift[1] *= fade
        }
        aimHand()
    }

    private fun aimHand() {
        if (headGaze) {
            val start = gazeStart ?: return
            // Keep gaze available for large moves and use hand displacement for small adjustments.
            val grab = pressed?.element?.grab == true
            val baseYaw = if (grab) deg(atan2(headNow[8], headNow[10])) else start[0]
            val basePitch = if (grab) deg(asin((-headNow[9]).coerceIn(-1f, 1f))) else start[1]
            val yaw = rad(baseYaw - (handNow[0] - handPressAt[0]) * 65f)
            val pitch = rad((basePitch + (handNow[1] - handPressAt[1]) * 65f).coerceIn(-85f, 85f))
            ray[0] = -sin(yaw) * cos(pitch); ray[1] = sin(pitch); ray[2] = -cos(yaw) * cos(pitch)
        } else toWorld(handNow[0] + handShift[0], handNow[1] + handShift[1], ray)
    }

    private fun toWorld(x: Float, y: Float, out: FloatArray) {
        val n = hypot(hypot(x, y), 1f)
        for (i in 0..2) out[i] = (headNow[i] * x + headNow[4 + i] * y - headNow[8 + i]) / n
    }

    private fun recordAimSample(x: Float, y: Float, now: Long) {
        val idx = aimCount % aimXs.size
        aimXs[idx] = x
        aimYs[idx] = y
        aimTimes[idx] = now
        aimCount++
    }

    private fun aimSampleBefore(now: Long, minAgoMs: Long = 85L, maxAgoMs: Long = 320L): Pair<Float, Float>? {
        val start = (aimCount - aimXs.size).coerceAtLeast(0)
        var fallback: Pair<Float, Float>? = null
        for (i in aimCount - 1 downTo start) {
            val idx = i % aimXs.size
            val age = now - aimTimes[idx]
            if (age > maxAgoMs) break
            val p = aimXs[idx] to aimYs[idx]
            if (age >= minAgoMs) return p
            fallback = p
        }
        return fallback
    }

    fun handAt(points: FloatArray, close: Float, depth: Float, palm: Float = 0f, closing: Boolean = false) {
        points.copyInto(tipTarget)
        closeness = close
        val now = SystemClock.uptimeMillis()
        if (!handSeen) {
            handSeen = true; handFresh = true; handDepth = depth; smoothHandDepth = depth; handShift.fill(0f)
            closingDamp = false; closingAt = 0L; aimCount = 0
        }
        handDepth += (depth - handDepth) * 0.25f
        smoothHandDepth += (depth - smoothHandDepth) * 0.14f

        // Smooth hysteresis on closing state so 1-frame flickers never overwrite the locked pre-pinch aim.
        if (closing && !closingDamp) {
            closingAt = now
            val stableAim = aimSampleBefore(now, minAgoMs = 75L, maxAgoMs = 320L)
            if (stableAim != null) {
                aimAt[0] = stableAim.first
                aimAt[1] = stableAim.second
            } else {
                aimAt[0] = handNow[0] + handShift[0]
                aimAt[1] = handNow[1] + handShift[1]
            }
            aimTime = now
        } else if (!closing && closingDamp && now - closingAt > 110L) {
            closingAt = 0L
        }
        closingDamp = closing || (closingAt > 0L && now - closingAt <= 110L)

        if (!handPressed && !closingDamp && !handFresh) {
            val ax = handNow[0] + handShift[0]
            val ay = handNow[1] + handShift[1]
            recordAimSample(ax, ay, now)
            aimAt[0] = ax
            aimAt[1] = ay
            aimTime = now
        }

        val showPalmAction = prefs.wristMenu && !tutorial.active && !scanning && !isDown && palm > 0.5f && close < 0.35f
        if (showPalmAction) {
            if (palmSince == 0L) palmSince = now
            else if (now - palmSince > 450) {
                if (prefs.compactPalmBar) {
                    if (!wrist.visible) openWrist()
                } else if (!homeVisible) {
                    host.playClick()
                    showAllApps()
                    return
                }
            }
            if (prefs.compactPalmBar && wrist.visible) wristUntil = maxOf(wristUntil, now + 2500)
        } else palmSince = 0L
    }

    fun handJoints(points: FloatArray) {
        if (points.size < 42) return
        points.copyInto(jointTarget, 0, 0, 42)
        if (!jointsReady) {
            jointsReady = true
            jointsFresh = true
        }
    }

    fun handBox(tx: Float, ty: Float): FloatArray? {
        if (!jointsReady || !handSeen) return null
        var l = 1f; var t = 1f; var r = 0f; var b = 0f
        for (i in jointTarget.indices step 2) {
            var x = .5f + jointTarget[i] / (2f * tx)
            var y = .5f - jointTarget[i + 1] / (2f * ty)
            if (environment.camMirror) x = 1f - x
            if (environment.camFlip) { x = 1f - x; y = 1f - y }
            l = minOf(l, x); r = maxOf(r, x); t = minOf(t, y); b = maxOf(b, y)
        }
        return floatArrayOf(l,t,r,b)
    }

    fun handGone() {
        if (handPressed) cancelInput()
        palmSince = 0L; aimTime = 0L; closingAt = 0L; aimCount = 0
        closingDamp = false; holdEngaged = false; grabSmoothInit = false
        host.setHolding(false)
        handSeen = false; closeness = 0f; jointsReady = false
    }

    fun handPress() {
        if (isDown || !handSeen) return
        // Snap to the steady pre-pinch AimTrail sample (up to 360 ms window) so closing twitch never shifts clicks.
        tipTarget.copyInto(tips)
        handNow[0] = (tips[0] + tips[2]) / 2f
        handNow[1] = (tips[1] + tips[3]) / 2f
        pointerActive = true
        handShift.fill(0f)
        handPressed = true
        handNow.copyInto(handPressAt)
        gazeStart = floatArrayOf(rayYaw(), rayPitch())
        val now = SystemClock.uptimeMillis()
        val locked = aimSampleBefore(now, minAgoMs = 65L, maxAgoMs = 360L)
        val refX = locked?.first ?: aimAt[0]
        val refY = locked?.second ?: aimAt[1]
        val refValid = locked != null || (aimTime > 0 && now - aimTime <= 360L)
        val sx = refX - handNow[0]; val sy = refY - handNow[1]
        if (!headGaze && refValid && hypot(sx, sy) < .125f) {
            handShift[0] = sx; handShift[1] = sy
        }
        aimHand()
        depthAtPress = if (smoothHandDepth > 0.05f) smoothHandDepth else handDepth
        grabSmoothInit = false
        val hitAny = press()
        Log.i("VYRA", "handPress: hit=$hitAny hasEl=${pressed?.element != null} yaw=${"%.1f".format(rayYaw())} pitch=${"%.1f".format(rayPitch())}")
    }

    fun cancelInput(handOnly: Boolean = false) {
        if (handOnly && !handPressed) return
        val p = pressed
        isDown = false; handPressed = false; holdEngaged = false; closingDamp = false
        pressed = null; gazeStart = null
        clickFiredOnDown = false; dwell = 0f
        host.setHolding(false)
        p?.element?.window?.touchCancel()
        if (p?.panel === keyboard && p.element?.corner == true) {
            keyboardPreviewScale = -1f
        }
        if (p != null) windows.firstOrNull { it.panel === p.panel }?.let { w ->
            if (p.element?.corner == true) { w.preview = null; buildWindow(w) }
            if (p.element?.grab == true) pin(w)
        }
    }

    fun handRelease() {
        if (!handPressed) return
        release(); handPressed = false; gazeStart = null; aimTime = 0L
    }

    fun press(): Boolean {
        if (isDown) return true
        // Ensure tapping the always-visible bottom dock or move handle responds on the very first pinch.
        if (pointerActive && !homeVisible) {
            for (w in windows.asReversed()) {
                if (!w.panel.visible || !w.panel.intersect(eye, ray, tmp)) continue
                if (overControls(w, tmp[0], tmp[1])) {
                    w.controlsUntil = SystemClock.uptimeMillis() + if (w.controls.expanded) CONTROLS_EXPANDED_MS else CONTROLS_MS
                    w.controlsAlpha = 1f
                    layoutTools(w)
                    break
                }
                if (abs(tmp[0]) <= w.width / 2 && abs(tmp[1]) <= w.height / 2) break
            }
        }
        val h = pick()
        if (h == null && homeVisible && windows.isNotEmpty() && !tutorial.active && !scanning && !keyboardVisible) {
            setHome(false)
            return false
        }
        hit = h; pressed = h; isDown = true; clickFiredOnDown = false
        holdEngaged = false; host.setHolding(false)
        downAt = SystemClock.uptimeMillis(); longFired = false; swiped = false
        if (wrist.visible && h?.panel !== wrist) wrist.visible = false
        val e = h?.element
        if (e?.window != null) {
            focus(e.window!!)
            e.window!!.touchDown(h.x / e.w + 0.5f, 0.5f - h.y / e.h, handPressed)
        }
        pressYaw = rayYaw(); pressPitch = rayPitch()
        grabYaw = rayYaw(); grabPitch = rayPitch()
        if (e?.grab == true) {
            windows.firstOrNull { it.panel === h.panel }?.let {
                room.releaseAnchor(it)
                focus(it)
                engageHold()
            }
            val to = FloatArray(3) { h.panel.pos[it] - eye[it] }
            grabDistance = hypot(hypot(to[0], to[1]), to[2]).coerceAtLeast(0.3f)
            grabYaw = angle(deg(atan2(-to[0], -to[2])) - grabYaw)
            grabPitch = deg(asin((to[1] / grabDistance).coerceIn(-1f, 1f))) - grabPitch
        }
        // Fast one-shot pinch-click on simple controls; calibration/windows/drag/swipe wait for hold or release.
        val isSwipeableAppGrid = h?.panel === home && tab == Tab.APPS
        if (!tutorial.active && handPressed && e != null && e.onClick != null && e.onLong == null && !e.grab && !e.corner && !e.slider && e.window == null && !isSwipeableAppGrid) {
            clickFiredOnDown = true
            host.playClick()
            Log.i("VYRA", "handPress: instantClick=true")
            e.onClick?.invoke()
        } else if (e != null && (e.window != null || e.grab || e.corner || e.slider || tutorial.active)) {
            host.playClick()
        }
        return e != null
    }

    private fun focus(win: Window3D) { focused = win }

    private fun engageHold() {
        if (holdEngaged) return
        holdEngaged = true
        if (handPressed) host.setHolding(true)
    }

    private fun drag() {
        val p = pressed ?: return
        val e = p.element
        val win = e?.window
        val elapsed = SystemClock.uptimeMillis() - downAt
        val dispDeg = hypot(angle(rayYaw() - pressYaw), rayPitch() - pressPitch)
        when {
            e?.slider == true && tutorial.active -> {
                if (!handPressed || holdEngaged || elapsed >= minOf(prefs.holdMs, 140) || dispDeg >= 1.4f) {
                    engageHold()
                    if (tutorialPanel.intersect(eye, ray, tmp)) {
                        val trackW = tutorialSliderTrack?.w ?: 0.82f
                        val norm = ((tmp[0] + trackW / 2f) / trackW).coerceIn(0f, 1f)
                        tutorial.onSlide(norm)
                        buildTutorial()
                    }
                }
            }
            win != null -> {
                // Keep quick taps inside windows immune to small pinch twitches before holdMs.
                if (!handPressed || holdEngaged || dispDeg >= 3.8f || (elapsed >= prefs.holdMs && dispDeg >= 1.2f)) {
                    engageHold()
                    if (p.panel.intersect(eye, ray, tmp)) win.touchMove(tmp[0] / e.w + 0.5f, 0.5f - tmp[1] / e.h)
                }
            }
            e?.corner == true -> {
                if (!handPressed || holdEngaged || elapsed >= minOf(prefs.holdMs, 180) || dispDeg >= 2.6f) {
                    engageHold()
                    if (p.panel === keyboard) {
                        if (!keyboard.intersect(eye, ray, tmp)) return
                        val worldR = hypot(tmp[0], tmp[1]) * keyboard.scale
                        val baseCornerR = hypot(0.595f, -0.322f)
                        if (keyboardBaseScale > 0.01f) {
                            val newFactor = (worldR / (keyboardBaseScale * baseCornerR)).coerceIn(0.65f, 1.55f)
                            keyboardPreviewScale = newFactor
                            keyboard.targetScale = keyboardBaseScale * newFactor
                        }
                        return
                    }
                    val w = windows.firstOrNull { it.panel === p.panel } ?: return
                    if (!p.panel.intersect(eye, ray, tmp)) return
                    val baseW = (w.pixelW * Window3D.METERS_PER_PX).coerceAtLeast(0.05f)
                    val baseH = (w.pixelH * Window3D.METERS_PER_PX).coerceAtLeast(0.05f)
                    val nextScale = WindowControls.scaledSizeForDrag(
                        baseW = baseW,
                        baseH = baseH,
                        dragW = (tmp[0] - 0.026f) * 2f,
                        dragH = (-tmp[1] - 0.027f) * 2f,
                    )
                    val nw = baseW * nextScale
                    val nh = baseH * nextScale
                    val old = w.preview
                    if (old == null || abs(old[0] - nw) > 0.004f || abs(old[1] - nh) > 0.004f) {
                        w.preview = floatArrayOf(nw, nh); buildWindow(w)
                    }
                }
            }
            e?.grab == true -> {
                if (!handPressed || holdEngaged || elapsed >= minOf(prefs.holdMs, 150) || dispDeg >= 1.9f) {
                    engageHold()
                    val targetRawYaw = rayYaw() + grabYaw
                    val targetRawPitch = (rayPitch() + grabPitch)
                    val dt = lastFrameDt.coerceIn(0.004f, 0.05f)
                    if (!grabSmoothInit) {
                        grabSmoothYaw = targetRawYaw
                        grabSmoothPitch = targetRawPitch
                        grabVelYaw = 0f
                        grabVelPitch = 0f
                        grabSmoothInit = true
                    } else {
                        val dy = angle(targetRawYaw - grabSmoothYaw)
                        val dp = targetRawPitch - grabSmoothPitch
                        val alphaV = HeadTracker.oneEuroAlpha(5.0f, dt)
                        grabVelYaw += (dy / dt - grabVelYaw) * alphaV
                        grabVelPitch += (dp / dt - grabVelPitch) * alphaV
                        val ay = HeadTracker.oneEuroAlpha(1.6f + 0.045f * abs(grabVelYaw), dt)
                        val ap = HeadTracker.oneEuroAlpha(1.6f + 0.045f * abs(grabVelPitch), dt)
                        grabSmoothYaw = angle(grabSmoothYaw + dy * ay)
                        grabSmoothPitch += dp * ap
                    }
                    if (p.panel === keyboard) {
                        val yaw = grabSmoothYaw
                        val pitch = grabSmoothPitch.coerceIn(-65f, 35f)
                        val dir = FloatArray(3)
                        Panel.direction(yaw, pitch, dir)
                        val d = grabDistance.coerceIn(0.6f, 3.2f)
                        for (i in 0..2) keyboard.targetPos[i] = eye[i] + dir[i] * d
                        keyboard.targetYaw = yaw
                        keyboard.targetPitch = (pitch - 14f).coerceIn(-35f, 10f)
                        return
                    }
                    val w = windows.firstOrNull { it.panel === p.panel } ?: return
                    w.movedByUser = true
                    val curDepth = if (smoothHandDepth > 0.05f) smoothHandDepth else handDepth
                    val reach = if (handPressed && depthAtPress > 0.05f) curDepth / depthAtPress else 1f
                    val factor = WindowControls.depthFactor(reach)
                    place(w, grabSmoothYaw, grabSmoothPitch.coerceIn(-60f, 60f), grabDistance * factor)
                    if (room.active || factor != 1f) showDistance(w)
                }
            }
            !tutorial.active && p.panel === home && tab == Tab.APPS -> {
                val moved = angle(rayYaw() - grabYaw)
                if (!swiped && !longFired && (elapsed >= 60 || abs(moved) > 3f) && abs(moved) > if (handPressed) 10f else 6f) {
                    engageHold(); swiped = true; goTo(page + if (moved > 0) 1 else -1)
                }
            }
        }
        if (e?.onLong != null && !longFired && !swiped && elapsed > 800 && dispDeg < 3.5f && (!handPressed || holdEngaged)) {
            longFired = true; e.onLong?.invoke()
        }
    }

    fun release() {
        if (!isDown) return
        isDown = false
        val wasHolding = holdEngaged
        holdEngaged = false
        closingDamp = false
        host.setHolding(false)
        val alreadyClicked = clickFiredOnDown
        clickFiredOnDown = false
        val p = pressed; pressed = null
        val e = p?.element ?: return
        if (e.grab) {
            if (wasHolding) windows.firstOrNull { it.panel === p.panel }?.let(::pin)
        }
        else if (e.window != null) e.window!!.touchUp()
        else if (e.corner) {
            if (p.panel === keyboard) {
                if (keyboardPreviewScale > 0f) {
                    prefs.keyboardScalePct = (keyboardPreviewScale * 100f).toInt().coerceIn(65, 155)
                }
                keyboardPreviewScale = -1f
                buildKeyboard()
            } else windows.firstOrNull { it.panel === p.panel }?.let { w ->
                w.preview?.let { (pw, _) ->
                    w.preview = null
                    val baseW = (w.pixelW * Window3D.METERS_PER_PX).coerceAtLeast(0.05f)
                    w.size = (pw / baseW).coerceIn(0.42f, 2.5f)
                }
                buildWindow(w)
            }
        }
        else if (!alreadyClicked && !longFired && !swiped && !e.slider) {
            val steady = handPressed && hypot(angle(rayYaw() - pressYaw), rayPitch() - pressPitch) < 4.5f
            val willClick = steady || hit?.element === e
            if (handPressed) Log.i("VYRA", "handRelease: click=$willClick steady=$steady sameEl=${hit?.element === e}")
            if (willClick) {
                host.playClick()
                e.onClick?.invoke()
            }
        }
    }

    private fun panels(): List<Panel> = buildList {
        if (toast.alpha > 0.01f) add(toast)
        if (tutorialPanel.alpha > 0.01f) add(tutorialPanel)
        if (darkPrompt.alpha > 0.01f) add(darkPrompt)
        if (wrist.alpha > 0.01f) add(wrist)
        if (keyboard.alpha > 0.01f) add(keyboard)
        if (status.alpha > 0.01f) add(status)
        if (tabs.alpha > 0.01f) add(tabs)
        if (home.alpha > 0.01f) add(home)
        if (scan.alpha > 0.01f) add(scan)
        windows.sortedBy { w -> hypot(hypot(w.panel.pos[0] - eye[0], w.panel.pos[1] - eye[1]), w.panel.pos[2] - eye[2]) - if (w === focused) 0.3f else 0f }
            .forEach { add(it.panel) }
    }

    private fun pick(): Hit? {
        if (!pointerActive) return null
        for (panel in panels()) {
            if (homeVisible && !tutorial.active && !scanning && panel.free && panel !== keyboard) continue
            if (!panel.visible || panel.alpha < 0.4f || !panel.intersect(eye, ray, tmp)) continue
            val (x, y, t) = tmp
            var blocked = false
            for (i in panel.elements.indices.reversed()) {
                val e = panel.elements[i]
                if (e.disabled || e.alpha < 0.4f || !(e.interactive || e.blocks)) continue
                if (abs(x - e.x) <= e.w / 2 + e.hitPad && abs(y - e.y) <= e.h / 2 + e.hitPad) {
                    if (e.interactive) return Hit(panel, e, x - e.x, y - e.y, t)
                    blocked = true
                }
            }
            if (blocked) return Hit(panel, null, x, y, t)
        }
        if (homeVisible && !tutorial.active && !scanning && home.intersect(eye, ray, tmp) && abs(tmp[0]) < 0.95f && abs(tmp[1]) < 0.75f)
            return Hit(home, null, tmp[0], tmp[1], tmp[2])
        return null
    }

    private fun updateDwell(dt: Float) {
        val e = hit?.element
        if (!prefs.dwell || tutorial.active || handSeen || isDown || e == null || e.grab || e.slider) {
            dwell = 0f; dwellElement = e; return
        }
        val still = ray[0] * dwellRay[0] + ray[1] * dwellRay[1] + ray[2] * dwellRay[2] > DWELL_COS
        if (e !== dwellElement || (e.window != null && !still)) {
            dwellElement = e; ray.copyInto(dwellRay); dwell = 0f; dwellSpent = false
        }
        if (dwellSpent) return
        dwell += dt / if (e.window != null) 1.5f else 1.1f
        if (dwell >= 1f) {
            dwell = 0f; dwellSpent = true
            press(); release()
            hit = pick(); dwellElement = hit?.element
        }
    }

    // ---------------------------------------------------------------- Frame

    fun updateLightState(luma: Float, hasCamera: Boolean, flashlightOn: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (!hasCamera || flashlightOn || tutorial.active || scanning || locating) {
            darkSinceMs = 0L
            brightSinceMs = 0L
            if (flashlightOn || !hasCamera) darkPromptVisible = false
            return
        }
        if (now < darkPromptDismissedUntil) {
            darkSinceMs = 0L
            brightSinceMs = 0L
            return
        }
        if (luma <= 0.11f) {
            brightSinceMs = 0L
            if (darkSinceMs == 0L) darkSinceMs = now
            else if (now - darkSinceMs >= 2500L && !darkPromptVisible) {
                buildDarkPrompt()
                darkPrompt.targetYaw = deg(atan2(headNow[8], headNow[10]))
                darkPrompt.yaw = darkPrompt.targetYaw
                darkPrompt.alpha = 0f
                darkPromptVisible = true
            }
        } else if (luma >= 0.24f) {
            darkSinceMs = 0L
            if (darkPromptVisible) {
                if (brightSinceMs == 0L) brightSinceMs = now
                else if (now - brightSinceMs >= 1400L) darkPromptVisible = false
            }
        } else {
            darkSinceMs = 0L
            brightSinceMs = 0L
        }
    }

    private fun buildDarkPrompt(): Unit = darkPrompt.rebuild {
        val w = 0.94f
        val h = 0.33f
        darkPrompt.add(Element(0f, 0f, w, h, Shaders.SOLID).apply {
            radius = 0.065f; color = floatArrayOf(0.05f, 0.06f, 0.10f, 0.88f)
        })
        label(darkPrompt, "Too dark here", 0f, 0.095f, 0.048f, 700, 24f).z = 0.008f
        label(darkPrompt, "Turn on flashlight for better hand tracking?", 0f, 0.025f, 0.030f, 450, 38f, alpha = 0.82f).z = 0.008f
        darkPrompt.add(Element(-0.17f, -0.085f, 0.44f, 0.092f, Shaders.SOLID).apply {
            radius = 0.046f; color = floatArrayOf(1f, 0.82f, 0.28f, 0.95f); hitPad = 0.015f; z = 0.008f
            onClick = {
                host.setFlashlight(true)
                darkPromptVisible = false
                darkPromptDismissedUntil = SystemClock.uptimeMillis() + 120_000L
            }
        })
        label(darkPrompt, "Turn on Flashlight", -0.17f, -0.085f, 0.033f, 700, 20f).apply {
            color = floatArrayOf(0.07f, 0.08f, 0.12f, 1f); z = 0.012f
        }
        darkPrompt.add(Element(0.24f, -0.085f, 0.26f, 0.092f, Shaders.SOLID).apply {
            radius = 0.046f; color = floatArrayOf(1f, 1f, 1f, 0.16f); hitPad = 0.015f; z = 0.008f
            onClick = {
                darkPromptVisible = false
                darkPromptDismissedUntil = SystemClock.uptimeMillis() + 180_000L
            }
        })
        label(darkPrompt, "Dismiss", 0.24f, -0.085f, 0.033f, 600, 14f).z = 0.012f
    }

    fun update(dt: Float) {
        lastFrameDt = dt
        val now = SystemClock.uptimeMillis()
        val ease = 1f - exp(-dt * 9f)
        if (waiting.isNotEmpty() && now - waiting.first().launchedAt > 17_000L) {
            onShellFailed("App host timed out · check setup and retry")
        }
        environment.update(dt)
        syncWorldAudioNow()
        refreshStatus()
        if (toast.visible && now > toastUntil) toast.visible = false
        if (scanning) updateScan() else if (locating) updateLocate()
        scan.visible = (scanning || locating) && !tutorial.active

        if (tutorial.active) {
            val headYaw = deg(atan2(headNow[8], headNow[10]))
            if (abs(angle(headYaw - tutorialPanel.targetYaw)) > 55f) tutorialPanel.targetYaw = headYaw
            val hoveringAim = tutorialAimTarget != null && hit?.element === tutorialAimTarget
            tutorial.update(dt, handSeen, hoveringAim)
            if (tutorial.dirty) {
                buildTutorial()
            } else if (tutorial.step == TutorialController.Step.PINCH_CLICK) {
                // Update closeness visuals in-place so the pressed button reference stays intact during pinch.
                // Bright green + full 100% bar appear ONLY when the real pinch click is active (handPressed).
                val barPct = if (handPressed) 1f else (closeness * 0.90f).coerceAtLeast(0.04f)
                val cw = 0.60f * barPct
                tutorialClosenessFill?.let { bar ->
                    bar.w = cw
                    bar.x = -0.30f + cw / 2f
                    bar.color = if (handPressed) floatArrayOf(0.24f, 0.90f, 0.50f, 1f) else floatArrayOf(0.36f, 0.72f, 1f, 0.92f)
                }
                tutorialClickBtn?.let { btn ->
                    btn.color = if (handPressed) floatArrayOf(0.24f, 0.90f, 0.46f, 0.96f)
                    else if (hit?.element === btn) floatArrayOf(1f, 1f, 1f, 0.36f)
                    else floatArrayOf(1f, 1f, 1f, 0.26f)
                }
                tutorialLastClosenessBucket = (closeness * 15f).toInt()
            }
        }
        tutorialPanel.visible = tutorial.active
        home.visible = homeVisible && !scanning && !locating && !tutorial.active
        tabs.visible = home.visible
        status.visible = home.visible

        val grabbing = isDown && pressed?.element?.grab == true
        wallAlpha += ((if (scanning) 1f else if (grabbing) 0.8f else 0f) - wallAlpha) * ease
        pageAnim += (page - pageAnim) * ease
        if (wrist.visible) {
            if (hit?.panel === wrist) wristUntil = maxOf(wristUntil, now + 2000)
            if (now > wristUntil || scanning || tutorial.active) wrist.visible = false
        }
        if (home.visible && centerPending) {
            home.targetYaw = deg(atan2(headNow[8], headNow[10]))
            home.targetPitch = deg(asin((-headNow[9]).coerceIn(-1f, 1f))).coerceIn(-22f, 22f)
            // Gravity-leveled basis (zero phone roll) so the launcher and open windows share a straight horizon.
            Matrix.setIdentityM(launcherPose, 0)
            Matrix.rotateM(launcherPose, 0, home.targetYaw, 0f, 1f, 0f)
            Matrix.rotateM(launcherPose, 0, home.targetPitch, 1f, 0f, 0f)
            home.settle(); tabs.settle(); status.settle()
            centerPending = !poseReady
        }
        home.update(ease, eye, launcherPose)
        tabs.update(ease, eye, launcherPose, -.86f)
        status.update(ease, eye, launcherPose, .84f)
        for (p in listOf(toast, darkPrompt, scan, tutorialPanel, wrist)) p.update(ease, eye)
        darkPrompt.visible = darkPromptVisible && !scanning && !locating && !tutorial.active
        keyboard.visible = keyboardVisible && (!homeVisible || (tab == Tab.APPS && appSearchActive)) && !scanning && !tutorial.active
        keyboard.update(if (isDown && pressed?.panel === keyboard) 1f - exp(-dt * 16f) else ease, eye)
        if (room.active) {
            for (w in windows) if (w !== cinema && !room.hasAnchor(w) &&
                !(pressed?.panel === w.panel && grabbing)) pin(w)
            room.refreshAnchors()
        }
        for (w in windows) {
            val wasVisible = w.panel.visible
            w.panel.visible = !scanning && !locating && !tutorial.active && (cinema == null || cinema === w)
            val targetDim = if (homeVisible) 0.34f else 1f
            w.panel.dim += (targetDim - w.panel.dim) * ease
            val moving = isDown && pressed?.panel === w.panel && grabbing
            if (moving) drag()
            w.panel.update(if (moving) 1f - exp(-dt * 18f) else ease, eye)
            val hadFrame = w.hasFrame
            w.updateTexture()
            if (w.consumeResize()) buildWindow(w)
            if ((!wasVisible && w.panel.visible) || (!hadFrame && w.hasFrame)) {
                w.controlsUntil = now + CONTROLS_MS
                w.controlsAlpha = if (homeVisible) 0f else 1f
            }
            updateControls(w, now, ease)
            w.panel.elements.firstOrNull { it.window != null }?.let {
                it.alpha += ((if (w.hasFrame) 1f else 0f) - it.alpha) * ease
            }
        }
        pcWindow?.takeIf { !it.closed }?.let { pc ->
            if (pc.panel.visible) { pcHiddenSince = 0L; pc.setActive(true) }
            else if (pcHiddenSince == 0L) pcHiddenSince = now
            else if (now - pcHiddenSince > PC_IDLE_PAUSE_MS) pc.setActive(false)
        }
        macWindow?.takeIf { !it.closed }?.let { mac ->
            if (mac.panel.visible) { pcHiddenSince = 0L; mac.setActive(true) }
            else if (pcHiddenSince == 0L) pcHiddenSince = now
            else if (now - pcHiddenSince > PC_IDLE_PAUSE_MS) mac.setActive(false)
        }
        if (tab == Tab.APPS) layoutPages()

        hit = pick()
        if (isDown && (!grabbing || pressed?.panel === keyboard)) drag()
        updateDwell(dt)
        val over = hit?.element
        for (p in panels()) for (e in p.elements) {
            val target = if (e === over && (e.onClick != null || e.grab || e.slider)) 1f else 0f
            e.hover += (target - e.hover) * ease
            e.press += ((if (isDown && pressed?.element === e && e.window == null) 1f else 0f) - e.press) * ease
        }
        val tip = over?.tooltip
        if (tip != null && hit?.panel != null && !isDown) {
            if (over !== hoverTooltipEl) {
                hoverTooltipEl = over
                hoverTooltipPanel = hit?.panel
                hoverTooltipText = tip
                hoverTooltipSince = now
            }
            val showTip = now - hoverTooltipSince >= 110L
            hoverTooltipAlpha += ((if (showTip) 1f else 0f) - hoverTooltipAlpha) * (1f - exp(-dt * 14f))
        } else {
            hoverTooltipAlpha += (0f - hoverTooltipAlpha) * (1f - exp(-dt * 16f))
            if (hoverTooltipAlpha < 0.02f) {
                hoverTooltipEl = null
                hoverTooltipPanel = null
                hoverTooltipAlpha = 0f
            }
        }
        if (keyboardVisible && keyboardPopUntil > 0L && now >= keyboardPopUntil) {
            keyboardPopUntil = 0L
            buildKeyboard()
        }
    }

    // ---------------------------------------------------------------- Vision Pro 3D Keyboard

    private fun toggleKeyboard(win: Window3D) {
        if (keyboardVisible && focused === win) hideKeyboard()
        else showKeyboard(win)
    }

    private fun showKeyboard(win: Window3D? = focused) {
        val target = win ?: focused ?: return
        focused = target
        val dir = FloatArray(3)
        val anchorYaw = if (win != null) {
            val dx = target.panel.targetPos[0] - eye[0]
            val dz = target.panel.targetPos[2] - eye[2]
            deg(atan2(-dx, -dz))
        } else deg(atan2(headNow[8], headNow[10]))
        val dist = (target.distance * 0.72f).coerceIn(1.05f, 1.85f)
        val pitch = -20f
        Panel.direction(anchorYaw, pitch, dir)
        for (i in 0..2) keyboard.targetPos[i] = eye[i] + dir[i] * dist
        keyboard.targetYaw = anchorYaw
        keyboard.targetPitch = -16f
        if (!keyboardVisible) {
            keyboard.alpha = 0f
            keyboard.settle()
        }
        keyboardPreview = ""
        keyboardVisible = true
        buildKeyboard()
        windows.firstOrNull { it === target }?.let(::buildWindow)
    }

    private fun showAppSearchKeyboard() {
        if (keyboardVisible && appSearchActive) {
            appSearchActive = false
            hideKeyboard()
            buildHome()
            return
        }
        appSearchActive = true
        val anchorYaw = home.targetYaw
        val dir = FloatArray(3)
        Panel.direction(anchorYaw, -21f, dir)
        for (i in 0..2) keyboard.targetPos[i] = eye[i] + dir[i] * 1.45f
        keyboard.targetYaw = anchorYaw
        keyboard.targetPitch = -17f
        keyboard.alpha = 0f
        keyboard.settle()
        keyboardPreview = appQuery
        keyboardVisible = true
        buildKeyboard()
        buildHome()
    }

    private fun hideKeyboard() {
        if (!keyboardVisible) return
        val prev = focused
        val wasSearch = appSearchActive
        keyboardVisible = false
        appSearchActive = false
        keyboardPopUntil = 0L
        if (wasSearch && homeVisible && tab == Tab.APPS) buildHome()
        if (prev != null && !prev.closed) buildWindow(prev)
    }

    private fun sendKeyText(ch: String, labelX: Float, labelY: Float) {
        if (appSearchActive && homeVisible && tab == Tab.APPS) {
            appQuery = (appQuery + ch).take(24)
            keyboardPreview = appQuery
            page = 0
            buildHome()
        } else {
            focused?.typeText(ch)
            keyboardPreview = (keyboardPreview + ch).takeLast(28)
        }
        if (ch.length == 1 && ch[0] != ' ') {
            keyboardPopKey = ch
            keyboardPopX = labelX
            keyboardPopY = labelY + 0.088f
            keyboardPopUntil = SystemClock.uptimeMillis() + 180L
        }
        if (keyboardShift && ch.length == 1 && ch[0].isLetter()) {
            keyboardShift = false
        }
        buildKeyboard()
    }

    private fun sendKeyCode(code: Int) {
        if (appSearchActive && homeVisible && tab == Tab.APPS) {
            if (code == KeyEvent.KEYCODE_DEL && appQuery.isNotEmpty()) {
                appQuery = appQuery.dropLast(1)
                keyboardPreview = appQuery
                page = 0
                buildHome()
            } else if (code == KeyEvent.KEYCODE_ENTER) {
                hideKeyboard()
                return
            }
            buildKeyboard()
            return
        }
        focused?.pressKey(code)
        if (code == KeyEvent.KEYCODE_DEL && keyboardPreview.isNotEmpty()) {
            keyboardPreview = keyboardPreview.dropLast(1)
        } else if (code == KeyEvent.KEYCODE_ENTER) {
            keyboardPreview = ""
        }
        buildKeyboard()
    }

    private fun buildKeyboard(): Unit = keyboard.rebuild {
        val boardW = 1.24f
        val boardH = 0.56f
        // Vision Pro floating frosted glass deck + soft depth shadow
        keyboard.add(Element(0f, -0.02f, boardW, boardH, Shaders.SHADOW).apply {
            radius = 0.06f; z = -0.02f; color = floatArrayOf(0f, 0f, 0f, 0.42f)
        })
        keyboard.add(Element(0f, 0f, boardW, boardH, Shaders.GLASS).apply {
            radius = 0.055f; color = floatArrayOf(0.06f, 0.07f, 0.10f, 0.22f)
        })

        // Header bar: live typed preview + size controls + close button
        val headerY = boardH / 2 - 0.048f
        val headerText = if (keyboardPreview.isNotEmpty()) keyboardPreview
        else if (appSearchActive && homeVisible && tab == Tab.APPS) "Search installed apps"
        else "Typing into ${focused?.title ?: "window"}"
        label(keyboard, headerText, -boardW / 2 + 0.055f, headerY, 0.032f, 500, 22f, align = -1f, alpha = if (keyboardPreview.isNotEmpty()) 0.96f else 0.68f).z = 0.008f
        for ((glyph, xPos, delta, tip) in listOf(
            listOf(Glyph.MINUS, boardW / 2 - 0.255f, -10, "Smaller keyboard"),
            listOf(Glyph.PLUS, boardW / 2 - 0.135f, 10, "Larger keyboard"),
        )) {
            val g = glyph as Glyph
            val kx = xPos as Float
            val step = delta as Int
            val labelTip = tip as String
            keyboard.add(Element(kx, headerY, 0.056f, 0.056f, Shaders.SOLID).apply {
                radius = 0.028f; color = floatArrayOf(1f, 1f, 1f, 0.14f); hitPad = 0.012f; z = 0.008f
                tooltip = labelTip
                onClick = {
                    prefs.keyboardScalePct += step
                    keyboardPreviewScale = -1f
                    buildKeyboard()
                }
            })
            keyboard.add(Element(kx, headerY, 0.028f, 0.028f, Shaders.IMAGE).apply {
                tex = text.glyph(g).id; z = 0.012f
            })
        }
        label(keyboard, "${prefs.keyboardScalePct}%", boardW / 2 - 0.195f, headerY, 0.024f, 600, 6f, alpha = 0.72f).z = 0.009f
        keyboard.add(Element(boardW / 2 - 0.055f, headerY, 0.062f, 0.062f, Shaders.SOLID).apply {
            radius = 0.031f; color = floatArrayOf(1f, 1f, 1f, 0.16f); hitPad = 0.012f; z = 0.008f
            tooltip = "Hide keyboard"
            onClick = { hideKeyboard() }
        })
        keyboard.add(Element(boardW / 2 - 0.055f, headerY, 0.030f, 0.030f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.CLOSE).id; z = 0.012f
        })

        val rows = if (keyboardSymbols) {
            listOf("1234567890", "@#$%&-+()/", "*\"':;!?=_", ",.~{}[]")
        } else {
            listOf("1234567890", "qwertyuiop", "asdfghjkl", "zxcvbnm")
        }
        val keyH = 0.074f
        val gapX = 0.012f
        val gapY = 0.013f
        val usableW = boardW - 0.07f
        val startY = headerY - 0.078f

        fun addKey(cap: String, x: Float, y: Float, w: Float, accent: Boolean = false, active: Boolean = false, action: () -> Unit) {
            keyboard.add(Element(x, y, w, keyH, Shaders.SOLID).apply {
                radius = 0.022f
                color = when {
                    accent -> floatArrayOf(0.18f, 0.56f, 1f, 0.92f)
                    active -> floatArrayOf(1f, 1f, 1f, 0.42f)
                    else -> floatArrayOf(1f, 1f, 1f, 0.15f)
                }
                lift = 0.028f
                hitPad = 0.006f
                z = 0.007f
                onClick = action
            })
            val fontEm = if (cap.length == 1) 0.036f else 0.028f
            label(keyboard, cap, x, y, fontEm, if (accent || active) 650 else 550, 10f).apply {
                lift = 0.028f; z = 0.012f
            }
        }

        // Rows 0..2: uniform rows (row 2 slightly inset like Apple Magic/Vision Pro keyboard)
        for (r in 0..2) {
            val chars = rows[r]
            val y = startY - r * (keyH + gapY)
            val keyW = (usableW - gapX * (10 - 1)) / 10f
            val rowW = chars.length * keyW + (chars.length - 1) * gapX
            var x = -rowW / 2f + keyW / 2f
            for (rawCh in chars) {
                val display = if (!keyboardSymbols && keyboardShift && rawCh.isLetter()) rawCh.uppercase() else rawCh.toString()
                val kx = x
                addKey(display, kx, y, keyW) { sendKeyText(display, kx, y) }
                x += keyW + gapX
            }
        }

        // Row 3: Shift + z..m + Backspace
        run {
            val chars = rows[3]
            val y = startY - 3 * (keyH + gapY)
            val keyW = (usableW - gapX * 9) / 10f
            val sideW = keyW * 1.45f
            val totalW = sideW * 2f + chars.length * keyW + gapX * (chars.length + 1)
            var x = -totalW / 2f
            addKey(if (keyboardSymbols) "#+=" else "⇧", x + sideW / 2f, y, sideW, active = keyboardShift && !keyboardSymbols) {
                if (!keyboardSymbols) keyboardShift = !keyboardShift
                buildKeyboard()
            }
            x += sideW + gapX
            for (rawCh in chars) {
                val display = if (!keyboardSymbols && keyboardShift && rawCh.isLetter()) rawCh.uppercase() else rawCh.toString()
                val kx = x + keyW / 2f
                addKey(display, kx, y, keyW) { sendKeyText(display, kx, y) }
                x += keyW + gapX
            }
            addKey("⌫", x + sideW / 2f, y, sideW) { sendKeyCode(KeyEvent.KEYCODE_DEL) }
        }

        // Row 4: 123/ABC + , + space + . + Enter
        run {
            val y = startY - 4 * (keyH + gapY)
            val weights = listOf(1.5f, 1.0f, 4.6f, 1.0f, 1.9f)
            val sumW = weights.sum()
            val avail = usableW - gapX * (weights.size - 1)
            var x = -usableW / 2f
            val caps = listOf(if (keyboardSymbols) "ABC" else "123", ",", "space", ".", "↵")
            for (i in caps.indices) {
                val kw = avail * (weights[i] / sumW)
                val cx = x + kw / 2f
                when (i) {
                    0 -> addKey(caps[i], cx, y, kw, active = keyboardSymbols) {
                        keyboardSymbols = !keyboardSymbols
                        buildKeyboard()
                    }
                    1 -> addKey(",", cx, y, kw) { sendKeyText(",", cx, y) }
                    2 -> addKey("space", cx, y, kw) { sendKeyText(" ", cx, y) }
                    3 -> addKey(".", cx, y, kw) { sendKeyText(".", cx, y) }
                    4 -> addKey("↵", cx, y, kw, accent = true) { sendKeyCode(KeyEvent.KEYCODE_ENTER) }
                }
                x += kw + gapX
            }
        }

        // Ergonomic floating grab bar + corner resize handle beneath the keyboard
        keyboard.add(Element(0f, -boardH / 2 - 0.042f, 0.28f, 0.024f, Shaders.SOLID).apply {
            radius = 0.012f; color = floatArrayOf(1f, 1f, 1f, 0.72f); grab = true; hitPad = 0.04f; tooltip = "Move keyboard"
        })
        keyboard.add(Element(0.595f, -0.322f, 0.068f, 0.068f, Shaders.SOLID).apply {
            radius = 0.034f; color = floatArrayOf(1f, 1f, 1f, 0.16f); corner = true; hitPad = 0.035f
            tooltip = "Resize keyboard"
        })
        keyboard.add(Element(0.595f, -0.322f, 0.034f, 0.034f, Shaders.IMAGE).apply {
            tex = text.glyph(Glyph.CORNER).id; z = 0.01f
        })

        // Floating key-preview pop bubble (Batash VR Key.bubble() feel)
        if (keyboardPopUntil > SystemClock.uptimeMillis() && keyboardPopKey.isNotEmpty()) {
            keyboard.add(Element(keyboardPopX, keyboardPopY, 0.095f, 0.095f, Shaders.SOLID).apply {
                radius = 0.026f; color = floatArrayOf(0.18f, 0.56f, 1f, 0.96f); z = 0.05f
            })
            label(keyboard, keyboardPopKey, keyboardPopX, keyboardPopY, 0.050f, 700, 4f).z = 0.055f
        }
    }

    private fun layoutPages() {
        var index = 0
        val spread = 1f + (1f - home.alpha) * 0.35f
        var previous: Element? = null
        for (e in home.elements) {
            if (e.page < 0) continue
            val (gx, gy) = slot(index / 2 % PER_PAGE)
            val offset = e.page - pageAnim
            e.x = gx * spread + offset * 1.7f
            e.y = gy * spread + if (index % 2 == 0) 0.03f else -0.115f
            e.alpha = (1f - abs(offset) * 1.4f).coerceIn(0f, 1f)
            if (index % 2 == 1) previous?.let { e.z = it.hover * 0.02f }
            previous = e
            index++
        }
    }

    fun draw(head: FloatArray, viewProj: FloatArray, tan: FloatArray, eyeIndex: Int = 0) {
        environment.draw(head, tan)
        Matrix.transposeM(headInv, 0, head, 0)
        glBlendFuncSeparate(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, GL_ONE_MINUS_SRC_ALPHA)
        for (program in arrayOf(quad, quadExternal)) {
            program.use()
            glUniformMatrix4fv(program["uViewProj"], 1, false, viewProj, 0)
            glUniformMatrix4fv(program["uHeadInv"], 1, false, headInv, 0)
            glUniform3fv(program["uEye"], 1, eye, 0)
            glUniform1i(program["uTex"], 1)
            glUniform1i(program["uEnv"], 0)
            glUniform1i(program["uCamera"], if (environment.isCamera) 1 else 0)
            glUniform2f(program["uCamTan"], environment.camTanX, environment.camTanY)
            glUniformMatrix3fv(program["uCamReproj"], 1, false, environment.camReproj, 0)
            glUniform1i(program["uFlip"], if (environment.camFlip) 1 else 0)
            glUniform1i(program["uMirror"], if (environment.camMirror) 1 else 0)
            glUniform1f(program["uFade"], environment.fade)
        }
        if (wallAlpha > 0.02f) drawWalls(viewProj)
        Gl.bind(0, environment.texture)
        for (panel in panels().asReversed()) for (e in panel.elements) drawElement(panel, e, eyeIndex)
        drawTooltip()
        drawPointer()
    }

    private fun drawTooltip() {
        val el = hoverTooltipEl ?: return
        val panel = hoverTooltipPanel ?: return
        if (hoverTooltipAlpha < 0.02f || hoverTooltipText.isEmpty() || !panel.visible) return
        val t = text.text(hoverTooltipText, 600, 18f)
        val th = 0.036f * t.height / TextPainter.PX
        val tw = th * t.width / t.height
        val padX = 0.046f
        val pillW = tw + padX
        val pillH = 0.068f
        val tx = el.x
        val ty = el.y + el.h / 2f + pillH / 2f + 0.038f
        val a = hoverTooltipAlpha * panel.alpha
        quad.use()
        place(panel.matrix, tx, ty, 0.06f, 0.94f + 0.06f * hoverTooltipAlpha)
        glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
        glUniform1i(quad["uMode"], Shaders.GLASS)
        glUniform2f(quad["uSize"], pillW, pillH)
        glUniform1f(quad["uPad"], 0.005f)
        glUniform1f(quad["uRadius"], pillH / 2f)
        glUniform1f(quad["uAlpha"], a)
        glUniform1f(quad["uHover"], 0f)
        glUniform4f(quad["uColor"], 0.04f, 0.05f, 0.08f, 0.56f)
        drawUnit()
        place(panel.matrix, tx, ty, 0.066f, 0.94f + 0.06f * hoverTooltipAlpha)
        glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
        glUniform1i(quad["uMode"], Shaders.IMAGE)
        glUniform2f(quad["uSize"], tw, th)
        glUniform1f(quad["uRadius"], 0f)
        glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.98f)
        Gl.bind(1, t.id)
        drawUnit()
    }

    private fun drawWalls(viewProj: FloatArray) {
        wallProgram.use()
        glUniformMatrix4fv(wallProgram["uViewProj"], 1, false, viewProj, 0)
        glUniform1f(wallProgram["uAlpha"], wallAlpha)
        glBindBuffer(GL_ARRAY_BUFFER, 0)
        glEnableVertexAttribArray(0)
        glDisableVertexAttribArray(1)
        for (w in room.walls) {
            glUniformMatrix4fv(wallProgram["uModel"], 1, false, w.matrix, 0)
            glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, w.buffer)
            glDrawArrays(GL_TRIANGLE_FAN, 0, w.polygon.size / 2)
        }
    }

    private fun drawElement(panel: Panel, e: Element, eyeIndex: Int = 0) {
        val alpha = e.alpha * panel.alpha * panel.dim
        if (alpha < 0.01f) return
        val win = e.window
        val useExternal = win != null && win.externalTexture
        val program = if (useExternal) quadExternal else quad
        program.use()
        val scale = if (win != null) e.drawScale else e.drawScale * (1f - e.press * 0.05f)
        place(panel.matrix, e.x, e.y, e.z + e.lift * e.hover * 0.6f, scale)
        glUniformMatrix4fv(program["uModel"], 1, false, model, 0)
        glUniform1i(program["uMode"], e.mode)
        glUniform2f(program["uSize"], e.w, e.h)
        glUniform1f(program["uPad"], if (e.mode == Shaders.SHADOW) 0.14f else 0.006f)
        glUniform1f(program["uRadius"], e.radius)
        glUniform1f(program["uAlpha"], alpha)
        glUniform1f(program["uHover"], e.hover)
        if (e.mode == Shaders.RING) glUniform1f(program["uParam"], if (tutorial.active && tutorial.step == TutorialController.Step.AIM_TARGET) tutorial.progress.coerceAtLeast(0.05f) else 1f)
        glUniform4fv(program["uColor"], 1, e.color, 0)
        val h = hit
        if (h != null && h.element === e) glUniform2f(program["uHit"], h.x, h.y)
        if (useExternal) {
            win!!.prepareEye(eyeIndex)
            glUniformMatrix4fv(program["uTexM"], 1, false, win.texMatrix, 0)
            Gl.bind(1, e.tex, GLES11Ext.GL_TEXTURE_EXTERNAL_OES)
        } else if (e.tex != 0) {
            Gl.bind(1, e.tex)
        }
        drawUnit()
        if (e.front != 0) {
            place(panel.matrix, e.x, e.y, e.z + 0.004f + e.lift * e.hover, scale * (1f + 0.05f * e.hover))
            glUniformMatrix4fv(program["uModel"], 1, false, model, 0)
            glUniform1f(program["uHover"], 0f)
            Gl.bind(1, e.front)
            drawUnit()
        }
    }

    private fun drawPointer() {
        if (!pointerActive) return
        val t = (hit?.t ?: 2f) * 0.97f
        billboard(ray, t)
        quad.use()
        glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
        glUniform1f(quad["uPad"], 0.003f)
        glUniform1f(quad["uHover"], 0f)
        glUniform1f(quad["uAlpha"], 1f)
        // Minimal Apple Vision Pro reticle dot: soft white bead that tightens into a crisp emerald-tinted tap.
        val size = t * if (handPressed) 0.0085f else if (isDown) 0.009f else 0.0115f
        glUniform1i(quad["uMode"], Shaders.SOLID)
        glUniform2f(quad["uSize"], size, size)
        glUniform1f(quad["uRadius"], size / 2f)
        if (handPressed) glUniform4f(quad["uColor"], 0.34f, 0.96f, 0.58f, 0.98f)
        else glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.90f)
        drawUnit()
        // Ultra-thin halo ring tightens gracefully as thumb & index approach.
        val ring = if (handPressed) 1f else if (handSeen) (closeness * 0.92f).coerceAtLeast(0.01f) else if (dwell > 0.12f) dwell else 0f
        if (ring > 0f) {
            val ringSize = t * (0.042f - 0.014f * if (handPressed) 1f else closeness)
            glUniform1i(quad["uMode"], Shaders.RING)
            glUniform2f(quad["uSize"], ringSize, ringSize)
            glUniform1f(quad["uParam"], ring)
            if (handPressed) glUniform4f(quad["uColor"], 0.34f, 0.96f, 0.58f, 0.96f)
            else glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.52f)
            drawUnit()
        }
        if (handSeen) drawFingertips(t)
    }

    private fun billboard(dir: FloatArray, t: Float) {
        Matrix.setIdentityM(model, 0)
        Matrix.translateM(model, 0, eye[0] + dir[0] * t, eye[1] + dir[1] * t, eye[2] + dir[2] * t)
        Matrix.rotateM(model, 0, deg(atan2(-dir[0], -dir[2])), 0f, 1f, 0f)
        Matrix.rotateM(model, 0, deg(asin(dir[1].coerceIn(-1f, 1f))), 1f, 0f, 0f)
    }

    /** Minimal Apple Vision Pro pinch indicator: two whisper-soft pearls on thumb & index + delicate bridge. */
    private fun drawFingertips(depth: Float) {
        val t = (hit?.t ?: depth.coerceIn(0.6f, 2f)) * 0.955f
        val d0 = FloatArray(3)
        val d1 = FloatArray(3)
        toWorld(tips[0], tips[1], d0)
        toWorld(tips[2], tips[3], d1)
        val p0 = FloatArray(3) { eye[it] + d0[it] * t }
        val p1 = FloatArray(3) { eye[it] + d1[it] * t }

        // Delicate translucent filament joining thumb & index as they approach.
        val bridgeAlpha = if (handPressed) 0.65f else ((closeness - 0.25f) / 0.75f).coerceIn(0f, 1f) * 0.42f
        if (bridgeAlpha > 0.02f) {
            val dx = p1[0] - p0[0]; val dy = p1[1] - p0[1]; val dz = p1[2] - p0[2]
            val len = hypot(hypot(dx, dy), dz)
            if (len > 1e-4f) {
                val mx = (p0[0] + p1[0]) * 0.5f; val my = (p0[1] + p1[1]) * 0.5f; val mz = (p0[2] + p1[2]) * 0.5f
                val mdx = (d0[0] + d1[0]) * 0.5f; val mdy = (d0[1] + d1[1]) * 0.5f; val mdz = (d0[2] + d1[2]) * 0.5f
                val mn = hypot(hypot(mdx, mdy), mdz).coerceAtLeast(1e-5f)
                val bx = dx / len; val by = dy / len; val bz = dz / len
                val nx = -mdx / mn; val ny = -mdy / mn; val nz = -mdz / mn
                val yx = ny * bz - nz * by; val yy = nz * bx - nx * bz; val yz = nx * by - ny * bx
                val yn = hypot(hypot(yx, yy), yz).coerceAtLeast(1e-5f)
                model[0] = bx; model[1] = by; model[2] = bz; model[3] = 0f
                model[4] = yx / yn; model[5] = yy / yn; model[6] = yz / yn; model[7] = 0f
                model[8] = nx; model[9] = ny; model[10] = nz; model[11] = 0f
                model[12] = mx; model[13] = my; model[14] = mz; model[15] = 1f
                val thick = t * 0.004f
                glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
                glUniform1i(quad["uMode"], Shaders.SOLID)
                glUniform2f(quad["uSize"], len, thick)
                glUniform1f(quad["uRadius"], thick * 0.5f)
                if (handPressed) glUniform4f(quad["uColor"], 0.34f, 0.96f, 0.58f, bridgeAlpha)
                else glUniform4f(quad["uColor"], 1f, 1f, 1f, bridgeAlpha)
                drawUnit()
            }
        }

        // Only thumb & index minimal frosted pearls (no stick-figure skeleton clutter).
        for (i in 0..1) {
            val dir = if (i == 0) d0 else d1
            billboard(dir, t)
            glUniformMatrix4fv(quad["uModel"], 1, false, model, 0)
            glUniform1i(quad["uMode"], Shaders.SOLID)
            val baseSize = t * if (handPressed) 0.015f else 0.012f
            // Soft outer halo for legibility on both bright YouTube videos and dark worlds.
            glUniform2f(quad["uSize"], baseSize * 2.1f, baseSize * 2.1f)
            glUniform1f(quad["uRadius"], baseSize * 1.05f)
            if (handPressed) glUniform4f(quad["uColor"], 0.34f, 0.96f, 0.58f, 0.24f)
            else glUniform4f(quad["uColor"], 0.06f, 0.09f, 0.14f, 0.26f)
            drawUnit()
            // Crisp minimal pearl core.
            glUniform2f(quad["uSize"], baseSize, baseSize)
            glUniform1f(quad["uRadius"], baseSize * 0.5f)
            if (handPressed) glUniform4f(quad["uColor"], 0.34f, 0.96f, 0.58f, 0.96f)
            else glUniform4f(quad["uColor"], 1f, 1f, 1f, 0.88f)
            drawUnit()
        }
    }

    private fun place(panel: FloatArray, x: Float, y: Float, z: Float, scale: Float) {
        Matrix.translateM(model, 0, panel, 0, x, y, z)
        if (scale != 1f) Matrix.scaleM(model, 0, scale, scale, 1f)
    }

    private fun drawUnit() {
        glBindBuffer(GL_ARRAY_BUFFER, unit)
        glEnableVertexAttribArray(0)
        glDisableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 0, 0)
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4)
    }

    companion object {
        private const val CONTROLS_MS = 3200L
        private const val CONTROLS_EXPANDED_MS = 6500L
        const val PER_PAGE = 13
        const val PC_IDLE_PAUSE_MS = 10_000L
        private val DWELL_COS = cos(rad(1.3f))
        private val SLOT_DEPTHS = floatArrayOf(2.0f, 2.65f, 3.35f, 4.1f)
        private val SLOT_PITCHES = floatArrayOf(0f, 24f, -24f, 46f, -46f)
        private val SLOT_YAW_OFFSETS = floatArrayOf(0f, 38f, -38f, 76f, -76f, 114f, -114f, 152f, -152f, 180f)

        /** Finds the nearest non-overlapping (yaw, pitch, distance) slot in 3D space around [centerYaw]. */
        fun findFreeSlot(centerYaw: Float, taken: List<Triple<Float, Float, Float>>, centerPitch: Float = 0f): Triple<Float, Float, Float> {
            for (d in SLOT_DEPTHS) {
                for (offset in SLOT_PITCHES) {
                    val pitch = (centerPitch + offset).coerceIn(-85f, 85f)
                    val yawSep = (32f / cos(rad(pitch)).coerceAtLeast(0.5f)).coerceAtMost(48f)
                    for (off in SLOT_YAW_OFFSETS) {
                        val yaw = angle(centerYaw + off)
                        val busy = taken.any { (ty, tp, td) ->
                            abs(td - d) < 0.45f && abs(angle(ty - yaw)) < yawSep && abs(tp - pitch) < 20f
                        }
                        if (!busy) return Triple(yaw, pitch, d)
                    }
                }
            }
            // Fallback spiral well beyond 200 simultaneous slots so nothing ever hard-blocks.
            val i = taken.size
            val yaw = angle(centerYaw + (i * 137.5f))
            val pitch = ((i % 5) - 2) * 20f
            val d = 2.0f + (i / 45) * 0.65f
            return Triple(yaw, pitch, d.coerceAtMost(Room.MAX_DISTANCE - 0.5f))
        }

        // At 2 m allow room for the full grid, the status strip and the bottom tabs.
        internal fun launcherScale(x: Float, y: Float) = minOf(1f, x / .46f, y / .52f).coerceAtLeast(.1f)

        fun slot(i: Int): Pair<Float, Float> = when {
            i < 4 -> (i - 1.5f) * 0.32f to 0.345f
            i < 9 -> (i - 6f) * 0.32f to 0f
            else -> (i - 10.5f) * 0.32f to -0.345f
        }

        private fun deg(r: Float) = (r * 180.0 / PI).toFloat()
        private fun rad(d: Float) = (d * PI / 180.0).toFloat()
        private fun angle(d: Float) = ((d + 540f) % 360f + 360f) % 360f - 180f
    }
}
