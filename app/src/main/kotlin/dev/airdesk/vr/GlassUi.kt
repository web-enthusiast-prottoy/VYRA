package dev.airdesk.vr

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.RoundRectShape
import android.view.Gravity

/** Borderless SF-style vector icons and visionOS Liquid Glass drawables for StartActivity. */
internal object GlassUi {

    enum class Icon { VR, PHONE, APPS, HAND, LAYERS, MONITOR, UPDATE, CHEVRON, MIC }

    fun backdropDrawable(): Drawable = object : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.DITHER_FLAG)

        override fun draw(canvas: Canvas) {
            val b = bounds
            val w = b.width().toFloat().coerceAtLeast(1f)
            val h = b.height().toFloat().coerceAtLeast(1f)

            fill.color = 0xFF070811.toInt()
            canvas.drawRect(b, fill)

            // Soft azure ambient glow upper-center (visionOS spatial tint)
            val r1 = maxOf(w, h) * 0.62f
            glowPaint.shader = RadialGradient(
                w * 0.48f, h * 0.14f, r1,
                intArrayOf(0x520095FF, 0x1A0095FF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.48f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(b, glowPaint)

            // Soft indigo-violet ambient glow lower-right
            val r2 = maxOf(w, h) * 0.66f
            glowPaint.shader = RadialGradient(
                w * 0.86f, h * 0.78f, r2,
                intArrayOf(0x4A6E38FF, 0x186E38FF, Color.TRANSPARENT),
                floatArrayOf(0f, 0.50f, 1f),
                Shader.TileMode.CLAMP,
            )
            canvas.drawRect(b, glowPaint)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.OPAQUE
    }

    /** Translucent frosted Liquid Glass surface with subtle diagonal gradient & top specular rim. */
    fun glassCardDrawable(
        context: Context,
        radiusDp: Float = 26f,
        topAlpha: Int = 0x2A,
        bottomAlpha: Int = 0x0F,
    ): Drawable = SpecularGlassDrawable(
        radiusPx = dpF(context, radiusDp),
        strokePx = dpF(context, 1f),
        topColor = Color.argb(topAlpha, 255, 255, 255),
        bottomColor = Color.argb(bottomAlpha, 255, 255, 255),
        rimTopColor = 0x62FFFFFF,
        rimBottomColor = 0x18FFFFFF,
    )

    fun primaryPillDrawable(context: Context): Drawable {
        val r = dpF(context, 28f)
        val body = object : Drawable() {
            private val p = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rect = RectF()
            override fun draw(canvas: Canvas) {
                rect.set(bounds)
                p.shader = LinearGradient(
                    0f, rect.top, rect.right, rect.bottom,
                    intArrayOf(0xF8FFFFFF.toInt(), 0xE6E2EEFF.toInt()),
                    null,
                    Shader.TileMode.CLAMP,
                )
                canvas.drawRoundRect(rect, r, r, p)
                p.shader = null
                p.style = Paint.Style.STROKE
                p.strokeWidth = dpF(context, 1f)
                p.color = 0xFFFFFFFF.toInt()
                rect.inset(p.strokeWidth * 0.5f, p.strokeWidth * 0.5f)
                canvas.drawRoundRect(rect, r, r, p)
                p.style = Paint.Style.FILL
            }
            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(colorFilter: ColorFilter?) {}
            @Deprecated("Deprecated in Java")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }
        val mask = ShapeDrawable(RoundRectShape(FloatArray(8) { r }, null, null))
        return RippleDrawable(ColorStateList.valueOf(0x28000000), body, mask)
    }

    fun glassPillDrawable(context: Context, radiusDp: Float = 26f, tintTop: Int = 0x2E, tintBottom: Int = 0x12): Drawable {
        val r = dpF(context, radiusDp)
        val body = SpecularGlassDrawable(
            radiusPx = r,
            strokePx = dpF(context, 1f),
            topColor = Color.argb(tintTop, 255, 255, 255),
            bottomColor = Color.argb(tintBottom, 255, 255, 255),
            rimTopColor = 0x6AFFFFFF,
            rimBottomColor = 0x22FFFFFF,
        )
        val mask = ShapeDrawable(RoundRectShape(FloatArray(8) { r }, null, null))
        return RippleDrawable(ColorStateList.valueOf(0x2AFFFFFF), body, mask)
    }

    fun inputFieldDrawable(context: Context): Drawable = SpecularGlassDrawable(
        radiusPx = dpF(context, 14f),
        strokePx = dpF(context, 1f),
        topColor = 0x5A000000,
        bottomColor = 0x44000000,
        rimTopColor = 0x33FFFFFF,
        rimBottomColor = 0x18FFFFFF,
    )

    /** Bare vector drawable with zero background or border. */
    fun vectorIcon(
        context: Context,
        icon: Icon,
        sizeDp: Float,
        tintColor: Int,
        rotationDeg: Float = 0f,
    ): Drawable = VectorIconDrawable(icon, dpF(context, sizeDp).toInt(), tintColor, rotationDeg)

    private class SpecularGlassDrawable(
        private val radiusPx: Float,
        private val strokePx: Float,
        private val topColor: Int,
        private val bottomColor: Int,
        private val rimTopColor: Int,
        private val rimBottomColor: Int,
    ) : Drawable() {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val rim = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val rect = RectF()
        private var lastBounds = Rect()

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            rect.set(b)
            if (b != lastBounds || fill.shader == null) {
                lastBounds = Rect(b)
                fill.shader = LinearGradient(
                    rect.left, rect.top, rect.right * 0.4f, rect.bottom,
                    intArrayOf(topColor, bottomColor), null, Shader.TileMode.CLAMP,
                )
                rim.shader = LinearGradient(
                    0f, rect.top, 0f, rect.bottom,
                    intArrayOf(rimTopColor, rimBottomColor), null, Shader.TileMode.CLAMP,
                )
            }
            canvas.drawRoundRect(rect, radiusPx, radiusPx, fill)
            rim.strokeWidth = strokePx
            rect.inset(strokePx * 0.5f, strokePx * 0.5f)
            canvas.drawRoundRect(rect, radiusPx, radiusPx, rim)
        }

        override fun setAlpha(alpha: Int) { fill.alpha = alpha; rim.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private class VectorIconDrawable(
        private val icon: Icon,
        private val pxSize: Int,
        private val tint: Int,
        private val rotationDeg: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = tint
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val path = Path()

        override fun getIntrinsicWidth() = pxSize
        override fun getIntrinsicHeight() = pxSize

        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat().coerceAtLeast(1f) / 24f
            val ox = b.left + (b.width() - 24f * s) * 0.5f
            val oy = b.top + (b.height() - 24f * s) * 0.5f
            paint.strokeWidth = 1.75f
            path.reset()

            canvas.save()
            if (rotationDeg != 0f) {
                canvas.rotate(rotationDeg, b.exactCenterX(), b.exactCenterY())
            }
            canvas.translate(ox, oy)
            canvas.scale(s, s)

            when (icon) {
                Icon.VR -> {
                    path.moveTo(3f, 9f)
                    path.cubicTo(3f, 6.8f, 5.2f, 6f, 12f, 6f)
                    path.cubicTo(18.8f, 6f, 21f, 6.8f, 21f, 9f)
                    path.lineTo(21f, 14.5f)
                    path.cubicTo(21f, 16.5f, 19.2f, 17.5f, 16.4f, 17.5f)
                    path.cubicTo(14.5f, 17.5f, 13.7f, 15.8f, 12f, 15.8f)
                    path.cubicTo(10.3f, 15.8f, 9.5f, 17.5f, 7.6f, 17.5f)
                    path.cubicTo(4.8f, 17.5f, 3f, 16.5f, 3f, 14.5f)
                    path.close()
                }
                Icon.MIC -> {
                    path.addRoundRect(RectF(9f, 2f, 15f, 14f), 3f, 3f, Path.Direction.CW)
                    path.moveTo(5.5f, 10f)
                    path.lineTo(5.5f, 11.5f)
                    path.arcTo(RectF(5.5f, 5f, 18.5f, 18f), 180f, -180f, false)
                    path.lineTo(18.5f, 10f)
                    path.moveTo(12f, 18f)
                    path.lineTo(12f, 22f)
                    path.moveTo(9f, 22f)
                    path.lineTo(15f, 22f)
                }
                Icon.PHONE -> {
                    path.addRoundRect(RectF(6.5f, 2.5f, 17.5f, 21.5f), 2.5f, 2.5f, Path.Direction.CW)
                    path.moveTo(10.5f, 18.2f); path.lineTo(13.5f, 18.2f)
                }
                Icon.APPS -> {
                    path.addRoundRect(RectF(3.5f, 3.5f, 10f, 10f), 2f, 2f, Path.Direction.CW)
                    path.addRoundRect(RectF(14f, 3.5f, 20.5f, 10f), 2f, 2f, Path.Direction.CW)
                    path.addRoundRect(RectF(3.5f, 14f, 10f, 20.5f), 2f, 2f, Path.Direction.CW)
                    path.addRoundRect(RectF(14f, 14f, 20.5f, 20.5f), 2f, 2f, Path.Direction.CW)
                }
                Icon.HAND -> {
                    // Clean palm & fingers outline matching SF hand icon
                    path.moveTo(7f, 13f); path.lineTo(7f, 6.5f)
                    path.arcTo(RectF(7f, 4.5f, 9.8f, 7.5f), 180f, 180f, false); path.lineTo(9.8f, 11.5f)
                    path.lineTo(9.8f, 4.5f)
                    path.arcTo(RectF(9.8f, 2.8f, 12.8f, 5.8f), 180f, 180f, false); path.lineTo(12.8f, 11.5f)
                    path.lineTo(12.8f, 5.5f)
                    path.arcTo(RectF(12.8f, 3.8f, 15.8f, 6.8f), 180f, 180f, false); path.lineTo(15.8f, 12f)
                    path.lineTo(15.8f, 8.2f)
                    path.arcTo(RectF(15.8f, 6.5f, 18.6f, 9.5f), 180f, 180f, false); path.lineTo(18.6f, 15.5f)
                    path.cubicTo(18.6f, 19.2f, 15.8f, 21.5f, 11.8f, 21.5f)
                    path.cubicTo(8.5f, 21.5f, 6.5f, 19.5f, 4.2f, 15.2f)
                    path.cubicTo(3.5f, 13.8f, 5.4f, 12.4f, 7f, 13.8f)
                }
                Icon.LAYERS -> {
                    path.moveTo(12f, 3f); path.lineTo(20.5f, 7.8f); path.lineTo(12f, 12.5f); path.lineTo(3.5f, 7.8f); path.close()
                    path.moveTo(3.5f, 12.2f); path.lineTo(12f, 17f); path.lineTo(20.5f, 12.2f)
                    path.moveTo(3.5f, 16.5f); path.lineTo(12f, 21.2f); path.lineTo(20.5f, 16.5f)
                }
                Icon.MONITOR -> {
                    path.addRoundRect(RectF(2.5f, 4f, 21.5f, 16.5f), 2.5f, 2.5f, Path.Direction.CW)
                    path.moveTo(8f, 20.5f); path.lineTo(16f, 20.5f)
                    path.moveTo(12f, 16.5f); path.lineTo(12f, 20.5f)
                }
                Icon.UPDATE -> {
                    path.moveTo(12f, 4f); path.lineTo(12f, 15.5f)
                    path.moveTo(7.5f, 11.2f); path.lineTo(12f, 15.8f); path.lineTo(16.5f, 11.2f)
                    path.moveTo(5f, 20f); path.lineTo(19f, 20f)
                }
                Icon.CHEVRON -> {
                    path.moveTo(9f, 6.5f); path.lineTo(15f, 12f); path.lineTo(9f, 17.5f)
                }
            }
            canvas.drawPath(path, paint)
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) { paint.alpha = alpha }
        override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter }
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun dpF(context: Context, dp: Float) = dp * context.resources.displayMetrics.density
}
