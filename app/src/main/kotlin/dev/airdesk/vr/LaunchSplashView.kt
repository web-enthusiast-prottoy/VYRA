package dev.airdesk.vr

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Camera
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Full-screen 3D opening splash implementing Variant B ("Volumetric Beam & Lens Dive"):
 * 1. Sleek 3D VR headset pops up out of darkness.
 * 2. Turns left then right, panning bright volumetric studio beams across darkness.
 * 3. Snaps front-and-center and camera plunges through the visor lenses in 3D.
 * 4. Smoothly reveals the bare original VYRA logo in 3D tilt with diagonal specular sheen,
 *    then cross-fades cleanly into StartActivity.
 */
class LaunchSplashView(
    context: Context,
    private val onFinished: () -> Unit,
) : View(context) {

    data class Pose(val pop: Float, val rx: Float, val ry: Float, val rz: Float)
    private data class Vec3(val x: Float, val y: Float, val z: Float)
    private data class ProjPt(val x: Float, val y: Float, val z: Float, val scale: Float)

    private val logoBitmap: Bitmap? = runCatching {
        val opts = BitmapFactory.Options().apply { inScaled = false }
        BitmapFactory.decodeResource(resources, R.drawable.icon_vr, opts)
    }.getOrNull()

    private var progress = 0f
    private var animator: ValueAnimator? = null
    private var finished = false

    private val camera3d = Camera()
    private val matrix3d = Matrix()
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
    private val visorPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val depthPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF14161F.toInt() }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val strapPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val logoPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
    }

    private val pathA = Path()
    private val pathB = Path()
    private val beamRect = RectF()

    init {
        isClickable = true
        setOnClickListener { finishEarly() }
    }

    fun start() {
        if (animator != null || finished) return
        animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2300L
            interpolator = LinearInterpolator()
            addUpdateListener {
                progress = it.animatedValue as Float
                invalidate()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    if (!finished) fadeOutAndComplete()
                }
            })
            start()
        }
    }

    private fun finishEarly() {
        if (finished) return
        animator?.cancel()
        fadeOutAndComplete()
    }

    private fun fadeOutAndComplete() {
        if (finished) return
        finished = true
        animate()
            .alpha(0f)
            .setDuration(280L)
            .withEndAction { onFinished() }
            .start()
    }

    override fun onDetachedFromWindow() {
        animator?.cancel()
        animator = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat().coerceAtLeast(1f)
        val h = height.toFloat().coerceAtLeast(1f)
        val cx = w * 0.5f
        val cy = h * 0.48f
        val unit = minOf(w, h) / 360f
        val p = progress.coerceIn(0f, 1f)
        val pose = poseAt(p)

        // Studio dark backdrop with soft atmospheric halo matching StartActivity fade
        bgPaint.color = 0xFF050508.toInt()
        canvas.drawRect(0f, 0f, w, h, bgPaint)

        val haloR = maxOf(w, h) * 0.55f
        val haloAlpha = (42 + 40 * easeOutExpo((p - 0.72f) / 0.28f)).toInt().coerceIn(0, 95)
        bgPaint.shader = RadialGradient(
            cx, cy, haloR,
            intArrayOf(Color.argb(haloAlpha, 0, 149, 255), Color.argb(haloAlpha / 2, 110, 56, 255), Color.TRANSPARENT),
            floatArrayOf(0f, 0.45f, 1f),
            Shader.TileMode.CLAMP,
        )
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        bgPaint.shader = null

        // Phase A: VR headset pops up, looks left & right with volumetric beam, then dives through visor
        if (p < 0.85f) {
            val dive = if (p > 0.70f) ((p - 0.70f) / 0.15f).coerceIn(0f, 1f) else 0f
            val alpha = ((1f - dive.pow(1.45f)) * 255f).toInt().coerceIn(0, 255)
            val headsetScale = pose.pop * unit * (1.28f + dive * 2.85f)
            drawHeadset(canvas, cx, cy, headsetScale, pose, alpha, p)
        }

        // Phase B: Smooth 3D reveal of the bare original VYRA logo after diving through lenses
        if (p >= 0.73f) {
            val k = easeOutExpo((p - 0.73f) / 0.27f)
            val logoScale = 0.52f + 0.48f * easeOutBack(k)
            val rotYDeg = (1f - k) * 46f
            val rotXDeg = (1f - k) * -14f
            val logoAlpha = (k * 1.15f).coerceIn(0f, 1f)
            val glintPos = (k - 0.18f) * 1.55f
            drawBareLogo3D(canvas, cx, cy, unit * 160f * logoScale, rotXDeg, rotYDeg, logoAlpha, glintPos)
        }
    }

    private fun drawHeadset(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        scale: Float,
        pose: Pose,
        alpha: Int,
        p: Float,
    ) {
        if (alpha <= 2 || scale <= 0.05f) return

        val fov = 340f * (scale / 1.28f).coerceAtLeast(0.4f)
        val visorPts = ArrayList<Vec3>(25)
        for (i in 0..24) {
            val a = (i / 24f) * (2f * PI.toFloat())
            val x = cos(a) * 52f * scale
            val pinch = if (sin(a) > 0f) -cos(a).pow(4) * 6f else 0f
            val y = (sin(a) * 25f + pinch) * scale
            val zBend = cos(a).pow(2) * 18f * scale - 16f * scale
            visorPts.add(Vec3(x, y, zBend))
        }

        // Volumetric studio headlight sweeping left & right as headset turns
        if (p in 0.14f..0.78f) {
            val origin = proj3D(0f, 0f, -30f * scale, pose, cx, cy, fov)
            val aim = proj3D(0f, 0f, -180f * scale, pose, cx, cy, fov)
            val dx = aim.x - origin.x
            val dy = aim.y - origin.y
            val angDeg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            val beamLen = max(110f * scale, hypot(dx, dy) + 90f * scale)
            val beamAlpha = (alpha * 0.44f / 255f).coerceIn(0f, 0.46f)

            canvas.save()
            canvas.translate(origin.x, origin.y)
            canvas.rotate(angDeg)
            beamPaint.shader = RadialGradient(
                0f, 0f, beamLen,
                intArrayOf(
                    Color.argb((beamAlpha * 255).toInt(), 255, 255, 255),
                    Color.argb((beamAlpha * 90).toInt(), 195, 232, 255),
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0f, 0.58f, 1f),
                Shader.TileMode.CLAMP,
            )
            beamRect.set(-beamLen, -beamLen, beamLen, beamLen)
            canvas.drawArc(beamRect, -25f, 50f, true, beamPaint)
            canvas.restore()
            beamPaint.shader = null
        }

        // Side head straps receding into depth
        strapPaint.color = Color.argb((alpha * 0.34f).toInt(), 255, 255, 255)
        strapPaint.strokeWidth = max(2f, 4.5f * scale)
        for (side in floatArrayOf(-1f, 1f)) {
            pathA.reset()
            for (i in 0..8) {
                val u = i / 8f
                val sx = side * (51f + sin(u * PI.toFloat()) * 6f) * scale
                val sz = (2f + u * 60f) * scale
                val pr = proj3D(sx, -3f * scale, sz, pose, cx, cy, fov)
                if (i == 0) pathA.moveTo(pr.x, pr.y) else pathA.lineTo(pr.x, pr.y)
            }
            canvas.drawPath(pathA, strapPaint)
        }

        // Housing depth shell behind visor
        pathB.reset()
        visorPts.forEachIndexed { idx, pt ->
            val pr = proj3D(pt.x, pt.y, pt.z + 17f * scale, pose, cx, cy, fov)
            if (idx == 0) pathB.moveTo(pr.x, pr.y) else pathB.lineTo(pr.x, pr.y)
        }
        pathB.close()
        depthPaint.alpha = alpha
        canvas.drawPath(pathB, depthPaint)

        // Glossy front visor shell + specular contour
        pathA.reset()
        visorPts.forEachIndexed { idx, pt ->
            val pr = proj3D(pt.x, pt.y, pt.z, pose, cx, cy, fov)
            if (idx == 0) pathA.moveTo(pr.x, pr.y) else pathA.lineTo(pr.x, pr.y)
        }
        pathA.close()

        visorPaint.shader = LinearGradient(
            cx - 60f * scale, cy - 35f * scale, cx + 60f * scale, cy + 35f * scale,
            intArrayOf(0xFF1F222E.toInt(), 0xFF0A0B10.toInt(), 0xFF282D3C.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
        visorPaint.alpha = alpha
        canvas.drawPath(pathA, visorPaint)
        visorPaint.shader = null

        rimPaint.color = Color.argb((alpha * 0.68f).toInt(), 255, 255, 255)
        rimPaint.strokeWidth = max(1.6f, 2f * scale)
        canvas.drawPath(pathA, rimPaint)

        // Twin optical lenses faintly glowing inside visor
        rimPaint.color = Color.argb((alpha * 0.36f).toInt(), 220, 240, 255)
        rimPaint.strokeWidth = max(1.2f, 1.4f * scale)
        for (lx in floatArrayOf(-19f * scale, 19f * scale)) {
            val lp = proj3D(lx, 0f, -15f * scale, pose, cx, cy, fov)
            canvas.drawCircle(lp.x, lp.y, max(1.5f, 12.5f * scale * lp.scale), rimPaint)
        }
    }

    private fun drawBareLogo3D(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        size: Float,
        rotXDeg: Float,
        rotYDeg: Float,
        alpha: Float,
        glintPos: Float,
    ) {
        val bmp = logoBitmap ?: return
        val half = size * 0.5f

        val layerId = canvas.saveLayer(cx - size, cy - size, cx + size, cy + size, null)
        camera3d.save()
        camera3d.setLocation(0f, 0f, -14f)
        camera3d.rotateY(rotYDeg)
        camera3d.rotateX(rotXDeg)
        camera3d.getMatrix(matrix3d)
        camera3d.restore()

        matrix3d.preTranslate(-cx, -cy)
        matrix3d.postTranslate(cx, cy)

        canvas.concat(matrix3d)
        logoPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        canvas.drawBitmap(bmp, null, RectF(cx - half, cy - half, cx + half, cy + half), logoPaint)

        // Diagonal white Liquid Glass glint sweeping across logo
        if (glintPos in -0.25f..1.25f) {
            val gx = cx + (glintPos - 0.5f) * size * 1.5f
            sheenPaint.shader = LinearGradient(
                gx - size * 0.2f, cy - half, gx + size * 0.2f, cy + half,
                intArrayOf(Color.TRANSPARENT, 0x72FFFFFF, Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(cx - half, cy - half, cx + half, cy + half, sheenPaint)
            sheenPaint.shader = null
        }

        canvas.restoreToCount(layerId)
    }

    private fun proj3D(x: Float, y: Float, z: Float, pose: Pose, cx: Float, cy: Float, fov: Float): ProjPt {
        val y1 = y * cos(pose.rx) - z * sin(pose.rx)
        val z1 = y * sin(pose.rx) + z * cos(pose.rx)
        val x2 = x * cos(pose.ry) + z1 * sin(pose.ry)
        val z2 = -x * sin(pose.ry) + z1 * cos(pose.ry)
        val x3 = x2 * cos(pose.rz) - y1 * sin(pose.rz)
        val y3 = x2 * sin(pose.rz) + y1 * cos(pose.rz)
        val safeFov = fov.coerceAtLeast(180f)
        val s = safeFov / max(90f, safeFov + z2)
        return ProjPt(cx + x3 * s, cy + y3 * s, z2, s)
    }

    companion object {
        internal fun poseAt(p: Float): Pose {
            val u = p.coerceIn(0f, 1f)
            val pop = 0.08f + 0.92f * easeOutBack((u / 0.16f).coerceIn(0f, 1f))
            var rx = 0.08f
            var ry = 0f
            var rz = 0f
            when {
                u < 0.16f -> rx = 0.28f * (1f - u / 0.16f) + 0.08f
                u < 0.39f -> {
                    val t = easeInOutSine((u - 0.16f) / 0.23f)
                    ry = -0.68f * t
                    rz = -0.06f * t
                }
                u < 0.64f -> {
                    val t = easeInOutSine((u - 0.39f) / 0.25f)
                    ry = -0.68f + 1.36f * t
                    rz = -0.06f + 0.12f * t
                }
                u < 0.77f -> {
                    val t = easeInOutSine((u - 0.64f) / 0.13f)
                    ry = 0.68f * (1f - t)
                    rz = 0.06f * (1f - t)
                }
            }
            return Pose(pop, rx, ry, rz)
        }

        private fun easeOutBack(x: Float): Float {
            val u = x.coerceIn(0f, 1f)
            val c1 = 1.70158f
            val c3 = c1 + 1f
            return 1f + c3 * (u - 1f).pow(3) + c1 * (u - 1f).pow(2)
        }

        private fun easeInOutSine(x: Float): Float =
            (-(cos(PI * x.coerceIn(0f, 1f).toDouble()) - 1.0) * 0.5).toFloat()

        private fun easeOutExpo(x: Float): Float {
            val u = x.coerceIn(0f, 1f)
            return if (u >= 1f) 1f else (1.0 - 2.0.pow((-10f * u).toDouble())).toFloat()
        }
    }
}
