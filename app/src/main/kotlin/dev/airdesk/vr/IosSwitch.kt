package dev.airdesk.vr

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.DecelerateInterpolator

/** iOS-style pill switch used in StartActivity. */
class IosSwitch(context: Context) : View(context) {
    var onCheckedChange: ((Boolean) -> Unit)? = null
    var isChecked: Boolean = false
        private set

    private val density = resources.displayMetrics.density
    private val trackW = 51f * density
    private val trackH = 31f * density
    private val knobR = 13.5f * density
    private val inset = (trackH - knobR * 2f) / 2f
    private val pad = 3f * density
    private val rect = RectF()
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TRACK_OFF }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x2E000000 }
    private val softShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0x14000000 }
    private val knobPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private var fraction = 0f
    private var animator: ValueAnimator? = null

    init {
        isClickable = true
        isFocusable = true
        setOnClickListener { flip() }
    }

    fun setChecked(checked: Boolean) {
        animator?.cancel()
        isChecked = checked
        fraction = if (checked) 1f else 0f
        invalidate()
    }

    private fun flip() {
        isChecked = !isChecked
        animateTo(if (isChecked) 1f else 0f)
        onCheckedChange?.invoke(isChecked)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((trackW + pad * 2f).toInt(), (trackH + pad * 2f).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val left = pad; val top = pad; val radius = trackH / 2f
        rect.set(left, top, left + trackW, top + trackH)
        trackPaint.color = blend(TRACK_OFF, GREEN, fraction)
        canvas.drawRoundRect(rect, radius, radius, trackPaint)
        val knobX = left + inset + knobR + (trackW - inset * 2f - knobR * 2f) * fraction
        val knobY = top + trackH / 2f
        canvas.drawCircle(knobX, knobY + 0.6f * density, knobR + 1.2f * density, softShadowPaint)
        canvas.drawCircle(knobX, knobY + 0.8f * density, knobR + 0.4f * density, shadowPaint)
        canvas.drawCircle(knobX, knobY, knobR, knobPaint)
    }

    @Suppress("DEPRECATION")
    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.Switch"
        info.isCheckable = true
        info.isChecked = isChecked
    }

    private fun animateTo(target: Float) {
        animator?.cancel()
        animator = ValueAnimator.ofFloat(fraction, target).apply {
            duration = 200
            interpolator = DecelerateInterpolator()
            addUpdateListener { fraction = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun blend(from: Int, to: Int, t: Float): Int {
        val r = Color.red(from) + ((Color.red(to) - Color.red(from)) * t).toInt()
        val g = Color.green(from) + ((Color.green(to) - Color.green(from)) * t).toInt()
        val b = Color.blue(from) + ((Color.blue(to) - Color.blue(from)) * t).toInt()
        return Color.rgb(r, g, b)
    }

    private companion object {
        const val TRACK_OFF = 0xFF39393D.toInt()
        const val GREEN = 0xFF34C759.toInt()
    }
}
