package dev.airdesk.vr

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.opengl.Matrix
import android.os.SystemClock
import android.util.Log
import com.google.ar.core.CameraConfig
import com.google.ar.core.CameraConfigFilter
import com.google.ar.core.Config
import com.google.ar.core.Coordinates2d
import com.google.ar.core.Plane
import com.google.ar.core.Pose
import com.google.ar.core.Session
import com.google.ar.core.TrackingFailureReason
import com.google.ar.core.TrackingState
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.min

/** Optional room scanning with ARCore. Falls back smoothly to CameraFeed when unsupported. */
class Room(private val context: Context) {
    class Wall(val matrix: FloatArray, val polygon: FloatArray, val vertical: Boolean) {
        val inverse = FloatArray(16).also { Matrix.invertM(it, 0, matrix, 0) }
        val buffer: FloatBuffer = Gl.floats(polygon)
    }

    class WallHit(val distance: Float, val normal: FloatArray, val vertical: Boolean)

    private var session: Session? = null
    @Volatile private var running = false
    val active get() = running
    var tracked = false
        private set
    val position = FloatArray(3)
    var walls: List<Wall> = emptyList()
        private set
    val progress get() = 0.5f * min(1f, area / 5f) + 0.5f * min(1f, Integer.bitCount(sectors) / 8f)
    private var area = 0f
    private var sectors = 0

    var texture = 0
        private set
    val cameraRotation = FloatArray(16)
    val lens = FloatArray(4)
    @Volatile var texW = 1280
        private set
    @Volatile var texH = 960
        private set
    // The projection and camera UVs share the display geometry of the oriented pose.
    val displayRotation = FloatArray(16)
    val projection = FloatArray(16)
    val cameraUv = FloatArray(8)
    var hasImage = false
        private set
    var hasPose = false
        private set
    private val anchors = WindowAnchors()
    private var textureBound = false

    private var geometry = Triple(-1, 0, 0)
    private var stamp = 0L
    private var lagChecks = 0
    private var clockMatches = 0
    var lag = 0L
        private set
    var fresh = false
        private set
    private var lastFrameAt = 0L
    var newFrame = false
        private set

    val stalledFor: Long
        get() {
            if (!running) return 0L
            // Feature loss in low light is recoverable. Restart only a stalled camera.
            return SystemClock.uptimeMillis() - lastFrameAt
        }

    private var frames = 0
    private var arFromScene = Pose.IDENTITY
    private val sceneFromAr = FloatArray(16)
    private val cameraAr = FloatArray(3)
    private val pose = FloatArray(16)

    @Synchronized
    fun open(): Boolean {
        if (session != null) return true
        loadSaved()
        var opened: Session? = null
        return try {
            val s = Session(context)
            opened = s
            val configs = s.getSupportedCameraConfigs(CameraConfigFilter(s).setFacingDirection(CameraConfig.FacingDirection.BACK))
            configs.minWithOrNull(
                compareBy<CameraConfig>({ abs(it.textureSize.width * 3 - it.textureSize.height * 4) > 8 }, { it.textureSize.height < 1000 }, { abs(it.imageSize.height - 480) })
                    .thenByDescending { it.textureSize.width },
            )?.let {
                s.cameraConfig = it
                Log.i(TAG, "camera: texture=${it.textureSize} image=${it.imageSize}")
            }
            s.configure(
                Config(s).apply {
                    updateMode = Config.UpdateMode.LATEST_CAMERA_IMAGE
                    planeFindingMode = Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL
                    lightEstimationMode = Config.LightEstimationMode.DISABLED
                    focusMode = Config.FocusMode.AUTO
                },
            )
            session = s
            true
        } catch (e: Throwable) {
            runCatching { opened?.close() }
            Log.e(TAG, "could not open ARCore", e)
            false
        }
    }

    @Synchronized
    fun resume(): Boolean {
        val s = session ?: return false
        if (running) return true
        return try {
            s.resume()
            running = true
            lastFrameAt = SystemClock.uptimeMillis()
            true
        } catch (e: Exception) {
            Log.e(TAG, "could not start ARCore", e)
            false
        }
    }

    @Synchronized
    fun setFlashlight(enabled: Boolean): Boolean {
        val s = session ?: return false
        if (!running) return false
        return try {
            val config = s.config
            val mode = if (enabled) Config.FlashMode.TORCH else Config.FlashMode.OFF
            if (config.flashMode == mode) return true
            if (enabled) {
                val manager = context.getSystemService(CameraManager::class.java)
                val info = manager.getCameraCharacteristics(s.cameraConfig.cameraId)
                if (info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) != true) return false
            }
            config.flashMode = mode
            s.configure(config)
            true
        } catch (e: Exception) {
            Log.w(TAG, "Flashlight unavailable", e)
            false
        }
    }

    @Synchronized
    fun pause() {
        if (!running) return
        setFlashlight(false)
        running = false
        invalidateImage()
        // ARCore retains anchors across pause/resume of the same session.
        runCatching { session?.pause() }.onFailure { Log.w(TAG, "pause", it) }
    }

    @Synchronized
    fun close() {
        pause()
        anchors.clear()
        runCatching { session?.close() }.onFailure { Log.w(TAG, "close", it) }
        session = null
        hasPose = false
        position.fill(0f)
        walls = emptyList()
        rescan()
        stopLocate()
        mapLocked = false
        findingPlanes = true
        frames = 0
        lagChecks = 0
        clockMatches = 0
        lag = 0L
    }

    private fun invalidateImage() {
        hasImage = false
        newFrame = false
        tracked = false
        fresh = false
        textureBound = false
        stamp = 0L
        geometry = Triple(-1, 0, 0)
    }

    /** The old GL context is gone. Its names may already be reused in the new one. */
    @Synchronized
    fun resetTexture() {
        texture = 0
        invalidateImage()
    }

    /** Call only on the GL thread with the owning context current. */
    @Synchronized
    fun releaseTexture() {
        if (texture != 0) Gl.delete(texture)
        resetTexture()
    }

    @Synchronized
    fun commitAnchor(w: Window3D) {
        anchors.commit(w)
        if (tracked) session?.let { anchors.refresh(it, arFromScene) }
    }

    @Synchronized
    fun hasAnchor(w: Window3D) = anchors.contains(w)

    @Synchronized
    fun releaseAnchor(w: Window3D) = anchors.release(w)

    @Synchronized
    fun releaseAllAnchors() = anchors.clear()

    @Synchronized
    fun refreshAnchors() {
        if (tracked && newFrame) session?.let { anchors.refresh(it, arFromScene) }
    }

    fun rescan() {
        area = 0f
        sectors = 0
    }

    var saved: RoomMap? = null
        private set
    val hasSavedMap get() = saved != null
    var locating = false
        private set
    var mapLocked = false
        private set
    var locateExpired = false
        private set
    private var locateElapsed = 0L
    private var locateAt = 0L

    private fun loadSaved() {
        saved = runCatching {
            val file = File(context.filesDir, MAP_FILE)
            if (file.isFile) RoomMap.parse(file.readText()) else null
        }.onFailure { Log.w(TAG, "saved room", it) }.getOrNull()
    }

    fun beginLocate() {
        if (saved == null) return
        walls = emptyList(); mapLocked = false; locateExpired = false
        locateElapsed = 0L; locateAt = 0L; locating = true
        findPlanes(true)
    }

    fun stopLocate() {
        locating = false; locateExpired = false
    }

    fun beginScan() {
        locating = false; mapLocked = false; locateExpired = false
        walls = emptyList(); area = 0f; sectors = 0
        findPlanes(true)
    }

    private var findingPlanes = true

    @Synchronized
    fun findPlanes(on: Boolean) {
        val s = session ?: return
        if (on == findingPlanes) return
        try {
            s.configure(s.config.apply {
                planeFindingMode = if (on) Config.PlaneFindingMode.HORIZONTAL_AND_VERTICAL else Config.PlaneFindingMode.DISABLED
            })
            findingPlanes = on
        } catch (e: Exception) {
            Log.w(TAG, "plane finding config", e)
        }
    }

    @Synchronized
    @Suppress("UNUSED_PARAMETER")
    fun update(head: HeadTracker, headM: FloatArray, dt: Float, rotation: Int, width: Int, height: Int): Boolean {
        newFrame = false
        val s = session
        if (!running || s == null) return false
        if (width <= 0 || height <= 0) return false
        val geometryChanged = rotation != geometry.first || width != geometry.second || height != geometry.third
        val f = try {
            if (texture == 0) texture = Gl.externalTexture()
            if (!textureBound) {
                s.setCameraTextureName(texture)
                textureBound = true
            }
            if (geometryChanged) s.setDisplayGeometry(rotation, width, height)
            s.update()
        } catch (e: Exception) {
            Log.w(TAG, "frame", e)
            invalidateImage()
            return false
        }
        if (f.timestamp == 0L) {
            hasImage = false
            tracked = false
            fresh = false
            return false
        }
        if (f.timestamp == stamp && !geometryChanged && hasImage && !f.hasDisplayGeometryChanged()) return false
        val camera = f.camera
        if (geometryChanged || !hasImage || f.hasDisplayGeometryChanged()) {
            f.transformCoordinates2d(Coordinates2d.OPENGL_NORMALIZED_DEVICE_COORDINATES,
                SCREEN_CORNERS, Coordinates2d.TEXTURE_NORMALIZED, cameraUv)
            geometry = Triple(rotation, width, height)
        }
        camera.getProjectionMatrix(projection, 0, 0.05f, 100f)
        hasImage = true
        stamp = f.timestamp
        newFrame = true
        val lagMs = (SystemClock.elapsedRealtimeNanos() - f.timestamp) / 1_000_000
        if (lagChecks < 30) {
            lagChecks++
            if (lagMs in 0..300) clockMatches++
        }
        val clockOk = clockMatches >= 20
        lag = if (clockOk) lagMs else 0
        fresh = !clockOk || lagMs < 150
        if (!clockOk || lagMs < 600) lastFrameAt = SystemClock.uptimeMillis()
        // Keep lens intrinsics fresh even before full tracking settles so hand tracking starts sooner.
        runCatching {
            val intrinsics = camera.textureIntrinsics
            val size = intrinsics.imageDimensions
            if (size[0] > 0 && size[1] > 0) {
                texW = size[0]
                texH = size[1]
                lens[0] = intrinsics.focalLength[0] / size[0]
                lens[1] = intrinsics.focalLength[1] / size[1]
                lens[2] = intrinsics.principalPoint[0] / size[0]
                lens[3] = intrinsics.principalPoint[1] / size[1]
            }
        }
        tracked = camera.trackingState == TrackingState.TRACKING
        fresh = fresh && camera.trackingFailureReason == TrackingFailureReason.NONE
        if (locating) {
            val now = SystemClock.uptimeMillis()
            val step = if (locateAt == 0L) 0L else now - locateAt
            locateAt = now
            if (step in 0..1000) locateElapsed += step
            if (locateElapsed > LOCATE_TIMEOUT_MS) locateExpired = true
        }
        if (!tracked) return false

        camera.displayOrientedPose.toMatrix(pose, 0)
        cameraAr[0] = pose[12]; cameraAr[1] = pose[13]; cameraAr[2] = pose[14]
        val arYaw = yaw(pose)
        val headYaw = yaw(headM)
        if (!hasPose) {
            // A single yaw/translation places ARCore's gravity-aligned world in the
            // existing scene. Every subsequent camera and anchor uses that basis.
            val scene = AnchorSpace.sceneFromAr(headYaw - arYaw, cameraAr)
            scene.toMatrix(sceneFromAr, 0)
            arFromScene = scene.inverse()
            hasPose = true
        }
        Matrix.multiplyMM(displayRotation, 0, sceneFromAr, 0, pose, 0)
        for (i in 0..2) {
            position[i] = displayRotation[12 + i]
            displayRotation[12 + i] = 0f
        }
        val sceneYaw = yaw(displayRotation)
        sectors = sectors or (1 shl (((sceneYaw / (2 * PI) + 1.0) % 1.0) * 12).toInt().coerceIn(0, 11))

        camera.pose.toMatrix(pose, 0)
        Matrix.multiplyMM(cameraRotation, 0, sceneFromAr, 0, pose, 0)
        for (i in 12..14) cameraRotation[i] = 0f

        if (frames++ % 15 == 0 && findingPlanes) collect(s)
        return true
    }

    private fun collect(s: Session) {
        if (locating) {
            val map = saved
            if (map != null && tryLock(s, map)) return
        }
        var sum = 0f
        val list = ArrayList<Wall>()
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val points = plane.polygon.let { b -> FloatArray(b.remaining()).also(b::get) }
            if (points.size < 6) continue
            val m = FloatArray(16)
            val local = FloatArray(16)
            plane.centerPose.toMatrix(local, 0)
            Matrix.multiplyMM(m, 0, sceneFromAr, 0, local, 0)
            sum += Geometry.area(points)
            list += Wall(m, points, plane.type == Plane.Type.VERTICAL)
        }
        walls = list
        area = maxOf(area, sum)
    }

    private fun tryLock(s: Session, map: RoomMap): Boolean {
        val live = ArrayList<RoomPlane>()
        for (plane in s.getAllTrackables(Plane::class.java)) {
            if (plane.trackingState != TrackingState.TRACKING || plane.subsumedBy != null) continue
            val points = plane.polygon.let { b -> FloatArray(b.remaining()).also(b::get) }
            if (points.size < 6) continue
            val local = FloatArray(16)
            plane.centerPose.toMatrix(local, 0)
            val n = points.size / 2
            val c = FloatArray(n * 3)
            for (k in 0 until n) {
                val u = points[k * 2]; val v = points[k * 2 + 1]
                c[k * 3] = local[0] * u + local[8] * v + local[12]
                c[k * 3 + 1] = local[1] * u + local[9] * v + local[13]
                c[k * 3 + 2] = local[2] * u + local[10] * v + local[14]
            }
            live += RoomPlane(c, plane.type == Plane.Type.VERTICAL)
        }
        val r = RoomAlign.solve(live, map.walls, cameraAr) ?: return false
        lock(r, map)
        return true
    }

    private fun lock(r: RoomAlign.Result, map: RoomMap) {
        val tmp = FloatArray(3)
        val list = ArrayList<Wall>(map.walls.size)
        for (p in map.walls) {
            val n = p.count; val c = FloatArray(n * 3)
            for (k in 0 until n) {
                r.toLive(p.corners[k * 3], p.corners[k * 3 + 1], p.corners[k * 3 + 2], tmp)
                for (j in 0..2) {
                    c[k * 3 + j] = sceneFromAr[j] * tmp[0] + sceneFromAr[4 + j] * tmp[1] + sceneFromAr[8 + j] * tmp[2] + sceneFromAr[12 + j]
                }
            }
            val mapped = RoomPlane(c, p.vertical)
            list += Wall(surfaceMatrix(mapped), mapped.uv.copyOf(), mapped.vertical)
        }
        walls = list; mapLocked = true; locating = false
        findPlanes(false)
    }

    private fun surfaceMatrix(p: RoomPlane): FloatArray = FloatArray(16).also {
        Matrix.setIdentityM(it, 0)
        it[0] = p.e1[0]; it[1] = p.e1[1]; it[2] = p.e1[2]
        it[4] = p.normal[0]; it[5] = p.normal[1]; it[6] = p.normal[2]
        it[8] = p.e2[0]; it[9] = p.e2[1]; it[10] = p.e2[2]
        it[12] = p.centroid[0]; it[13] = p.centroid[1]; it[14] = p.centroid[2]
    }

    fun saveMap(): String? {
        if (walls.isEmpty()) return null
        val inv = FloatArray(16).also { Matrix.invertM(it, 0, sceneFromAr, 0) }
        val list = ArrayList<RoomPlane>(walls.size)
        for (w in walls) {
            val n = w.polygon.size / 2; val c = FloatArray(n * 3)
            for (k in 0 until n) {
                val u = w.polygon[k * 2]; val v = w.polygon[k * 2 + 1]
                val sx = w.matrix[0] * u + w.matrix[8] * v + w.matrix[12]
                val sy = w.matrix[1] * u + w.matrix[9] * v + w.matrix[13]
                val sz = w.matrix[2] * u + w.matrix[10] * v + w.matrix[14]
                for (j in 0..2) c[k * 3 + j] = inv[j] * sx + inv[4 + j] * sy + inv[8 + j] * sz + inv[12 + j]
            }
            list += RoomPlane(c, w.vertical)
        }
        return RoomMap(list).format()
    }

    fun hit(origin: FloatArray, dir: FloatArray): WallHit? {
        var best: WallHit? = null
        for (w in walls) {
            val m = w.inverse
            val oy = m[1] * origin[0] + m[5] * origin[1] + m[9] * origin[2] + m[13]
            val dy = m[1] * dir[0] + m[5] * dir[1] + m[9] * dir[2]
            if (abs(dy) < 1e-4f) continue
            val t = -oy / dy
            if (t < 0.4f || t >= (best?.distance ?: MAX_DISTANCE)) continue
            val x = m[0] * (origin[0] + dir[0] * t) + m[4] * (origin[1] + dir[1] * t) + m[8] * (origin[2] + dir[2] * t) + m[12]
            val z = m[2] * (origin[0] + dir[0] * t) + m[6] * (origin[1] + dir[1] * t) + m[10] * (origin[2] + dir[2] * t) + m[14]
            if (!Geometry.inside(w.polygon, x, z)) continue
            val side = if (dy > 0) -1f else 1f
            best = WallHit(t, floatArrayOf(w.matrix[4] * side, w.matrix[5] * side, w.matrix[6] * side), w.vertical)
        }
        return best
    }

    companion object {
        private const val TAG = "VYRA"
        const val MAX_DISTANCE = 12f
        const val MAP_FILE = "room.txt"
        const val LOCATE_TIMEOUT_MS = 22_000L
        private fun yaw(m: FloatArray) = atan2(m[8], m[10])
        private val SCREEN_CORNERS = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
    }
}

object Geometry {
    fun area(p: FloatArray): Float {
        var s = 0f; var j = p.size - 2
        for (i in p.indices step 2) { s += p[j] * p[i + 1] - p[i] * p[j + 1]; j = i }
        return abs(s) / 2f
    }

    fun inside(p: FloatArray, x: Float, y: Float): Boolean {
        var inside = false; var j = p.size - 2
        for (i in p.indices step 2) {
            if ((p[i + 1] > y) != (p[j + 1] > y) && x < (p[j] - p[i]) * (y - p[i + 1]) / (p[j + 1] - p[i + 1]) + p[i]) inside = !inside
            j = i
        }
        return inside
    }
}
