package dev.airdesk.vr

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.Executors
import kotlin.math.*
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.calib3d.Calib3d
import org.opencv.core.*
import org.opencv.features2d.BFMatcher
import org.opencv.features2d.ORB
import org.opencv.imgproc.Imgproc
import org.opencv.video.Video
import dev.airdesk.vr.VisualTrackingMath as Motion

/** Camera-only fallback for modest motion around a textured surface. No metric map is saved. */
class VisualTracking : AutoCloseable {
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "vyra-vision") }
    private var engine: VisualEngine? = null // worker only
    private var epoch = 0
    private var busy = false
    private var disabled = false
    private var lastOffer = -100L
    private var buffer: Bitmap? = null
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private var result: Estimate? = null
    private var orientation = Motion.identity()
    val position = FloatArray(3)
    val tracking: Boolean
        @Synchronized get() = result?.let { SystemClock.uptimeMillis() - it.matchedAt < 400 } == true

    /** Called inside CameraFeed.lock. The worker never retains the mutable source. */
    @Synchronized fun offer(
        bitmap: Bitmap, tanX: Float, tanY: Float, sensor: FloatArray?, handBox: FloatArray? = null,
    ) {
        val now = SystemClock.uptimeMillis()
        if (disabled || busy || now - lastOffer < 40 || tanX !in .05f..5f || tanY !in .05f..5f) return
        val factor = min(1f, 384f / max(bitmap.width, bitmap.height))
        val w = (bitmap.width * factor).roundToInt()
        val h = (bitmap.height * factor).roundToInt()
        if (min(w, h) < 64) return
        val copy = buffer?.takeIf { it.width == w && it.height == h }
            ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { buffer = it }
        Canvas(copy).drawBitmap(bitmap, null, Rect(0, 0, w, h), paint)
        val generation = epoch
        val frame = Sample(now, tanX, tanY, sensor?.copyOf(), handBox?.copyOf())
        busy = true
        lastOffer = now
        worker.execute {
            try {
                val tracker = engine ?: run {
                    check(OpenCVLoader.initLocal())
                    Core.setNumThreads(1)
                    VisualEngine().also { engine = it }
                }
                val next = tracker.process(copy, frame)
                synchronized(this) { if (epoch == generation) result = next }
            } catch (e: Throwable) {
                if (e !is Exception && e !is LinkageError) throw e
                synchronized(this) { disabled = true }
                Log.w("VYRA", "Visual tracking unavailable, keeping head controls", e)
            } finally {
                synchronized(this) { busy = false }
            }
        }
    }

    /** Call with a fresh sensor or manual rotation each render, even between camera frames. */
    @Synchronized fun apply(headM: FloatArray, dt: Float) {
        val pose = result ?: return
        val k = 1f - exp(-dt * 5f)
        for (i in 0..2) {
            val d = pose.position[i] - position[i]
            if (abs(d) > 0.003f) position[i] += k * d
        }
        if (pose.visualOnly) {
            orientation = Motion.blend(orientation, pose.rotation, k)
            Motion.compose(headM, orientation).copyInto(headM)
        }
    }

    @Synchronized fun reset() {
        if (worker.isShutdown || lastOffer < 0L) return
        lastOffer = -100L
        epoch++
        result = null
        position.fill(0f)
        orientation = Motion.identity()
        worker.execute { engine?.close(); engine = null }
    }

    @Synchronized override fun close() {
        disabled = true
        reset()
        worker.shutdown()
    }
}

private data class Sample(
    val time: Long, val tanX: Float, val tanY: Float, val sensor: FloatArray?, val hand: FloatArray?,
)

private data class Estimate(
    val rotation: FloatArray, val position: FloatArray, val visualOnly: Boolean, val matchedAt: Long,
)

private data class Reference(val points: Array<KeyPoint>, val descriptors: Mat, val pose: Estimate)

private class VisualEngine {
    private val rgba = Mat()
    private var gray = Mat()
    private var previous = Mat()
    private val mask = Mat()
    private val corners = MatOfPoint()
    private val start = MatOfPoint2f()
    private val end = MatOfPoint2f()
    private val back = MatOfPoint2f()
    private val ok = MatOfByte()
    private val reverseOk = MatOfByte()
    private val errors = MatOfFloat()
    private val from = MatOfPoint2f()
    private val to = MatOfPoint2f()
    private val inliers = Mat()
    private val keys = MatOfKeyPoint()
    private val matches = MatOfDMatch()
    private val orb = ORB.create(400)
    private val matcher = BFMatcher.create(Core.NORM_HAMMING, true)
    private val references = mutableListOf<Reference>()
    private var prior: Sample? = null
    private var pose = Estimate(Motion.identity(), FloatArray(3), false, -1000)
    private var lastSearch = -1000L
    private var lastSave = -1000L

    fun close() {
        listOf(rgba, gray, previous, mask, corners, start, end, back, ok, reverseOk, errors,
            from, to, inliers, keys, matches).forEach { it.release() }
        references.forEach { it.descriptors.release() }
        orb.clear()
        matcher.clear()
    }

    fun process(bitmap: Bitmap, frame: Sample): Estimate {
        Utils.bitmapToMat(bitmap, rgba)
        Imgproc.cvtColor(rgba, gray, Imgproc.COLOR_RGBA2GRAY)
        val old = prior
        if (old != null && (previous.size() != gray.size() || (old.sensor == null) != (frame.sensor == null) ||
                abs(frame.tanX / old.tanX - 1) > .02f || abs(frame.tanY / old.tanY - 1) > .02f)) {
            references.forEach { it.descriptors.release() }
            references.clear()
            prior = null
            lastSearch = -1000L
        }
        val base = pose
        pose = pose.copy(rotation = frame.sensor ?: pose.rotation, visualOnly = frame.sensor == null)
        if (prior != null && old != null && frame.time - old.time < 250) {
            val pairs = flow(frame)
            estimate(frame, base, pairs, false)?.let { pose = it.first }
        }
        prepareMask(frame)
        val recovered = pose.matchedAt == frame.time && frame.time - base.matchedAt > 400
        if (recovered || frame.time - lastSearch >= (if (pose.matchedAt == frame.time) 400 else 180)) {
            lastSearch = frame.time
            search(frame)
        }
        previous = gray.also { gray = previous }
        prior = frame
        return pose
    }

    private fun excluded(p: Point, hand: FloatArray?): Boolean {
        val x = p.x / gray.cols()
        val y = p.y / gray.rows()
        return x !in .02.. .98 || y !in .02.. .98 || (hand != null &&
            x >= hand[0] - .05 && x <= hand[2] + .05 && y >= hand[1] - .05 && y <= hand[3] + .05)
    }

    private fun prepareMask(frame: Sample) {
        mask.create(gray.size(), CvType.CV_8UC1)
        mask.setTo(Scalar(255.0))
        frame.hand?.let { h ->
            Imgproc.rectangle(mask, Point((h[0] - .05) * gray.cols(), (h[1] - .05) * gray.rows()),
                Point((h[2] + .05) * gray.cols(), (h[3] + .05) * gray.rows()), Scalar(0.0), -1)
        }
    }

    private fun flow(frame: Sample): List<Pair<Point, Point>> {
        Imgproc.goodFeaturesToTrack(previous, corners, 140, .012, 10.0, mask)
        if (corners.rows() < 12) return emptyList()
        corners.convertTo(start, CvType.CV_32F)
        Video.calcOpticalFlowPyrLK(previous, gray, start, end, ok, errors)
        Video.calcOpticalFlowPyrLK(gray, previous, end, back, reverseOk, errors)
        val a = start.toArray()
        val b = end.toArray()
        val c = back.toArray()
        val forward = ok.toArray()
        val reverse = reverseOk.toArray()
        return a.indices.mapNotNull { i ->
            if (forward[i].toInt() == 0 || reverse[i].toInt() == 0 || excluded(b[i], frame.hand) ||
                hypot(c[i].x - a[i].x, c[i].y - a[i].y) > 1.2) null else a[i] to b[i]
        }
    }

    private fun search(frame: Sample) {
        val descriptors = Mat()
        var saved = false
        try {
            orb.detectAndCompute(gray, mask, keys, descriptors)
            if (descriptors.rows() < 24) return
            val points = keys.toArray()
            val strongest = references.mapNotNull { ref ->
                if (frame.sensor != null && Motion.angle(Motion.relative(ref.pose.rotation, frame.sensor)) > .65f)
                    return@mapNotNull null
                matcher.match(ref.descriptors, descriptors, matches)
                val pairs = matches.toArray().filter { it.distance <= 45f }.map {
                    ref.points[it.queryIdx].pt to points[it.trainIdx].pt
                }
                estimate(frame, ref.pose, pairs, true)
            }.maxByOrNull { it.second }
            if (strongest != null) {
                val anchor = strongest.first
                pose = if (frame.sensor == null) anchor else anchor.copy(position = FloatArray(3) {
                    pose.position[it] + .65f * (anchor.position[it] - pose.position[it])
                })
            } else if (references.isEmpty() || (pose.matchedAt == frame.time && frame.time - lastSave > 1200)) {
                // Retain the original view for return trips. Evict other views in FIFO order.
                if (references.size == 6) references.removeAt(1).descriptors.release()
                references.add(Reference(points, descriptors, pose))
                lastSave = frame.time
                saved = true
            }
        } finally {
            if (!saved) descriptors.release()
        }
    }

    private fun estimate(
        frame: Sample, origin: Estimate, pairs: List<Pair<Point, Point>>, reference: Boolean,
    ): Pair<Estimate, Int>? {
        if (pairs.size < 12) return null
        val relative = frame.sensor?.let { Motion.relative(origin.rotation, it) }
        // The predicted display pose leads the camera exposure. Ignore rapid turns instead
        // of converting asynchronous yaw into a large sideways movement.
        if (!reference && relative != null && Motion.angle(relative) > .06f) return null
        val fx = gray.cols() / (2.0 * frame.tanX)
        val fy = gray.rows() / (2.0 * frame.tanY)
        fun ray(p: Point) = Point(p.x / fx - frame.tanX, frame.tanY - p.y / fy)
        val a = ArrayList<Point>(pairs.size)
        val b = ArrayList<Point>(pairs.size)
        for ((before, after) in pairs) {
            val p = ray(before)
            if (relative == null) a.add(p) else {
                val q = Motion.project(relative, p.x, p.y) ?: continue
                a.add(Point(q.first, q.second))
            }
            b.add(ray(after))
        }
        if (a.size < 12) return null
        from.fromList(a)
        to.fromList(b)
        val model = Calib3d.estimateAffinePartial2D(from, to, inliers, Calib3d.RANSAC,
            (if (reference) 3.0 else 2.0) / min(fx, fy), 150, .99, 5)
        val m = DoubleArray(6)
        try {
            if (model.empty()) return null
            model.get(0, 0, m)
        } finally {
            model.release()
        }
        val votes = Core.countNonZero(inliers)
        if (votes < 12 || votes < a.size * .55 || m.any { !it.isFinite() }) return null
        val accepted = ByteArray(a.size)
        inliers.get(0, 0, accepted)
        val support = b.filterIndexed { i, _ -> accepted[i].toInt() != 0 }
        if (support.maxOf { it.x } - support.minOf { it.x } < frame.tanX * .45 ||
            support.maxOf { it.y } - support.minOf { it.y } < frame.tanY * .45) return null

        val shift = hypot(m[2], m[5])
        val scale = hypot(m[0], m[3]).toFloat()
        val roll = atan2(m[3], m[0]).toFloat()
        if (shift > (if (reference) .48 else .15) || abs(scale - 1f) > (if (reference) .35f else .08f) ||
            abs(roll) > (if (frame.sensor == null) .35f else .045f)) return null
        val tx = m[2].toFloat()
        val ty = m[5].toFloat()
        val next = if (frame.sensor == null) {
            val rotation = Motion.compose(origin.rotation, Motion.turn(tx, ty, roll))
            Estimate(rotation, FloatArray(3), true, frame.time)
        } else {
            val delta = Motion.displacement(frame.sensor, tx, ty, scale)
            if (!reference && delta.any { abs(it) > .12f }) return null
            val position = FloatArray(3) {
                (origin.position[it] + (if (abs(delta[it]) < .0008f) 0f else delta[it])).coerceIn(-1f, 1f)
            }
            Estimate(frame.sensor, position, false, frame.time)
        }
        return next to votes
    }
}
