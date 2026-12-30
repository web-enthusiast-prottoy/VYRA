package dev.airdesk.vr

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.max

/** Center the landscape clip without cutting off the mark on tall or very wide screens. */
internal fun cropIntro(width: Int, height: Int): Boolean {
    val ratio = width.toFloat() / height
    return ratio in 1.3f..2.36f
}

/** Center-crop the mountain wallpaper behind the startup controls. */
internal class StartupBackdrop(context: Context) : Drawable() {
    private val image = BitmapFactory.decodeResource(context.resources, R.drawable.dusk)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val destination = Rect()

    override fun draw(canvas: Canvas) {
        val scale = max(bounds.width().toFloat() / image.width, bounds.height().toFloat() / image.height)
        val halfWidth = (image.width * scale / 2).toInt()
        val halfHeight = (image.height * scale / 2).toInt()
        destination.set(bounds.centerX() - halfWidth, bounds.centerY() - halfHeight,
            bounds.centerX() + halfWidth, bounds.centerY() + halfHeight)
        canvas.drawBitmap(image, null, destination, paint)
        canvas.drawColor(0x300b1129)
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.OPAQUE
}
