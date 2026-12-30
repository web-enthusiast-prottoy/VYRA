package dev.airdesk.vr

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.opengl.Matrix
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.Surface
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Head orientation from gyroscope + accelerometer fusion; predicts ahead by the display latency. */
class HeadTracker(context: Context) : SensorEventListener {
    private val manager = context.getSystemService(SensorManager::class.java)
    private val rotation = manager.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
        ?: manager.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
    private val gyro = manager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
    private var thread: HandlerThread? = null

    private val lock = Any()
    private val quat = floatArrayOf(0f, 0f, 0f, 1f)
    private val rate = FloatArray(3)
    private var stamp = 0L
    private val times = LongArray(128)
    private val samples = Array(times.size) { FloatArray(4) }
    private var nextSample = 0
    private val predicted = FloatArray(4)
    private val smoothQuat = FloatArray(4)
    private val smoothPos = FloatArray(3)
    private var hasSmoothPose = false
    private var lastReadNs = 0L
    private var smoothRotSpeed = 0f
    private val smoothPosVel = FloatArray(3)
    private val arQuat = FloatArray(4)
    private val arRawQuat = FloatArray(4)
    private val rawDevice = FloatArray(16)
    private val rawTmp = FloatArray(16)
    private var yawOffset = 0f
    private var recenterPending = true

    private val q = FloatArray(4)
    private val device = FloatArray(16)
    private val tmp = FloatArray(16)
    private val yaw = FloatArray(16)

    val available get() = rotation != null
    val hasSample get() = synchronized(lock) { stamp != 0L }

    fun start() {
        val t = HandlerThread("vyra-head").also { it.start(); thread = it }
        val handler = Handler(t.looper)
        rotation?.let { manager.registerListener(this, it, 4000, handler) }
        gyro?.let { manager.registerListener(this, it, 4000, handler) }
    }

    fun stop() {
        manager.unregisterListener(this)
        synchronized(lock) { stamp = 0L; times.fill(0); rate.fill(0f) }
        resetStabilizer()
        thread?.quitSafely()
        thread = null
    }

    fun resetStabilizer() {
        hasSmoothPose = false
        lastReadNs = 0L
        smoothRotSpeed = 0f
        smoothPos.fill(0f)
        smoothPosVel.fill(0f)
    }

    /** Head rotation speed (rad/s). */
    val turnRate get() = synchronized(lock) { sqrt(rate[0] * rate[0] + rate[1] * rate[1] + rate[2] * rate[2]) }

    fun correctYaw(delta: Float) {
        yawOffset -= delta
    }

    fun recenter() {
        recenterPending = true
        resetStabilizer()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onSensorChanged(e: SensorEvent) {
        synchronized(lock) {
            if (e.sensor.type == Sensor.TYPE_GYROSCOPE) {
                e.values.copyInto(rate, 0, 0, 3)
            } else {
                SensorManager.getQuaternionFromVector(q, e.values)
                quat[0] = q[1]; quat[1] = q[2]; quat[2] = q[3]; quat[3] = q[0]
                stamp = e.timestamp
                times[nextSample] = stamp
                quat.copyInto(samples[nextSample])
                nextSample = (nextSample + 1) % times.size
            }
        }
    }

    /**
     * [out]: rotation from head space to world (GL, y up). Called only from the GL thread.
     * When [stabilize] is true (handheld mono mode), suppresses forward gyro overshoot and applies
     * an adaptive One-Euro quaternion filter clamped within safe reprojection bounds.
     */
    fun read(out: FloatArray, displayRotation: Int, captureNs: Long = 0L, stabilize: Boolean = false) {
        val p = predicted
        val lead = if (stabilize) 0f else DISPLAY_LATENCY
        synchronized(lock) {
            if (stamp == 0L) {
                Matrix.setIdentityM(out, 0)
                return
            }
            val dt = ((SystemClock.elapsedRealtimeNanos() - stamp) * 1e-9f + lead).coerceIn(0f, 0.06f)
            // Camera timestamps can use another clock. Only match samples in a recent sensor interval.
            var best = -1
            var delta = 35_000_000L
            if (captureNs > 0 && stamp - captureNs in -20_000_000L..300_000_000L) {
                for (i in times.indices) {
                    val distance = abs(times[i] - captureNs)
                    if (distance < delta) { best = i; delta = distance }
                }
            }
            if (best >= 0) samples[best].copyInto(p) else integrate(quat, rate, dt, p)
        }
        val filtered = if (stabilize) {
            val nowNs = SystemClock.elapsedRealtimeNanos()
            val dt = if (lastReadNs == 0L) 1f / 60f else ((nowNs - lastReadNs) * 1e-9f).coerceIn(0.001f, 0.1f)
            lastReadNs = nowNs
            stepQuatFilter(p, dt)
            smoothQuat
        } else {
            resetStabilizer()
            p
        }
        quatToMatrix(filtered, device)
        headFromDevice(device, displayRotation, tmp)
        if (recenterPending) {
            yawOffset = atan2(tmp[8], tmp[10])
            recenterPending = false
        }
        Matrix.setRotateM(yaw, 0, Math.toDegrees(-yawOffset.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.multiplyMM(out, 0, yaw, 0, tmp, 0)
    }

    /**
     * Stabilizes 30 Hz ARCore 6DOF pose updates using One-Euro rotation + translation damping so
     * windows stay glued to real surfaces without 30 Hz VIO staircase jitter.
     */
    fun stabilizeArPose(
        rawHead: FloatArray,
        rawPos: FloatArray,
        dt: Float,
        enabled: Boolean,
        outHead: FloatArray,
        outPos: FloatArray,
    ) {
        if (!enabled) {
            rawHead.copyInto(outHead)
            rawPos.copyInto(outPos)
            return
        }
        matrixToQuat(rawHead, arRawQuat)
        stepQuatFilter(arRawQuat, dt.coerceIn(0.001f, 0.1f))
        quatToMatrix(smoothQuat, outHead)
        for (i in 0..2) {
            val cur = smoothPos[i]
            val target = rawPos[i]
            if (!target.isFinite()) continue
            val d = target - cur
            val safeDt = dt.coerceIn(0.001f, 0.1f)
            if (abs(d) > TRANS_DEADBAND) {
                val instVel = d / safeDt
                smoothPosVel[i] += (instVel - smoothPosVel[i]) * oneEuroAlpha(SPEED_CUTOFF, safeDt)
                val cutoff = TRANS_MIN_CUTOFF + TRANS_BETA * abs(smoothPosVel[i])
                smoothPos[i] = cur + d * oneEuroAlpha(cutoff, safeDt)
            } else {
                smoothPosVel[i] *= 0.8f
            }
            outPos[i] = smoothPos[i]
        }
    }

    private fun stepQuatFilter(rawQ: FloatArray, dt: Float) {
        if (!hasSmoothPose) {
            rawQ.copyInto(smoothQuat)
            hasSmoothPose = true
            smoothRotSpeed = 0f
            return
        }
        val ang = angularDistance(smoothQuat, rawQ)
        if (ang > HANDHELD_DEADBAND) {
            val instSpeed = ang / dt
            smoothRotSpeed += (instSpeed - smoothRotSpeed) * oneEuroAlpha(SPEED_CUTOFF, dt)
            val cutoff = HANDHELD_MIN_CUTOFF + HANDHELD_BETA * smoothRotSpeed
            val alpha = oneEuroAlpha(cutoff, dt)
            slerp(smoothQuat, rawQ, alpha, smoothQuat)
        } else {
            smoothRotSpeed *= 0.8f
        }
        // Keep angular lag bounded so camera reprojection stays inside safe sensor borders.
        val drift = angularDistance(smoothQuat, rawQ)
        if (drift > MAX_STABILIZE_LAG_RAD && drift > 1e-5f) {
            val pull = 1f - MAX_STABILIZE_LAG_RAD / drift
            slerp(smoothQuat, rawQ, pull, smoothQuat)
        }
    }

    /** Exact unsmoothed world pose at [captureNs] for synchronized passthrough reprojection. */
    fun readRawAt(captureNs: Long, displayRotation: Int, out: FloatArray): Boolean {
        val qMatch = arQuat
        synchronized(lock) {
            if (stamp == 0L) {
                Matrix.setIdentityM(out, 0)
                return false
            }
            var best = -1
            var delta = 40_000_000L
            if (captureNs > 0 && stamp - captureNs in -30_000_000L..350_000_000L) {
                for (i in times.indices) {
                    val distance = abs(times[i] - captureNs)
                    if (distance < delta) { best = i; delta = distance }
                }
            }
            if (best >= 0) samples[best].copyInto(qMatch) else {
                val dt = ((SystemClock.elapsedRealtimeNanos() - stamp) * 1e-9f).coerceIn(0f, 0.05f)
                integrate(quat, rate, dt, qMatch)
            }
        }
        quatToMatrix(qMatch, rawDevice)
        headFromDevice(rawDevice, displayRotation, rawTmp)
        Matrix.setRotateM(yaw, 0, Math.toDegrees(-yawOffset.toDouble()).toFloat(), 0f, 1f, 0f)
        Matrix.multiplyMM(out, 0, yaw, 0, rawTmp, 0)
        return true
    }

    companion object {
        private const val DISPLAY_LATENCY = 0.022f
        private const val HANDHELD_MIN_CUTOFF = 0.45f
        private const val HANDHELD_BETA = 3.0f
        private const val TRANS_MIN_CUTOFF = 0.50f
        private const val TRANS_BETA = 2.4f
        private const val SPEED_CUTOFF = 6.0f
        private const val HANDHELD_DEADBAND = 0.0042f
        private const val TRANS_DEADBAND = 0.0025f
        const val MAX_STABILIZE_LAG_RAD = 0.052f

        fun oneEuroAlpha(cutoffHz: Float, dt: Float): Float {
            val tau = (2.0 * PI * cutoffHz * dt).toFloat()
            return (tau / (1f + tau)).coerceIn(0f, 1f)
        }

        fun angularDistance(a: FloatArray, b: FloatArray): Float {
            val dot = abs(a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]).coerceIn(0f, 1f)
            return 2f * acos(dot)
        }

        fun slerp(a: FloatArray, b: FloatArray, t: Float, out: FloatArray) {
            var dot = a[0] * b[0] + a[1] * b[1] + a[2] * b[2] + a[3] * b[3]
            var bx = b[0]; var by = b[1]; var bz = b[2]; var bw = b[3]
            if (dot < 0f) {
                dot = -dot; bx = -bx; by = -by; bz = -bz; bw = -bw
            }
            val u: Float
            val v: Float
            if (dot > 0.9995f) {
                u = 1f - t; v = t
            } else {
                val theta = acos(dot.coerceIn(-1f, 1f))
                val s = sin(theta)
                u = sin((1f - t) * theta) / s
                v = sin(t * theta) / s
            }
            val x = a[0] * u + bx * v
            val y = a[1] * u + by * v
            val z = a[2] * u + bz * v
            val w = a[3] * u + bw * v
            val inv = 1f / sqrt(x * x + y * y + z * z + w * w).coerceAtLeast(1e-6f)
            out[0] = x * inv; out[1] = y * inv; out[2] = z * inv; out[3] = w * inv
        }

        fun matrixToQuat(m: FloatArray, out: FloatArray) {
            val m00 = m[0]; val m11 = m[5]; val m22 = m[10]
            val trace = m00 + m11 + m22
            if (trace > 0f) {
                val s = sqrt(trace + 1f) * 2f
                out[3] = 0.25f * s
                out[0] = (m[6] - m[9]) / s
                out[1] = (m[8] - m[2]) / s
                out[2] = (m[1] - m[4]) / s
            } else if (m00 > m11 && m00 > m22) {
                val s = sqrt((1f + m00 - m11 - m22).coerceAtLeast(1e-6f)) * 2f
                out[3] = (m[6] - m[9]) / s
                out[0] = 0.25f * s
                out[1] = (m[4] + m[1]) / s
                out[2] = (m[8] + m[2]) / s
            } else if (m11 > m22) {
                val s = sqrt((1f + m11 - m00 - m22).coerceAtLeast(1e-6f)) * 2f
                out[3] = (m[8] - m[2]) / s
                out[0] = (m[4] + m[1]) / s
                out[1] = 0.25f * s
                out[2] = (m[9] + m[6]) / s
            } else {
                val s = sqrt((1f + m22 - m00 - m11).coerceAtLeast(1e-6f)) * 2f
                out[3] = (m[1] - m[4]) / s
                out[0] = (m[8] + m[2]) / s
                out[1] = (m[9] + m[6]) / s
                out[2] = 0.25f * s
            }
        }

        /** Computes column-major 3x3 camera reprojection matrix transpose(camPose) * viewPose. */
        fun cameraReprojMatrix(camPose: FloatArray, viewPose: FloatArray, outMat3: FloatArray) {
            for (c in 0..2) {
                val vx = viewPose[c * 4]
                val vy = viewPose[c * 4 + 1]
                val vz = viewPose[c * 4 + 2]
                for (r in 0..2) {
                    val cx = camPose[r * 4]
                    val cy = camPose[r * 4 + 1]
                    val cz = camPose[r * 4 + 2]
                    outMat3[c * 3 + r] = cx * vx + cy * vy + cz * vz
                }
            }
        }

        fun integrate(q: FloatArray, w: FloatArray, dt: Float, out: FloatArray) {
            val n = sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2])
            val half = n * dt / 2f
            val s = if (n < 1e-5f) 0f else sin(half) / n
            val x = w[0] * s; val y = w[1] * s; val z = w[2] * s; val c = cos(half)
            out[0] = q[3] * x + q[0] * c + q[1] * z - q[2] * y
            out[1] = q[3] * y - q[0] * z + q[1] * c + q[2] * x
            out[2] = q[3] * z + q[0] * y - q[1] * x + q[2] * c
            out[3] = q[3] * c - q[0] * x - q[1] * y - q[2] * z
        }

        fun quatToMatrix(q: FloatArray, m: FloatArray) {
            val (x, y, z, w) = q
            m[0] = 1 - 2 * (y * y + z * z); m[4] = 2 * (x * y - z * w); m[8] = 2 * (x * z + y * w); m[12] = 0f
            m[1] = 2 * (x * y + z * w); m[5] = 1 - 2 * (x * x + z * z); m[9] = 2 * (y * z - x * w); m[13] = 0f
            m[2] = 2 * (x * z - y * w); m[6] = 2 * (y * z + x * w); m[10] = 1 - 2 * (x * x + y * y); m[14] = 0f
            m[3] = 0f; m[7] = 0f; m[11] = 0f; m[15] = 1f
        }

        fun headFromDevice(r: FloatArray, displayRotation: Int, out: FloatArray) {
            for (c in 0..2) {
                val sx: Float; val sy: Float; val sz: Float
                when (displayRotation) {
                    Surface.ROTATION_0 -> when (c) {
                        0 -> { sx = r[0]; sy = r[1]; sz = r[2] }
                        1 -> { sx = r[4]; sy = r[5]; sz = r[6] }
                        else -> { sx = r[8]; sy = r[9]; sz = r[10] }
                    }
                    Surface.ROTATION_180 -> when (c) {
                        0 -> { sx = -r[0]; sy = -r[1]; sz = -r[2] }
                        1 -> { sx = -r[4]; sy = -r[5]; sz = -r[6] }
                        else -> { sx = r[8]; sy = r[9]; sz = r[10] }
                    }
                    Surface.ROTATION_270 -> when (c) {
                        0 -> { sx = r[4]; sy = r[5]; sz = r[6] }
                        1 -> { sx = -r[0]; sy = -r[1]; sz = -r[2] }
                        else -> { sx = r[8]; sy = r[9]; sz = r[10] }
                    }
                    else -> when (c) { // ROTATION_90
                        0 -> { sx = -r[4]; sy = -r[5]; sz = -r[6] }
                        1 -> { sx = r[0]; sy = r[1]; sz = r[2] }
                        else -> { sx = r[8]; sy = r[9]; sz = r[10] }
                    }
                }
                out[c * 4] = sx; out[c * 4 + 1] = sz; out[c * 4 + 2] = -sy; out[c * 4 + 3] = 0f
            }
            out[12] = 0f; out[13] = 0f; out[14] = 0f; out[15] = 1f
        }
    }
}
