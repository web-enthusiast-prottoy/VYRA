package dev.airdesk.vr

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.util.Size
import android.view.Surface
import androidx.activity.ComponentActivity
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import com.google.mediapipe.framework.image.BitmapImageBuilder
import com.google.mediapipe.framework.image.MPImage
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import com.google.mediapipe.tasks.vision.core.RunningMode
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarker
import com.google.mediapipe.tasks.vision.handlandmarker.HandLandmarkerResult
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * Rear camera passthrough + MediaPipe hand tracking via CameraX RGBA_8888 (Loomis-aligned pipeline).
 * Applies orientation transforms and aspect-preserving scaling before MediaPipe so hands stay upright
 * and unstretched in both landscape and portrait.
 */
class CameraFeed(
    private val activity: ComponentActivity,
    private val pinch: PinchDetector,
    private val onFrame: () -> Unit,
    private val onError: (String) -> Unit,
    private val onFlashlight: (Boolean, String?) -> Unit = { _, _ -> },
    private val onJoints: ((FloatArray) -> Unit)? = null,
) {
    private val busy = AtomicBoolean()
    private val analyzerWorker = Executors.newSingleThreadExecutor()
    private val worker = Executors.newSingleThreadExecutor()
    private var provider: ProcessCameraProvider? = null
    @Volatile private var boundCamera: Camera? = null
    @Volatile private var boundForPassthrough = false
    val hasCamera get() = boundCamera != null
    @Volatile private var passthrough = false
    @Volatile private var hands = false
    @Volatile private var analysis: ImageAnalysis? = null

    @Volatile var flip180 = false
    @Volatile var mirror = false
    @Volatile var wideCamera = false
        private set
    @Volatile var landscapeMono = false
        private set
    @Volatile private var activeZoom = 1f
    @Volatile private var minZoom = 1f

    /** Raw physical FOV half-tangents matching the current camera frame aspect & zoom ratio. */
    @Volatile var tanX = CameraMath.DEFAULT_TAN_X
        private set
    @Volatile var tanY = CameraMath.DEFAULT_TAN_Y
        private set

    @Volatile var frameSequence = 0L
        private set
    @Volatile var frameTimestampNs = 0L
        private set
    @Volatile var inferenceMs = 0L
        private set
    @Volatile var inferenceCount = 0L
        private set
    @Volatile var detectedCount = 0L
        private set
    @Volatile var droppedCount = 0L
        private set
    @Volatile private var generation = 0L
    @Volatile private var closed = false
    private var spare: Bitmap? = null
    private var rgba: Bitmap? = null

    @Volatile var activeDelegate = "pending"
        private set

    val lock = Any()
    var frame: Bitmap? = null
        private set

    // MediaPipe runs exclusively on worker. The input bitmap is handed over via busy.
    private var landmarker: HandLandmarker? = null
    private var detectBitmap: Bitmap? = null
    @Volatile private var lastDetect = 0L
    private var lastTs = 0L
    @Volatile private var lastHand = 0L
    // Software GLES emulators can spend seconds compiling the GPU graph.
    private var cpuOnly = Build.HARDWARE in setOf("ranchu", "goldfish") || Build.MODEL.contains("sdk_gphone")
    private var slowGpuFrames = 0
    private var gpuZeroDetections = 0
    @Volatile var warm = false
    @Volatile private var reduced = false
    private var pressure = 0
    val detectSide get() = if (warm || reduced) 448 else 640
    @Volatile private var retryAfter = 0L
    private var statFrames = 0
    private var statHands = 0
    private var statSince = 0L
    private var statMinGap = Float.POSITIVE_INFINITY
    private var statMaxGap = 0f
    @Volatile var lastPalm = 0f
    @Volatile var ambientLuma = 1f
        private set
    @Volatile private var lastLumaAt = 0L
    @Volatile private var lastFrameAspect = 4f / 3f
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)

    init {
        refreshFov(4f / 3f)
    }

    fun setWideCamera(enabled: Boolean, landscape: Boolean = landscapeMono) {
        if (wideCamera == enabled && landscapeMono == landscape) return
        wideCamera = enabled
        landscapeMono = landscape
        applyZoom()
    }

    private fun applyZoom() {
        val cam = boundCamera ?: return
        val zState = cam.cameraInfo.zoomState.value
        minZoom = zState?.minZoomRatio ?: 1f
        val maxZoom = zState?.maxZoomRatio ?: 1f
        val clamped = CameraMath.preferredCameraZoom(wideCamera, landscapeMono, minZoom, maxZoom)
        runCatching { cam.cameraControl.setZoomRatio(clamped) }
        activeZoom = clamped
        refreshFov(lastFrameAspect)
        Log.i("VYRA", "camera zoom=$clamped (min=$minZoom max=$maxZoom wide=$wideCamera landscape=$landscapeMono)")
    }

    @androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
    private fun refreshFov(targetAspect: Float) {
        runCatching {
            val mgr = activity.getSystemService(CameraManager::class.java)
            val backIds = mgr.cameraIdList.filter {
                mgr.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
            }
            val id = boundCamera?.let { Camera2CameraInfo.from(it.cameraInfo).cameraId }
                ?: backIds.firstOrNull() ?: return
            val c = mgr.getCameraCharacteristics(id)
            val size = c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE) ?: return
            val focals = c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS) ?: return
            if (focals.isEmpty() || focals[0] <= 0f) return
            var sensorW = size.width
            var sensorH = size.height
            val pixelArr = c.get(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)
            val activeArr = c.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            if (pixelArr != null && activeArr != null && pixelArr.width > 0 && pixelArr.height > 0) {
                sensorW *= activeArr.width().toFloat() / pixelArr.width.toFloat()
                sensorH *= activeArr.height().toFloat() / pixelArr.height.toFloat()
            }
            val (tx, ty) = CameraMath.computeCamTan(sensorW, sensorH, focals[0], targetAspect, activeZoom)
            tanX = tx
            tanY = ty
            Log.i("VYRA", "camera FOV: id=$id sensor=${"%.2f".format(sensorW)}x${"%.2f".format(sensorH)}mm f=${focals[0]}mm zoom=$activeZoom aspect=${"%.2f".format(targetAspect)} tan=(${"%.3f".format(tx)},${"%.3f".format(ty)})")
        }.onFailure { Log.w("VYRA", "FOV query failed, using defaults", it) }
    }

    private var flashlight = false
    private var flashRequest = 0

    private fun applyFlashlight(camera: Camera, enabled: Boolean) {
        val request = ++flashRequest
        if (!camera.cameraInfo.hasFlashUnit()) {
            onFlashlight(false, "This camera has no flashlight")
            return
        }
        val result = camera.cameraControl.enableTorch(enabled)
        result.addListener({
            if (request != flashRequest || camera !== boundCamera) return@addListener
            val success = runCatching { result.get() }.isSuccess
            onFlashlight(if (success) enabled else !enabled, if (success) null else "Couldn't switch the flashlight")
        }, activity.mainExecutor)
    }

    fun configure(passthrough: Boolean, hands: Boolean, torch: Boolean = false) {
        if (closed) return
        val torchChanged = torch != flashlight
        val passChanged = passthrough != this.passthrough
        val handsChanged = hands != this.hands
        val wasNeeded = this.passthrough || this.hands || flashlight
        flashlight = torch
        val needed = passthrough || hands || torch
        if (!passChanged && !handsChanged && wasNeeded == needed) {
            if (torchChanged) boundCamera?.let { applyFlashlight(it, torch) }
            return
        }
        flashRequest++
        this.passthrough = passthrough
        this.hands = hands
        if (!hands) invalidateFrames()
        if (!needed) {
            analysis?.clearAnalyzer()
            analysis = null
            boundCamera = null
            boundForPassthrough = false
            provider?.unbindAll()
            return
        }
        // Keep the existing analyzer alive when toggling between worlds at the same camera resolution.
        // Only rebind when switching resolution (or when no camera is currently bound).
        val active = boundCamera
        if (active != null && analysis != null && boundForPassthrough == passthrough) {
            if (torchChanged) applyFlashlight(active, torch)
            return
        }
        val future = ProcessCameraProvider.getInstance(activity)
        future.addListener({
            if (closed || (!this.passthrough && !this.hands && !flashlight)) return@addListener
            // Skip duplicate binds if an earlier listener already bound for the current passthrough mode.
            if (boundCamera != null && analysis != null && boundForPassthrough == this.passthrough) return@addListener
            try {
                provider = future.get()
                bind()
            } catch (e: Exception) {
                Log.e("VYRA", "camera open failed", e)
                if (flashlight) onFlashlight(false, "Couldn't start the flashlight")
                else onError("Couldn't open the camera")
            }
        }, activity.mainExecutor)
    }

    fun onRotation(rotation: Int) {
        invalidateFrames()
        analysis?.targetRotation = rotation
    }

    fun expireHands(nowMs: Long = SystemClock.uptimeMillis()) = pinch.expire(nowMs)

    fun invalidateFrames() = synchronized(pinch) {
        generation++
        pinch.reset()
    }

    fun close() {
        if (closed) return
        closed = true
        invalidateFrames()
        analysis?.clearAnalyzer()
        boundCamera = null
        provider?.unbindAll()
        // The analyzer may still be writing to the input bitmap. Drain it before recycling.
        analyzerWorker.execute {
            worker.execute {
                runCatching { landmarker?.close() }
                landmarker = null
            }
            worker.shutdown()
        }
        analyzerWorker.shutdown()
    }

    private fun bind() {
        val p = provider ?: return
        val wantPass = passthrough
        val wantHands = hands
        analysis?.clearAnalyzer()
        analysis = null
        p.unbindAll()
        boundCamera = null
        boundForPassthrough = false
        if (!wantPass && !wantHands && !flashlight) return
        val size = if (wantPass) Size(1280, 960) else Size(640, 480)
        val analyzer = ImageAnalysis.Builder()
            .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
            .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(size, ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER),
                    ).build(),
            )
            .setTargetRotation(displayRotation(activity))
            .build()
        this.analysis = analyzer
        analyzer.setAnalyzer(analyzerWorker) { image ->
            image.use {
                val epoch = generation
                if (closed || analysis !== analyzer) return@use
                val livePass = passthrough
                val liveHands = hands
                if (!livePass && !(liveHands && due())) return@use
                val bmp = store(it, epoch) ?: return@use
                if (livePass) onFrame()
                if (liveHands && due()) {
                    val tx = tanX
                    val ty = tanY
                    if (!busy.compareAndSet(false, true)) {
                        droppedCount++
                        return@use
                    }
                    // Copy only the reduced hand input while this analyzer owns the source.
                    // Inference never holds the preview lock or an ImageProxy.
                    try {
                        val (w, h) = CameraMath.handBufferSize(bmp.width, bmp.height, detectSide)
                        val target = inputBitmap(w, h)
                        val matrix = Matrix().apply {
                            postScale(w.toFloat() / bmp.width, h.toFloat() / bmp.height)
                            if (flip180) postRotate(180f, w / 2f, h / 2f)
                            if (mirror) postScale(-1f, 1f, w / 2f, h / 2f)
                        }
                        Canvas(target).drawBitmap(bmp, matrix, paint)
                        enqueue(epoch) {
                            detect(target, epoch) { x, y, out, i ->
                                CameraMath.displayToViewTangent(x, y, tx, ty, out, i)
                            }
                        }
                    } catch (e: Exception) {
                        busy.set(false)
                        Log.w("VYRA", "hand input failed", e)
                    }
                }
            }
        }
        try {
            val camera = p.bindToLifecycle(activity, CameraSelector.DEFAULT_BACK_CAMERA, analyzer)
            boundCamera = camera
            boundForPassthrough = wantPass
            applyZoom()
            if (flashlight) applyFlashlight(camera, true)
        } catch (e: Exception) {
            boundCamera = null
            boundForPassthrough = false
            Log.e("VYRA", "camera bind failed", e)
            if (flashlight) onFlashlight(false, "Couldn't start the flashlight")
            else onError("Couldn't start camera stream")
        }
    }

    private fun refreshAspectFromFrame(bmp: Bitmap) {
        if (bmp.width <= 0 || bmp.height <= 0) return
        val a = bmp.width.toFloat() / bmp.height.toFloat()
        val zoom = boundCamera?.cameraInfo?.zoomState?.value?.zoomRatio ?: activeZoom
        if (abs(a - lastFrameAspect) > 0.001f || abs(activeZoom - zoom) > 0.001f) {
            activeZoom = zoom
            lastFrameAspect = a
            refreshFov(a)
        }
    }

    private fun store(image: ImageProxy, epoch: Long): Bitmap? {
        // CameraX produces packed RGBA on most phones. Retain scratch storage and delegate
        // uncommon padded layouts to CameraX instead of allocating a bitmap on every frame.
        val plane = image.planes.first()
        val source = if (plane.pixelStride == 4 && plane.rowStride == image.width * 4) {
            val bitmap = rgba?.takeIf { it.width == image.width && it.height == image.height }
                ?: Bitmap.createBitmap(image.width, image.height, Bitmap.Config.ARGB_8888).also { rgba = it }
            val buf = plane.buffer
            buf.rewind()
            bitmap.copyPixelsFromBuffer(buf)
            bitmap
        } else image.toBitmap()
        val rotation = image.imageInfo.rotationDegrees
        val sideways = rotation % 180 != 0
        val w = if (sideways) source.height else source.width
        val h = if (sideways) source.width else source.height
        val target = spare?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val m = Matrix().apply {
            postTranslate(-source.width / 2f, -source.height / 2f)
            postRotate(rotation.toFloat())
            postTranslate(w / 2f, h / 2f)
        }
        Canvas(target).drawBitmap(source, m, null)
        if (source !== rgba) source.recycle()
        sampleLuma(target)
        refreshAspectFromFrame(target)
        synchronized(lock) {
            if (epoch != generation) return null
            spare = frame
            frame = target
            frameTimestampNs = image.imageInfo.timestamp
            frameSequence++
        }
        return target
    }

    /** Reduce inference frequency while no hand is visible. */
    private fun due(): Boolean {
        val now = SystemClock.uptimeMillis()
        val idle = now - lastHand
        return !closed && now >= retryAfter && now - lastDetect >= if (warm) 65 else if (idle < 2000) 30 else if (idle < 5000) 50 else 70
    }

    private var bufferGeneration = 0L
    private var handPixels: ByteBuffer? = null

    fun wantsHands(): Boolean = due() && !busy.get()

    fun handBuffer(w: Int, h: Int): ByteBuffer? {
        if (!due() || !busy.compareAndSet(false, true)) return null
        bufferGeneration = generation
        return handPixels?.takeIf { it.capacity() == w * h * 4 }
            ?: ByteBuffer.allocateDirect(w * h * 4).also { handPixels = it }
    }

    /** AR input already matches display orientation. Bounds are left, bottom, right, top tangents. */
    fun submitBuffer(w: Int, h: Int, bounds: FloatArray, filled: Boolean) {
        if (!filled) return busy.set(false)
        val epoch = bufferGeneration
        val (left, bottom, right, top) = bounds
        enqueue(epoch) {
            val buf = handPixels ?: return@enqueue
            val bitmap = inputBitmap(w, h)
            buf.rewind()
            bitmap.copyPixelsFromBuffer(buf)
            sampleLuma(bitmap)
            detect(bitmap, epoch) { x, y, out, i ->
                out[i] = left + (right - left) * x
                out[i + 1] = top + (bottom - top) * y
            }
        }
    }

    fun handsStopped() = invalidateFrames()

    // Ownership is exclusive from busy.compareAndSet until the worker finishes.
    private fun inputBitmap(w: Int, h: Int): Bitmap =
        detectBitmap?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { detectBitmap = it }

    private fun enqueue(epoch: Long, action: () -> Unit) {
        lastDetect = SystemClock.uptimeMillis()
        try {
            worker.execute {
                try {
                    if (!closed && epoch == generation) action()
                } catch (e: Exception) {
                    Log.w("VYRA", "hand image error", e)
                } finally {
                    busy.set(false)
                }
            }
        } catch (_: java.util.concurrent.RejectedExecutionException) {
            busy.set(false)
        }
    }

    private fun detect(target: Bitmap, epoch: Long, project: (Float, Float, FloatArray, Int) -> Unit) {
        // Build a lightweight fresh MPImage wrapper per frame (never call close(), which recycles target)
        // so LiteRT/MediaPipe never reads stale cached pixels after in-place bitmap writes.
        val image = BitmapImageBuilder(target).build()
        val ts = maxOf(lastTs + 1, lastDetect)
        lastTs = ts
        val result = try {
            val detector = landmarker ?: create().also { landmarker = it }
            detector.detectForVideo(image, ts)
        } catch (e: Exception) {
            runCatching { landmarker?.close() }
            landmarker = null
            if (activeDelegate == "GPU") {
                switchGpuToCpu("GPU inference failed")
            } else {
                Log.e("VYRA", "CPU hand tracking failed", e)
                if (retryAfter == 0L) onError("Hand tracking failed, retrying")
                retryAfter = SystemClock.uptimeMillis() + 2500L
            }
            return
        }
        retryAfter = 0L
        inferenceCount++
        inferenceMs = SystemClock.uptimeMillis() - lastDetect
        // Hysteresis avoids reallocating camera and readback buffers on every spike.
        pressure = when {
            inferenceMs > 55L -> (pressure + 4).coerceAtMost(16)
            inferenceMs < 28L -> (pressure - 1).coerceAtLeast(0)
            else -> pressure
        }
        if (pressure == 16) reduced = true else if (pressure == 0) reduced = false
        slowGpuFrames = if (activeDelegate == "GPU" && inferenceMs > 120L) slowGpuFrames + 1 else 0
        if (slowGpuFrames >= 3) {
            switchGpuToCpu("Slow GPU inference (${inferenceMs}ms)")
            slowGpuFrames = 0
        }
        synchronized(pinch) {
            if (epoch != generation || closed || inferenceMs > 240L) {
                droppedCount++
                return
            }
            val found = handle(result, target.width, target.height, project)
            if (found) {
                gpuZeroDetections = 0
            } else if (activeDelegate == "GPU") {
                gpuZeroDetections++
                if (shouldFallbackFromGpu(activeDelegate, detectedCount, gpuZeroDetections)) {
                    switchGpuToCpu("GPU returned 0 hands across $gpuZeroDetections frames")
                    gpuZeroDetections = 0
                }
            }
        }
    }

    private fun switchGpuToCpu(reason: String) {
        Log.w("VYRA", "$reason, switching to CPU delegate")
        runCatching { landmarker?.close() }
        landmarker = null
        cpuOnly = true
        activeDelegate = "CPU pending"
    }

    private fun handle(result: HandLandmarkerResult, width: Int, height: Int, project: (Float, Float, FloatArray, Int) -> Unit): Boolean {
        statFrames++
        val hand = result.landmarks().firstOrNull()
        val world = result.worldLandmarks().firstOrNull()
        if (hand == null || world == null || hand.size < 21 || world.size < 21) {
            stats(null)
            pinch.lost(SystemClock.uptimeMillis())
            return false
        }
        fun pixels(a: Int, b: Int) = hypot(
            (hand[a].x() - hand[b].x()) * width, (hand[a].y() - hand[b].y()) * height,
        )
        // 4-span normalization resists foreshortening when tilting or rolling the hand.
        val scale = maxOf(pixels(0, 9), pixels(0, 5) * 0.98f, pixels(0, 17) * 1.07f, pixels(5, 17) * 1.4f)
        if (scale < 10f || !scale.isFinite()) {
            pinch.lost(SystemClock.uptimeMillis())
            return false
        }
        val rawImageGap = pixels(4, 8) / scale
        val curled = pixels(8, 5) < scale * 0.38f && pixels(12, 9) < scale * 0.56f && pixels(16, 13) < scale * 0.56f
        statHands++
        detectedCount++
        fun distance(a: Int, b: Int) = sqrt(
            (world[a].x() - world[b].x()).let { it * it } +
                (world[a].y() - world[b].y()).let { it * it } +
                (world[a].z() - world[b].z()).let { it * it },
        )
        fun bend(a: Int, b: Int, c: Int): Float {
            val abx = world[a].x() - world[b].x(); val aby = world[a].y() - world[b].y(); val abz = world[a].z() - world[b].z()
            val cbx = world[c].x() - world[b].x(); val cby = world[c].y() - world[b].y(); val cbz = world[c].z() - world[b].z()
            val len = (sqrt(abx * abx + aby * aby + abz * abz) * sqrt(cbx * cbx + cby * cby + cbz * cbz)).coerceAtLeast(1e-6f)
            return 1f + (abx * cbx + aby * cby + abz * cbz) / len
        }
        val worldScale = maxOf(distance(0, 9), distance(0, 5) * 0.98f, distance(0, 17) * 1.07f, distance(5, 17) * 1.4f).coerceAtLeast(0.01f)
        val rawWorldGap = distance(4, 8) / worldScale
        val worldZSep = abs(world[4].z() - world[8].z()) / worldScale
        val fingerBent = bend(5, 6, 7) + bend(6, 7, 8) + bend(2, 3, 4)
        // Subtract natural flesh contact thickness (~0.075) so 10% trigger matches skin contact;
        // tolerate normal 3/4 monocular Z-noise and only penalize stiff flat-palm finger crossings.
        val flatGuard = if (fingerBent < 0.04f && rawImageGap < 0.20f && worldZSep > 0.36f) 0.18f else 0f
        val zPenalty = (if (worldZSep > 0.48f) (worldZSep - 0.48f) * 0.45f else 0f) + flatGuard
        val imageGap = ((rawImageGap - SKIN_OFFSET) / SKIN_SPAN).coerceIn(0f, 1.2f)
        val gap = (((rawWorldGap - SKIN_OFFSET) / SKIN_SPAN) + zPenalty).coerceIn(0f, 1.2f)
        if (gap < statMinGap) statMinGap = gap
        if (gap > statMaxGap) statMaxGap = gap
        lastHand = SystemClock.uptimeMillis()
        val tips = FloatArray(10)
        for ((i, joint) in TIPS.withIndex()) project(hand[joint].x(), hand[joint].y(), tips, i * 2)
        if (onJoints != null && hand.size >= 21) {
            val joints = FloatArray(42)
            for (k in 0 until 21) project(hand[k].x(), hand[k].y(), joints, k * 2)
            onJoints.invoke(joints)
        }
        var real = 0f
        var seen = 0f
        val a = FloatArray(2)
        val b = FloatArray(2)
        for ((p, q) in PALM) {
            real += hypot(world[p].x() - world[q].x(), world[p].y() - world[q].y())
            project(hand[p].x(), hand[p].y(), a, 0)
            project(hand[q].x(), hand[q].y(), b, 0)
            seen += hypot(a[0] - b[0], a[1] - b[1])
        }
        // Because mirror/flip are already applied before MediaPipe sees the bitmap, the handedness label
        // and display-space cross product flip together and stay invariant.
        val w0 = FloatArray(2)
        project(hand[0].x(), hand[0].y(), w0, 0)
        project(hand[5].x(), hand[5].y(), a, 0)
        project(hand[17].x(), hand[17].y(), b, 0)
        val ax = a[0] - w0[0]; val ay = a[1] - w0[1]
        val bx = b[0] - w0[0]; val by = b[1] - w0[1]
        val turn = (ax * by - ay * bx) / (hypot(ax, ay) * hypot(bx, by)).coerceAtLeast(1e-5f)
        val label = result.handedness().firstOrNull()?.firstOrNull()?.categoryName()
        val palm = when (label) {
            "Left" -> turn
            "Right" -> -turn
            else -> 0f
        }
        lastPalm = palm
        stats(gap)
        pinch.update(tips, gap, real / seen.coerceAtLeast(0.01f), palm, imageGap, lastHand, curled)
        return true
    }

    private fun stats(gap: Float?) {
        val now = SystemClock.uptimeMillis()
        if (!BuildConfig.DEBUG || now - statSince < 3000) return
        val gRange = if (statMaxGap > 0f) "${"%.2f".format(statMinGap)}..${"%.2f".format(statMaxGap)}" else "-"
        Log.i(
            "VYRA",
            "hand[$activeDelegate]: frames=$statFrames seen=$statHands gap=${gap?.let { "%.2f".format(it) } ?: "-"} range=$gRange palm=${"%.2f".format(lastPalm)} flip=$flip180 mirror=$mirror zoom=$activeZoom",
        )
        statSince = now
        statFrames = 0
        statHands = 0
        statMinGap = Float.POSITIVE_INFINITY
        statMaxGap = 0f
    }

    private fun create(): HandLandmarker {
        fun build(delegate: Delegate) = HandLandmarker.createFromOptions(
            activity.applicationContext,
            HandLandmarker.HandLandmarkerOptions.builder()
                .setBaseOptions(
                    BaseOptions.builder()
                        .setModelAssetPath("hand_landmarker.task")
                        .setDelegate(delegate)
                        .build(),
                )
                .setRunningMode(RunningMode.VIDEO)
                .setNumHands(1)
                // Slightly softer thresholds pick up angled, backlit, or fast-moving hands effortlessly.
                .setMinHandDetectionConfidence(0.30f)
                .setMinHandPresenceConfidence(0.30f)
                .setMinTrackingConfidence(0.35f)
                .build(),
        )
        if (cpuOnly) return build(Delegate.CPU).also { activeDelegate = "CPU" }
        return try {
            build(Delegate.GPU).also {
                activeDelegate = "GPU"
                Log.i("VYRA", "MediaPipe HandLandmarker started on GPU")
            }
        } catch (e: Throwable) {
            cpuOnly = true
            Log.w("VYRA", "GPU delegate unavailable, falling back to CPU", e)
            build(Delegate.CPU).also {
                activeDelegate = "CPU"
                Log.i("VYRA", "MediaPipe HandLandmarker started on CPU")
            }
        }
    }

    companion object {
        private const val SKIN_OFFSET = 0.075f
        private const val SKIN_SPAN = 0.72f
        private const val GPU_ZERO_FALLBACK_RUNS = 30
        private val TIPS = intArrayOf(4, 8, 12, 16, 20)
        private val PALM = listOf(0 to 5, 0 to 17, 5 to 17, 0 to 9)

        internal fun shouldFallbackFromGpu(delegate: String, totalDetected: Long, zeroStreak: Int): Boolean =
            delegate == "GPU" && totalDetected == 0L && zeroStreak >= GPU_ZERO_FALLBACK_RUNS

        @Suppress("DEPRECATION")
        fun displayRotation(activity: Activity): Int =
            if (Build.VERSION.SDK_INT >= 30) activity.display?.rotation ?: Surface.ROTATION_90
            else activity.windowManager.defaultDisplay.rotation

        /** Computes normalized Rec.709 luminance in [0, 1] from an ARGB pixel. */
        fun lumaFromRgb(argb: Int): Float {
            val r = ((argb ushr 16) and 0xff) / 255f
            val g = ((argb ushr 8) and 0xff) / 255f
            val b = (argb and 0xff) / 255f
            return (0.2126f * r + 0.7152f * g + 0.0722f * b).coerceIn(0f, 1f)
        }
    }

    private fun sampleLuma(bmp: Bitmap) {
        val now = SystemClock.uptimeMillis()
        if (now - lastLumaAt < 300L || bmp.width < 8 || bmp.height < 8) return
        lastLumaAt = now
        var sum = 0f
        var count = 0
        for (iy in 1..8) {
            val y = (bmp.height * iy) / 9
            for (ix in 1..8) {
                val x = (bmp.width * ix) / 9
                sum += lumaFromRgb(bmp.getPixel(x, y))
                count++
            }
        }
        if (count > 0) {
            val mean = sum / count
            ambientLuma += (mean - ambientLuma) * 0.25f
        }
    }
}
