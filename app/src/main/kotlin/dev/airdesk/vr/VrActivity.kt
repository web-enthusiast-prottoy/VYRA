package dev.airdesk.vr

import android.Manifest
import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.OpenableColumns
import android.util.Log
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Toast
import android.widget.TextView
import android.widget.LinearLayout
import android.view.Gravity
import android.view.ViewGroup.LayoutParams
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import com.google.ar.core.ArCoreApk
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGL10
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.egl.EGLDisplay
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sqrt

class VrActivity : ComponentActivity(), GLSurfaceView.Renderer, Scene.Host {
    private lateinit var view: GLSurfaceView
    private lateinit var prefs: Prefs
    private lateinit var head: HeadTracker
    private lateinit var thermal: ThermalGuard
    private lateinit var shell: ShellClient
    private lateinit var pinchDetector: PinchDetector
    private lateinit var camera: CameraFeed
    private lateinit var audio: AudioManager
    private lateinit var worldAudio: WorldAudio
    private lateinit var voice: VrVoice
    private var voiceDuckFocus: AudioFocusRequest? = null
    private lateinit var room: Room
    private var roomOpened = false
    private var motion = 0f
    private var statFrames = 0
    private var statWorst = 0f
    private var statSince = 0L
    private val roomRestarts = ArrayDeque<Long>()
    private var roomPending = false
    @Volatile private var started = false
    private var arUnavailable = false
    private var restoreRoom = true
    private var installRequested = false
    private var availabilityChecks = 0
    private var resumeFailures = 0
    private val retryCamera = Runnable { applyCamera() }
    private val visual = VisualTracking()
    private val geometry = FrameGeometry()
    private val position = FloatArray(3)
    private var lastSequence = -1L
    private var captureNs = 0L
    private var previousDetections = 0L
    private var previousInferences = 0L
    private var fps = 0
    private var handRate = 0
    private var inferenceRate = 0
    private var lastBadgeAt = 0L
    private lateinit var badges: List<TextView>
    private var lastPass = false
    private var badgeMode = ""
    private var badgeSince = 0L
    private val io = Executors.newSingleThreadScheduledExecutor()
    private val main = Handler(Looper.getMainLooper())

    @Volatile private var scene: Scene? = null
    @Volatile private var apps: List<AppEntry> = emptyList()
    @Volatile private var level = ThermalGuard.Level.COOL
    @Volatile private var stereo = true
    @Volatile private var rotation = Surface.ROTATION_90
    @Volatile private var lensDirty = true

    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        var label = "Local Cinema"
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) label = c.getString(0)?.substringBeforeLast('.') ?: label
            }
        }
        post { it.openMovie(uri, label) }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(id: Int) = Unit
        override fun onDisplayRemoved(id: Int) = Unit
        override fun onDisplayChanged(id: Int) {
            val dm = getSystemService(DisplayManager::class.java)
            val disp = dm.getDisplay(id) ?: return
            val myId = if (Build.VERSION.SDK_INT >= 30) display?.displayId else @Suppress("DEPRECATION") windowManager.defaultDisplay.displayId
            if (id == myId) {
                changeRotation(disp.rotation)
            } else if (disp.rotation % 2 == 1) {
                post { it.onDisplayRotated(id) }
            }
        }
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        prefs = Prefs(this)
        stereo = prefs.stereo
        applyOrientation()
        head = HeadTracker(this)
        audio = getSystemService(AudioManager::class.java)
        worldAudio = WorldAudio()
        voice = VrVoice(this, ::post, ::setVoiceDuck) {
            started && scene != null && hasWindowFocus() && level < ThermalGuard.Level.HOT
        }
        volumeControlStream = AudioManager.STREAM_MUSIC
        shell = ShellClient(this,
            onReady = { post { it.onShellReady() } },
            onFailed = { reason -> post { it.onShellFailed(reason) } },
            onLost = { post { it.onShellLost() } },
        )
        room = Room(this)
        window.attributes = window.attributes.apply {
            if (Build.VERSION.SDK_INT >= 30) preferredRefreshRate = 60f
        }
        thermal = ThermalGuard(this, ::onHeat)
        pinchDetector = PinchDetector(pinchSink).also { it.setThreshold(prefs.pinchPct / 100f) }
        camera = CameraFeed(
            this,
            pinchDetector,
            { },
            { m -> post { it.toast(m) } },
            onFlashlight = ::flashlightResult,
            onJoints = { j -> post { it.handJoints(j) } },
        )
        camera.flip180 = prefs.cameraFlip180
        camera.mirror = prefs.cameraMirror
        camera.setWideCamera(prefs.wideCamera, !stereo && rotation % 2 == 1)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = GLSurfaceView(this).apply {
            setEGLContextClientVersion(3)
            setEGLConfigChooser(RecordableConfigChooser)
            preserveEGLContextOnPause = true
            setRenderer(this@VrActivity)
        }
        setContentView(view)
        shell.bind()
        val strip = LinearLayout(this).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, (20 * resources.displayMetrics.density).toInt(), 0, 0)
        }
        badges = List(2) {
            val badge = TextView(this).apply {
                setTextColor(android.graphics.Color.WHITE)
                setBackgroundColor(0xb3202428.toInt())
                gravity = Gravity.CENTER
                textSize = 12f
                setPadding(8, 5, 8, 5)
                visibility = View.GONE
            }
            strip.addView(badge, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            badge
        }
        addContentView(strip, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        hideBars()
        rotation = CameraFeed.displayRotation(this)
        getSystemService(DisplayManager::class.java).registerDisplayListener(displayListener, main)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (voice.active) voice.stop("Voice off")
                else if (scene == null) exit() else post { it.onBack() }
            }
        })
        io.execute {
            apps = AppRepository.load(this)
            post { it.setApps(apps) }
        }
        io.scheduleWithFixedDelay(::watchWindows, 1, 1, TimeUnit.SECONDS)
    }

    override fun onResume() {
        super.onResume()
        changeRotation(CameraFeed.displayRotation(this))
        started = true
        worldAudio.onResume()
        head.start()
        thermal.start()
        view.onResume()
        voice.resume()
        applyCamera()
        post { s -> s.openWindows().forEach { w -> shell.call { it.setSurface(w.displayId, w.surface) } } }
        post { it.centerLauncher(); it.onPcResume() }
    }

    override fun onPause() {
        started = false
        voice.pause()
        worldAudio.onPause()
        flashlightResult(false, null)
        main.removeCallbacks(retryCamera)
        camera.invalidateFrames()
        post {
            it.cancelInput(); it.environment.resetReadback()
            lastFrame = 0L; statSince = 0L; statFrames = 0; statWorst = 0f
            touching = false; hovering = false; looking = false
        }
        post { s -> s.openWindows().forEach { w -> shell.call { it.setSurface(w.displayId, null) } } }
        post { it.onPcPause(); it.pauseMedia() }
        view.queueEvent(::stopDemo)
        camera.configure(passthrough = false, hands = false)
        head.stop()
        thermal.stop()
        view.onPause()
        room.pause()
        super.onPause()
    }

    override fun onDestroy() {
        setVoiceDuck(false)
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(displayListener)
        visual.close()
        camera.close()
        worldAudio.release()
        io.shutdownNow()
        Thread { if (io.awaitTermination(5, TimeUnit.SECONDS)) room.close() }.start()
        shell.unbind()
        super.onDestroy()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideBars()
        if (::voice.isInitialized && started) voice.syncControls()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        changeRotation(CameraFeed.displayRotation(this))
    }

    private fun changeRotation(rot: Int) {
        if (rot == rotation) return
        rotation = rot
        camera.onRotation(rot)
        camera.setWideCamera(prefs.wideCamera, !stereo && rot % 2 == 1)
        head.resetStabilizer()
        post {
            touching = false; hovering = false; looking = false
            it.cancelInput()
            it.centerLauncher()
            it.environment.resetReadback()
            captureNs = 0L
        }
        lensDirty = true
    }

    private fun hideBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.run {
                systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsets.Type.systemBars())
            }
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                    View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
        }
    }

    private fun post(block: (Scene) -> Unit): Unit = view.queueEvent { scene?.let(block) }

    private fun onHeat(next: ThermalGuard.Level) {
        level = next
        when (next) {
            ThermalGuard.Level.HOT -> {
                if (voice.active) voice.stop()
                post { it.toast("Phone is warm: camera paused") }
                applyCamera()
            }
            ThermalGuard.Level.CRITICAL -> {
                if (voice.active) voice.stop()
                Toast.makeText(this, "VR closed to cool the phone down.", Toast.LENGTH_LONG).show()
                finish()
            }
            else -> applyCamera()
        }
    }

    private fun cameraAllowed() = checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun applyOrientation() {
        // FULL_SENSOR rotates freely between portrait and landscape in mono mode even if system Auto-rotate is off.
        val desired = if (stereo) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        else ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR
        if (requestedOrientation != desired) requestedOrientation = desired
    }

    /** Main-thread camera ownership. Re-evaluate on resume, tutorial exit and permission changes. */
    private fun applyCamera() {
        main.removeCallbacks(retryCamera)
        if (!started || isDestroyed) return
        val s = scene ?: return
        val tutorial = s.tutorial.active
        val permitted = cameraAllowed()
        val allowed = level < ThermalGuard.Level.HOT && permitted
        val pass = tutorial || prefs.environment == Environment.CAMERA
        val hands = tutorial || prefs.hands
        if (camera.flip180 != prefs.cameraFlip180 || camera.mirror != prefs.cameraMirror ||
            camera.wideCamera != prefs.wideCamera) {
            camera.invalidateFrames()
            post { it.environment.resetReadback() }
        }
        camera.flip180 = prefs.cameraFlip180
        camera.mirror = prefs.cameraMirror
        camera.setWideCamera(prefs.wideCamera, !stereo && rotation % 2 == 1)
        pinchDetector.setThreshold(prefs.pinchPct / 100f)
        pinchDetector.calibrate(scene?.isCalibratingPinch ?: false) { pct ->
            prefs.pinchPct = pct
            pinchDetector.setThreshold(prefs.pinchPct / 100f)
        }
        if (!allowed) {
            flashlightResult(false, null)
            camera.configure(false, false)
            camera.handsStopped()
            room.pause()
            post {
                it.environment.dropRoom()
                it.environment.select(if (pass) 0 else prefs.environment)
                if (!permitted && (pass || hands)) it.toast("Allow camera access to use hand and room tracking")
            }
            return
        }
        if (roomPending) return
        if (!tutorial && prefs.room && !arUnavailable && (pass || roomOpened)) {
            if (!roomOpened) {
                val ar = ArCoreApk.getInstance()
                val available = runCatching { ar.checkAvailability(this) }.getOrNull()
                if (available?.isTransient == true && availabilityChecks++ < 12) {
                    main.postDelayed(retryCamera, 250L)
                    camera.configure(pass, hands, flashlight)
                    return
                }
                if (available?.isSupported == true) {
                    try {
                        if (ar.requestInstall(this, !installRequested) == ArCoreApk.InstallStatus.INSTALL_REQUESTED) {
                            installRequested = true
                            return
                        }
                        camera.configure(false, false)
                        roomPending = true
                        io.execute {
                            val opened = room.open()
                            runOnUiThread {
                                roomPending = false
                                roomOpened = opened
                                arUnavailable = !opened
                                applyCamera()
                            }
                        }
                        return
                    } catch (e: Exception) {
                        Log.w("VYRA", "AR services unavailable", e)
                    }
                }
                arUnavailable = true
            } else {
                camera.configure(false, false)
                if (room.active || room.resume()) {
                    applyRoomFlashlight()
                    resumeFailures = 0
                    if (!hands) camera.handsStopped()
                    post { scene ->
                        if (!scene.tutorial.active) {
                            scene.selectEnvironment()
                            if (restoreRoom && room.active && prefs.environment == Environment.CAMERA) {
                                restoreRoom = false
                                if (room.hasSavedMap) scene.startLocate()
                            }
                        }
                    }
                    return
                }
                // Some camera HALs finish closing CameraX asynchronously.
                if (++resumeFailures < 3) {
                    main.postDelayed(retryCamera, 350L)
                    return
                }
                arUnavailable = true
            }
        }
        if (room.active) room.pause()
        post {
            it.environment.dropRoom()
            if (!tutorial) it.selectEnvironment()
        }
        camera.configure(pass, hands, flashlight)
    }

    private val pinchSink = object : PinchDetector.Sink {
        override fun onObservation(tips: FloatArray, closeness: Float, depth: Float, palm: Float, press: Boolean) {
            val closingNow = pinchDetector.closing
            val reliable = pinchDetector.motionReliable
            post {
                it.handAt(tips, closeness, depth, palm, closingNow, reliable)
                if (press && !touching) it.handPress()
            }
        }
        override fun onPinchDown() {
            Log.i("VYRA", "pinch DOWN")
            post { if (!touching) it.handPress() }
        }
        override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) {
            val closingNow = pinchDetector.closing
            post { it.handAt(tips, closeness, depth, palm, closingNow) }
        }
        override fun onPinchCancel() = post { it.cancelInput(handOnly = true) }
        override fun onHandLost() = post { it.handGone() }
        override fun onPinchUp() {
            Log.i("VYRA", "pinch UP")
            post { it.handRelease() }
        }
    }

    override fun openWindow(window: AppWindow) {
        val w = window.pixelW; val h = window.pixelH
        io.execute {
            if (window.closed) return@execute
            val error = try {
                val service = shell.service ?: error("App host disconnected")
                window.launchedAt = SystemClock.uptimeMillis()
                window.displayId = service.createDisplay("VYRA: ${window.app.label}", w, h, AppWindow.DPI, window.surface)
                service.launch(window.displayId, window.app.component)
            } catch (e: Exception) {
                Log.e("VYRA", "window", e)
                e.message ?: e.javaClass.simpleName
            }
            if (window.closed) shell.call { it.releaseDisplay(window.displayId) }
            else if (error != null) {
                val message = if (error.startsWith("Warning: Activity not started"))
                    "${window.app.label} is already open on the phone. Close it first"
                else "Couldn't open ${window.app.label}. Long-press to open on phone"
                post { it.close(window); it.toast(message) }
            }
        }
    }

    override fun closeWindow(window: AppWindow) {
        if (window.displayId >= 0) runCatching { io.execute { shell.call { it.releaseDisplay(window.displayId) } } }
    }

    override fun openWeb(url: String, title: String): WebWindow = WebWindow(this, url, title)

    override fun stopVoice() = runOnUiThread {
        if (voice.active) voice.stop("Voice off")
    }

    private fun setVoiceDuck(duck: Boolean) {
        if (::worldAudio.isInitialized) worldAudio.setDucked(duck)
        if (!::audio.isInitialized) return
        if (duck) {
            if (voiceDuckFocus != null) return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                .setOnAudioFocusChangeListener {}
                .build()
            if (audio.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                voiceDuckFocus = req
            }
        } else {
            voiceDuckFocus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
            voiceDuckFocus = null
        }
    }

    override fun armVoice() = runOnUiThread { voice.arm() }

    override fun startVoice(continuous: Boolean) = runOnUiThread {
        if (voice.listening || !started || !hasWindowFocus()) return@runOnUiThread
        if (level == ThermalGuard.Level.HOT || level == ThermalGuard.Level.CRITICAL) {
            post { it.toast("Let the phone cool before using Voice") }
        } else voice.start(continuous)
    }

    override fun openMovieWindow(uri: Uri, title: String): MovieWindow = MovieWindow(this, uri, title)

    override fun openCinemaPicker() = runOnUiThread { videoPicker.launch(arrayOf("video/*")) }

    override fun canConnectShell(): Boolean = ShellClient.canConnect(this)

    override fun playClick() {
        runOnUiThread {
            runCatching {
                val vib = if (Build.VERSION.SDK_INT >= 31) {
                    getSystemService(VibratorManager::class.java)?.defaultVibrator
                } else {
                    @Suppress("DEPRECATION")
                    getSystemService(Vibrator::class.java)
                }
                if (vib != null && vib.hasVibrator()) {
                    if (Build.VERSION.SDK_INT >= 29) {
                        vib.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
                    } else {
                        @Suppress("DEPRECATION")
                        vib.vibrate(VibrationEffect.createOneShot(18L, 100))
                    }
                } else {
                    view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                }
            }.onFailure {
                runCatching { view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            }
            runCatching { audio.playSoundEffect(AudioManager.FX_KEY_CLICK) }
        }
    }

    private fun watchWindows() {
        val s = scene ?: return
        val open = CompletableFuture<List<AppWindow>>()
        view.queueEvent { open.complete(s.openWindows()) }
        val windows = runCatching { open.get(500, TimeUnit.MILLISECONDS) }.getOrNull() ?: return
        for (w in windows) {
            if (w.displayId < 0) continue
            when (shell.call { it.hasContent(w.displayId) }) {
                1 -> w.hadContent = true
                -1 -> w.hadContent = true
                0 -> {
                    val failed = !w.hadContent
                    if (failed && SystemClock.uptimeMillis() - w.launchedAt < 8000) continue
                    post { it.close(w); if (failed) it.toast("${w.app.label} didn't open in a window") }
                }
            }
        }
    }

    override fun launchOnPhone(component: String) = runOnUiThread {
        runCatching {
            startActivity(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    .setComponent(ComponentName.unflattenFromString(component))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }.onFailure { post { it.toast("Couldn't open the app") } }
    }

    private var flashlight = false

    override fun setFlashlight(enabled: Boolean) = runOnUiThread {
        if (!started || level >= ThermalGuard.Level.HOT || !cameraAllowed()) {
            flashlightResult(false, "Camera unavailable for flashlight")
            return@runOnUiThread
        }
        flashlight = enabled
        applyCamera()
        if (!enabled && !room.active && !camera.hasCamera) flashlightResult(false, null)
    }

    private fun flashlightResult(enabled: Boolean, error: String?) {
        flashlight = enabled
        post { it.updateFlashlight(enabled, error) }
        if (error != null && !enabled) applyCamera()
    }

    private fun applyRoomFlashlight() {
        if (room.setFlashlight(flashlight)) {
            flashlightResult(flashlight, null)
        } else {
            flashlightResult(!flashlight, "Couldn't switch the flashlight")
        }
    }

    override fun settingsChanged() {
        stereo = prefs.stereo
        lensDirty = true
        runOnUiThread {
            applyOrientation()
            applyCamera()
        }
    }

    override fun reconnect() = runOnUiThread(shell::bind)

    override fun rescan() {
        room.rescan()
        scene?.startScan()
    }

    override fun saveRoom(text: String) {
        runCatching {
            io.execute {
                runCatching { File(filesDir, Room.MAP_FILE).writeText(text) }
                    .onFailure { Log.w("VYRA", "could not save room", it) }
            }
        }
    }

    override fun setHolding(holding: Boolean) {
        pinchDetector.holding = holding
    }

    override fun syncWorldAudio(kind: Int, level: Float, muted: Boolean) {
        worldAudio.setWorld(kind, level, muted)
    }

    override fun recenter() {
        if (!room.active && prefs.environment != Environment.CAMERA) { head.recenter(); visual.reset() }
        else head.resetStabilizer()
        lookYaw = 0f; lookPitch = 0f
        scene?.recentered()
    }

    override fun volume(step: Int): String {
        if (step != 0) audio.adjustStreamVolume(
            AudioManager.STREAM_MUSIC, if (step > 0) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER, 0,
        )
        return "${audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)}%"
    }

    override fun exit() = runOnUiThread(::finish)
    override fun onGl(block: () -> Unit) { view.queueEvent(block) }

    // ---------------------------------------------------------------- Input

    private var touching = false
    private var hovering = false
    private var looking = false
    private var touchX = 0f
    private var touchY = 0f
    private var lookYaw = 0f
    private var lookPitch = 0f

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val action = e.actionMasked; val x = e.x; val y = e.y
        post { s ->
            if (action == MotionEvent.ACTION_CANCEL) {
                touching = false; hovering = false; looking = false; s.cancelInput(); return@post
            }
            if (action == MotionEvent.ACTION_DOWN) s.cancelInput(handOnly = true)
            if (stereo) {
                if (action == MotionEvent.ACTION_DOWN) s.press()
                else if (action == MotionEvent.ACTION_UP) s.release()
                return@post
            }
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    touching = true; touchX = x; touchY = y
                    aim(s); looking = !s.press()
                }
                MotionEvent.ACTION_MOVE -> {
                    if (looking && !room.active && prefs.environment != Environment.CAMERA) {
                        val (vx, vy) = CameraMath.monoViewHalfTan(width, height)
                        val fovX = (2.0 * atan(vx.toDouble()) * 180.0 / PI).toFloat()
                        val fovY = (2.0 * atan(vy.toDouble()) * 180.0 / PI).toFloat()
                        val dyaw = (x - touchX) * fovX / max(1, width)
                        if (head.available) head.correctYaw((dyaw * PI / 180.0).toFloat())
                        else {
                            lookYaw += dyaw
                            lookPitch = (lookPitch + (y - touchY) * fovY / max(1, height)).coerceIn(-80f, 80f)
                        }
                    } else {
                        touchX = x; touchY = y
                        aim(s)
                    }
                    touchX = x; touchY = y
                }
                MotionEvent.ACTION_UP -> {
                    touchX = x; touchY = y
                    aim(s); s.finishTouch(); touching = false; hovering = false; looking = false
                }
            }
        }
        return true
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (!stereo && (e.actionMasked == MotionEvent.ACTION_HOVER_ENTER ||
                e.actionMasked == MotionEvent.ACTION_HOVER_MOVE || e.actionMasked == MotionEvent.ACTION_HOVER_EXIT)) {
            val active = e.actionMasked != MotionEvent.ACTION_HOVER_EXIT
            val x = e.x; val y = e.y
            post {
                hovering = active
                if (!touching) { touchX = x; touchY = y }
            }
            return true
        }
        if (e.actionMasked != MotionEvent.ACTION_SCROLL) return super.onGenericMotionEvent(e)
        val h = e.getAxisValue(MotionEvent.AXIS_HSCROLL)
        val v = e.getAxisValue(MotionEvent.AXIS_VSCROLL)
        post { it.onScroll(h, v) }
        return true
    }

    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val down = e.action == KeyEvent.ACTION_DOWN
        val gamepad = e.isFromSource(InputDevice.SOURCE_GAMEPAD)
        when (e.keyCode) {
            KeyEvent.KEYCODE_VOICE_ASSIST, KeyEvent.KEYCODE_BUTTON_X -> {
                if (!voice.active && !voice.available) return super.dispatchKeyEvent(e)
                if (down && e.repeatCount == 0) {
                    if (voice.listening) stopVoice() else startVoice(false)
                }
            }
            KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (!stereo && e.keyCode == KeyEvent.KEYCODE_VOLUME_UP) return super.dispatchKeyEvent(e)
                if (e.repeatCount == 0) post { if (down) it.press() else it.release() }
            }
            KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_BUTTON_START, KeyEvent.KEYCODE_BUTTON_Y -> {
                if (!stereo && e.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) return super.dispatchKeyEvent(e)
                if (down && e.repeatCount == 0) post { it.onHome() }
            }
            KeyEvent.KEYCODE_BUTTON_B -> if (down && e.repeatCount == 0) {
                if (voice.active) voice.stop("Voice off") else post { it.onBack() }
            }
            KeyEvent.KEYCODE_BACK -> return super.dispatchKeyEvent(e)
            else -> {
                if (gamepad || e.isSystem) return super.dispatchKeyEvent(e)
                val action = e.action; val code = e.keyCode; val meta = e.metaState
                post { it.onKey(action, code, meta) }
            }
        }
        return true
    }

    // ---------------------------------------------------------------- Rendering

    private var width = 1
    private var height = 1
    private var lastFrame = 0L
    private lateinit var lens: LensGeometry
    private lateinit var lensProgram: Program
    private var lensMesh = 0
    private var eyes: Target? = null
    private val headM = FloatArray(16)
    private val headRaw = FloatArray(16)
    private val camCapturePose = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
    private val arRawPos = FloatArray(3)
    private val view4 = FloatArray(16)
    private val shift = FloatArray(16)
    private val eyeView = FloatArray(16)
    private val proj = FloatArray(16)
    private val viewProj = FloatArray(16)
    private val tans = FloatArray(4)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        // A lost EGL context invalidates texture handles, even if the Activity survived.
        if (scene != null) {
            scene?.cancelInput()
            scene?.closeAll()
            room.resetTexture()
            eyes = null; lensMesh = 0; lensDirty = true; lastSequence = -1L
            apps = emptyList()
            io.execute {
                apps = AppRepository.load(this)
                post { it.setApps(apps) }
            }
        }
        lensProgram = Program(Shaders.LENS_V, Shaders.LENS_F)
        scene = Scene(this, prefs, shell, thermal, room, this).also { if (apps.isNotEmpty()) it.setApps(apps) }
        runOnUiThread {
            // A recreated scene cannot retain a capture target or the old mic indicator.
            voice.sceneChanged()
            applyCamera()
        }
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        width = w; height = h; lensDirty = true
        scene?.centerLauncher()
        scene?.environment?.resetReadback()
        Log.i("VYRA", "viewport ${w}x$h rotation=$rotation stereo=$stereo")
    }

    override fun onDrawFrame(gl: GL10?) {
        val s = scene ?: return
        val now = System.nanoTime()
        val frameTime = if (lastFrame == 0L) 0f else (now - lastFrame) * 1e-9f
        val dt = frameTime.coerceIn(0.001f, 0.05f)
        lastFrame = now
        if (statSince == 0L) statSince = now
        statFrames++; statWorst = max(statWorst, frameTime)
        val elapsed = now - statSince
        if (elapsed >= 1_000_000_000L) {
            fun rate(count: Long) = (count * 1_000_000_000L / elapsed).toInt()
            fps = rate(statFrames.toLong())
            handRate = rate(camera.detectedCount - previousDetections)
            inferenceRate = rate(camera.inferenceCount - previousInferences)
            previousDetections = camera.detectedCount
            previousInferences = camera.inferenceCount
            Log.i("VYRA", "frame=$fps worst=${(statWorst * 1000).toInt()}ms heat=$level hands=$handRate/$inferenceRate delegate=${camera.activeDelegate}")
            statFrames = 0; statWorst = 0f; statSince = now
        }
        camera.warm = level >= ThermalGuard.Level.WARM
        camera.expireHands()
        val env = s.environment
        env.camFlip = prefs.cameraFlip180
        env.camMirror = prefs.cameraMirror
        val pass = prefs.environment == Environment.CAMERA || s.tutorial.active
        val useCamera = !room.active && pass && level < ThermalGuard.Level.HOT
        if (lastPass != useCamera) {
            if (lastPass) visual.reset()
            lastSequence = -1L
        }
        lastPass = useCamera
        val rot = rotation
        val stabilize = prefs.stickyWorld && !stereo
        val smoothCamera = stabilize && !room.active
        if (head.available) head.read(headM, rot, stabilize = smoothCamera)
        else {
            Matrix.setRotateM(headM, 0, lookYaw, 0f, 1f, 0f)
            Matrix.rotateM(headM, 0, lookPitch, 1f, 0f, 0f)
        }
        motion = max(head.turnRate, motion - dt * 2.5f)
        if (started && room.active && room.stalledFor > STALL_MS) recoverRoom(s)
        var hasCamPose = false
        if (room.active) {
            try {
                val arWidth = if (stereo) 1280 else width
                val arHeight = if (stereo) 960 else height
                room.update(head, headM, dt, rot, arWidth, arHeight)
                if (room.hasPose) {
                    room.displayRotation.copyInto(camCapturePose)
                    room.position.copyInto(arRawPos)
                    head.stabilizeArPose(camCapturePose, arRawPos, dt, stabilize, headM, position)
                    hasCamPose = stabilize
                }
                if (room.hasImage) {
                    geometry.projection(room.projection, arWidth.toFloat() / max(1, arHeight))
                    if (room.newFrame) env.paintRoom(room, if (room.fresh) motion else 99f, geometry.bounds, stereo)
                    if (prefs.hands) {
                        val side = if (arHeight > arWidth * 1.5f) maxOf(camera.detectSide, 800) else camera.detectSide
                        val (hw, hh) = CameraMath.handBufferSize(arWidth, arHeight, side)
                        var taken = false
                        var filled = false
                        try {
                            filled = env.takeHands(hw, hh) { camera.handBuffer(hw, hh).also { taken = it != null } }
                        } finally {
                            if (taken) camera.submitBuffer(hw, hh, geometry.bounds, filled)
                        }
                        if (room.newFrame && camera.wantsHands()) env.startHands(hw, hh)
                    }
                }
            } catch (e: Exception) {
                Log.e("VYRA", "AR tracking stopped", e)
                fallback(s)
            }
        } else if (useCamera) {
            synchronized(camera.lock) {
                camera.frame?.let { bmp ->
                    if (camera.frameSequence != lastSequence) {
                        lastSequence = camera.frameSequence
                        captureNs = camera.frameTimestampNs
                        env.camTanX = camera.tanX; env.camTanY = camera.tanY
                        env.uploadCamera(bmp)
                        if (head.available) {
                            head.readRawAt(captureNs, rot, headRaw)
                            if (!stabilize) headRaw.copyInto(headM)
                        }
                        visual.offer(bmp, env.camTanX, env.camTanY, headRaw.takeIf { head.available },
                            s.handBox(env.camTanX, env.camTanY))
                    } else if (head.available && !stabilize) head.read(headM, rot, captureNs, stabilize = false)
                }
            }
            if (head.available && stabilize) {
                hasCamPose = captureNs > 0L && head.readRawAt(captureNs, rot, camCapturePose)
            }
            visual.apply(headM, dt)
        }
        if (hasCamPose && pass && head.available) HeadTracker.cameraReprojMatrix(camCapturePose, headM, env.camReproj)
        else env.resetReprojection()
        if (!room.active) visual.position.copyInto(position)
        if (!pass || (room.active && !room.hasImage)) {
            val (vx, vy) = CameraMath.monoViewHalfTan(width, height)
            geometry.symmetric(vx, vy)
        } else if (!room.active) geometry.camera(width, height, env.camTanX, env.camTanY)
        if (now - lastBadgeAt > 500_000_000L) {
            lastBadgeAt = now
            val mode = when {
                level >= ThermalGuard.Level.HOT -> "Camera paused"
                room.active && room.tracked -> "ARCore"
                room.active -> "Finding position"
                !pass -> "Virtual"
                visual.tracking -> "Visual estimate"
                head.available -> "Rotation only"
                else -> "Looking for detail"
            }
            if (mode != badgeMode) { badgeMode = mode; badgeSince = now }
            val badge = if (prefs.diagnostics) {
                val gap = pinchDetector.lastGap
                val pinch = if (gap < 0) "–" else "${(gap * 100).toInt()}%"
                "$mode · $fps fps · hand $handRate/$inferenceRate · ${camera.inferenceMs} ms · gap $pinch"
            } else ""
            runOnUiThread {
                for ((index, label) in badges.withIndex()) {
                    label.visibility = if (badge.isNotEmpty() && (stereo || index == 0)) View.VISIBLE else View.GONE
                    if (label.text != badge) label.text = badge
                }
            }
        }
        if (stereo && lensDirty) rebuildLens()
        s.fitControls(geometry, if (stereo) lens else null, !head.available || head.hasSample, room.active && room.hasPose)
        s.setHead(position)
        if (stereo) s.setRay(-headM[8], -headM[9], -headM[10], true)
        else aim(s)
        s.pointWithHand(headM, dt, stereo, touching || hovering)
        s.updateLightState(camera.ambientLuma, (room.active || useCamera) && level < ThermalGuard.Level.HOT, flashlight)
        s.voiceInputLevel = voice.inputLevel
        s.update(dt)
        if (stereo) drawStereo(s) else drawMono(s)
        recordDemo(s, dt)
    }

    private fun recoverRoom(s: Scene) {
        val now = SystemClock.uptimeMillis()
        while (roomRestarts.isNotEmpty() && now - roomRestarts.first() > 60_000) roomRestarts.removeFirst()
        roomRestarts.addLast(now)
        room.pause()
        s.environment.resetReadback()
        camera.invalidateFrames()
        if (roomRestarts.size < 3 && room.resume()) {
            runOnUiThread { if (started && room.active) applyRoomFlashlight() }
            return
        }
        fallback(s)
    }

    private fun fallback(s: Scene) {
        room.pause()
        room.releaseAllAnchors()
        s.environment.dropRoom()
        s.cancelScan("Room tracking interrupted. Using camera tracking.")
        runOnUiThread { arUnavailable = true; applyCamera() }
    }

    private fun aim(s: Scene) {
        val active = touching || hovering
        val x = if (active) geometry.x(touchX / max(1, width)) else 0f
        val y = if (active) geometry.y(touchY / max(1, height)) else 0f
        val n = hypot(hypot(x, y), 1f)
        fun axis(i: Int) = (headM[i] * x + headM[4 + i] * y - headM[8 + i]) / n
        s.setRay(axis(0), axis(1), axis(2), active)
    }

    private fun drawMono(s: Scene) {
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, width, height)
        drawEye(s, geometry.left, geometry.bottom, geometry.right, geometry.top, 0f)
    }

    private fun drawStereo(s: Scene) {
        val target = eyes ?: return
        val half = prefs.ipdMm / 2000f
        target.bind()
        val w = target.width / 2
        for (eye in 0..1) {
            glViewport(eye * w, 0, w, target.height)
            if (eye == 0) drawEye(s, -lens.outer, -lens.vertical, lens.inner, lens.vertical, -half, eyeIndex = 0)
            else drawEye(s, -lens.inner, -lens.vertical, lens.outer, lens.vertical, half, eyeIndex = 1)
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, width, height)
        glDisable(GL_BLEND)
        glClearColor(0f, 0f, 0f, 1f)
        glClear(GL_COLOR_BUFFER_BIT)
        lensProgram.use()
        Gl.bind(0, target.tex)
        glUniform1i(lensProgram["uTex"], 0)
        glBindBuffer(GL_ARRAY_BUFFER, lensMesh)
        glEnableVertexAttribArray(0)
        glEnableVertexAttribArray(1)
        glVertexAttribPointer(0, 2, GL_FLOAT, false, 20, 0)
        glVertexAttribPointer(1, 3, GL_FLOAT, false, 20, 8)
        glDrawArrays(GL_TRIANGLES, 0, MESH * MESH * 6 * 2)
        glDisableVertexAttribArray(1)
    }

    private fun drawEye(s: Scene, l: Float, b: Float, r: Float, t: Float, eyeX: Float, head: FloatArray = headM, eyeIndex: Int = 0) {
        tans[0] = l; tans[1] = b; tans[2] = r; tans[3] = t
        Matrix.frustumM(proj, 0, l * NEAR, r * NEAR, b * NEAR, t * NEAR, NEAR, 50f)
        Matrix.transposeM(view4, 0, head, 0)
        Matrix.translateM(view4, 0, -position[0], -position[1], -position[2])
        Matrix.setIdentityM(shift, 0)
        shift[12] = -eyeX
        Matrix.multiplyMM(eyeView, 0, shift, 0, view4, 0)
        Matrix.multiplyMM(viewProj, 0, proj, 0, eyeView, 0)
        s.draw(head, viewProj, tans, eyeIndex)
    }

    // ---------------------------------------------------------------- Demo video

    private var recorder: DemoRecorder? = null
    private var demoFailed = false
    private var demoLast = 0L
    private var demoHeadReady = false
    private val demoHead = FloatArray(16)

    private fun recordDemo(s: Scene, dt: Float) {
        if (!prefs.demo || !started) return stopDemo()
        if (recorder == null && !demoFailed) {
            recorder = DemoRecorder.start(this)
            if (recorder == null) { demoFailed = true; s.toast("Demo recording unavailable on this device") }
            demoHeadReady = false
        }
        val r = recorder ?: return
        smoothDemoHead(dt)
        val now = System.nanoTime()
        if (now - demoLast < 1_000_000_000L / DemoRecorder.FPS - 3_000_000L) return
        demoLast = now
        val ok = r.frame(now) {
            glBindFramebuffer(GL_FRAMEBUFFER, 0)
            glViewport(0, 0, DemoRecorder.WIDTH, DemoRecorder.HEIGHT)
            drawEye(s, -DEMO_TAN_X, -DEMO_TAN_Y, DEMO_TAN_X, DEMO_TAN_Y, 0f, demoHead)
        }
        if (!ok) { stopDemo(); demoFailed = true }
    }

    private fun stopDemo() {
        val r = recorder ?: return
        recorder = null
        r.stop()
    }

    private fun smoothDemoHead(dt: Float) {
        if (!demoHeadReady) { headM.copyInto(demoHead); demoHeadReady = true; return }
        val k = 1f - exp(-dt * 7f)
        for (i in 4..6) demoHead[i] += (headM[i] - demoHead[i]) * k
        for (i in 8..10) demoHead[i] += (headM[i] - demoHead[i]) * k
        fun norm(o: Int) {
            val n = sqrt(demoHead[o] * demoHead[o] + demoHead[o + 1] * demoHead[o + 1] + demoHead[o + 2] * demoHead[o + 2]).coerceAtLeast(1e-6f)
            for (i in o..o + 2) demoHead[i] /= n
        }
        norm(8)
        val y0 = demoHead[4]; val y1 = demoHead[5]; val y2 = demoHead[6]
        val z0 = demoHead[8]; val z1 = demoHead[9]; val z2 = demoHead[10]
        demoHead[0] = y1 * z2 - y2 * z1; demoHead[1] = y2 * z0 - y0 * z2; demoHead[2] = y0 * z1 - y1 * z0
        norm(0)
        demoHead[4] = z1 * demoHead[2] - z2 * demoHead[1]
        demoHead[5] = z2 * demoHead[0] - z0 * demoHead[2]
        demoHead[6] = z0 * demoHead[1] - z1 * demoHead[0]
        demoHead[3] = 0f; demoHead[7] = 0f; demoHead[11] = 0f
        demoHead[12] = 0f; demoHead[13] = 0f; demoHead[14] = 0f; demoHead[15] = 1f
    }

    private fun rebuildLens() {
        lensDirty = false
        val metrics = resources.displayMetrics
        val w = width / metrics.xdpi * 0.0254f
        val h = height / metrics.ydpi * 0.0254f
        lens = LensGeometry(w, h, prefs.ipdMm / 1000f, prefs.lensMm / 1000f, prefs.distortion / 100f)

        val data = FloatArray(MESH * MESH * 6 * 2 * 5)
        val uv = FloatArray(2)
        var n = 0
        for (eye in 0..1) for (j in 0 until MESH) for (i in 0 until MESH)
            for ((di, dj) in CORNERS) {
                val u = (i + di) / MESH.toFloat()
                val v = (j + dj) / MESH.toFloat()
                lens.leftEyeUv(u, v, uv)
                data[n++] = if (eye == 0) u - 1f else 1f - u
                data[n++] = v * 2f - 1f
                data[n++] = if (eye == 0) uv[0] else 1f - uv[0]
                data[n++] = uv[1]
                data[n++] = eye.toFloat()
            }
        if (lensMesh != 0) glDeleteBuffers(1, intArrayOf(lensMesh), 0)
        lensMesh = Gl.buffer(data)

        val density = prefs.lensMm / 1000f * metrics.xdpi / 0.0254f * MAX_QUALITY
        val ew = max(64, ((lens.outer + lens.inner) * density).toInt())
        val eh = max(64, (lens.vertical * 2 * density).toInt())
        if (eyes?.width != ew * 2 || eyes?.height != eh) {
            eyes?.release()
            eyes = Target(ew * 2, eh)
        }
    }

    private companion object {
        const val NEAR = 0.05f
        const val MESH = 32
        const val STALL_MS = 1500L
        const val DEMO_TAN_X = 0.7002f
        const val DEMO_TAN_Y = 0.3939f
        const val MAX_QUALITY = 1.4f
        val CORNERS = listOf(0 to 0, 1 to 0, 0 to 1, 0 to 1, 1 to 0, 1 to 1)
    }
}

private object RecordableConfigChooser : GLSurfaceView.EGLConfigChooser {
    private const val RECORDABLE = 0x3142
    private const val ES3 = 0x40

    override fun chooseConfig(egl: EGL10, display: EGLDisplay): EGLConfig {
        fun pick(recordable: Boolean): EGLConfig? {
            val attrs = mutableListOf(
                EGL10.EGL_RED_SIZE, 8,
                EGL10.EGL_GREEN_SIZE, 8,
                EGL10.EGL_BLUE_SIZE, 8,
                EGL10.EGL_ALPHA_SIZE, 8,
                EGL10.EGL_DEPTH_SIZE, 0,
                EGL10.EGL_RENDERABLE_TYPE, ES3,
            )
            if (recordable) attrs += listOf(RECORDABLE, 1)
            attrs += EGL10.EGL_NONE
            val configs = arrayOfNulls<EGLConfig>(16)
            val count = IntArray(1)
            if (!egl.eglChooseConfig(display, attrs.toIntArray(), configs, configs.size, count) || count[0] == 0) return null
            val value = IntArray(1)
            fun size(c: EGLConfig, a: Int) = if (egl.eglGetConfigAttrib(display, c, a, value)) value[0] else -1
            return configs.take(count[0]).filterNotNull().firstOrNull { c ->
                size(c, EGL10.EGL_RED_SIZE) == 8 && size(c, EGL10.EGL_ALPHA_SIZE) == 8 && size(c, EGL10.EGL_DEPTH_SIZE) == 0
            } ?: configs[0]
        }
        return pick(true) ?: pick(false) ?: error("no suitable EGL config")
    }
}
