package dev.airdesk.vr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.text.TextPaint
import android.text.TextUtils
import kotlin.math.ceil

class Tex(val id: Int, val width: Int, val height: Int)

enum class Glyph {
    APPS, ENVIRONMENT, SETTINGS, EXIT, CLOSE, BACK, ROTATE, MINUS, PLUS,
    NEAR, FAR, CORNER, CINEMA, ARRANGE, RECENTER, IMMERSE, SCREEN, CHECK, PLAY, FLIP, KEYBOARD, VOLUME, MUTE, STAR, SEARCH,
    HAND, BATTERY, TEMPERATURE, MORE, COLLAPSE, TILT, MIC, WAVE, STOP
}

/** Renders text and vector glyphs into cached OpenGL textures. */
class TextPainter(context: Context) {
    private val font = context.resources.getFont(R.font.inter)
    private val cache = object : LinkedHashMap<String, Tex>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: Map.Entry<String, Tex>): Boolean {
            if (size <= 400) return false
            Gl.delete(eldest.value.id)
            return true
        }
    }
    private val glyphs = HashMap<Glyph, Tex>()

    fun text(value: String, weight: Int = 500, maxEm: Float = 40f): Tex = cache.getOrPut("$weight|$maxEm|$value") {
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = font
            fontVariationSettings = "'wght' $weight"
            textSize = PX
            color = Color.WHITE
            setShadowLayer(7f, 0f, 1f, 0xE6000000.toInt())
        }
        val line = TextUtils.ellipsize(value, paint, maxEm * PX, TextUtils.TruncateAt.END).toString()
        val m = paint.fontMetrics
        val bitmap = Bitmap.createBitmap(
            ceil(paint.measureText(line)).toInt().coerceAtLeast(1) + 16,
            ceil(m.descent - m.ascent).toInt().coerceAtLeast(1),
            Bitmap.Config.ARGB_8888,
        )
        Canvas(bitmap).drawText(line, 8f, -m.ascent, paint)
        upload(bitmap)
    }

    fun glyph(glyph: Glyph): Tex = glyphs.getOrPut(glyph) {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 7f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val fill = Paint(line).apply { style = Paint.Style.FILL }
        when (glyph) {
            Glyph.MIC -> {
                c.drawRoundRect(34f, 9f, 62f, 57f, 14f, 14f, line)
                c.drawArc(19f, 16f, 77f, 74f, 0f, 180f, false, line)
                c.drawLine(48f, 74f, 48f, 87f, line)
            }
            Glyph.WAVE -> {
                for ((i, h) in listOf(8, 23, 36, 19, 10).withIndex()) {
                    val x = 12f + 18f * i
                    c.drawLine(x, 48f - h, x, 48f + h, line)
                }
            }
            Glyph.STOP -> c.drawRoundRect(19f, 19f, 77f, 77f, 12f, 12f, fill)
            Glyph.MORE -> for (i in 0..2) c.drawCircle(21f + i * 27, 48f, 7.5f, fill)
            Glyph.COLLAPSE -> c.drawPath(Path().apply {
                moveTo(19f, 61f); lineTo(48f, 32f); lineTo(77f, 61f)
            }, line)
            Glyph.TILT -> {
                c.drawLine(10f, 81f, 86f, 81f, line)
                c.rotate(-17f, 48f, 41f)
                c.drawRoundRect(15f, 18f, 81f, 64f, 8f, 8f, line)
                c.drawLine(39f, 52f, 57f, 52f, line)
            }
            Glyph.HAND -> {
                line.strokeWidth = 6f
                c.drawPath(Path().apply {
                    moveTo(28f, 53f)
                    lineTo(28f, 23f); cubicTo(28f, 14f, 41f, 14f, 41f, 23f)
                    lineTo(41f, 42f); lineTo(41f, 14f); cubicTo(41f, 5f, 54f, 5f, 54f, 14f)
                    lineTo(54f, 40f); lineTo(54f, 19f); cubicTo(54f, 10f, 67f, 10f, 67f, 19f)
                    lineTo(67f, 44f); lineTo(67f, 30f); cubicTo(67f, 21f, 80f, 21f, 80f, 30f)
                    lineTo(80f, 58f); cubicTo(80f, 92f, 43f, 98f, 27f, 74f)
                    lineTo(11f, 51f); cubicTo(6f, 43f, 15f, 36f, 22f, 44f)
                    close()
                }, line)
            }
            Glyph.BATTERY -> {
                c.drawRoundRect(7f, 25f, 78f, 71f, 11f, 11f, line)
                c.drawLine(88f, 41f, 88f, 55f, line)
            }
            Glyph.TEMPERATURE -> {
                c.drawPath(Path().apply {
                    moveTo(37f, 51f); lineTo(37f, 21f)
                    cubicTo(37f, 5f, 59f, 5f, 59f, 21f)
                    lineTo(59f, 51f)
                    arcTo(29f, 47f, 67f, 85f, -55f, 290f, false)
                    close()
                }, line)
                c.drawLine(48f, 35f, 48f, 66f, line)
                c.drawCircle(48f, 66f, 9f, fill)
            }
            Glyph.APPS -> for (i in 0..8) c.drawCircle(24f + i % 3 * 24, 24f + i / 3 * 24, 8.5f, fill)
            Glyph.ENVIRONMENT -> {
                c.drawPath(Path().apply { moveTo(10f, 76f); lineTo(38f, 32f); lineTo(54f, 56f); lineTo(64f, 44f); lineTo(86f, 76f); close() }, fill)
                c.drawCircle(70f, 26f, 9f, fill)
            }
            Glyph.SETTINGS -> for ((y, x) in listOf(26f to 62f, 48f to 34f, 70f to 56f)) {
                c.drawLine(16f, y, 80f, y, line)
                c.drawCircle(x, y, 11f, fill)
            }
            Glyph.EXIT -> {
                c.drawPath(Path().apply { moveTo(50f, 18f); lineTo(22f, 18f); lineTo(22f, 78f); lineTo(50f, 78f) }, line)
                c.drawLine(42f, 48f, 80f, 48f, line)
                c.drawPath(Path().apply { moveTo(66f, 33f); lineTo(81f, 48f); lineTo(66f, 63f) }, line)
            }
            Glyph.CLOSE -> { c.drawLine(30f, 30f, 66f, 66f, line); c.drawLine(66f, 30f, 30f, 66f, line) }
            Glyph.BACK -> c.drawPath(Path().apply { moveTo(56f, 26f); lineTo(34f, 48f); lineTo(56f, 70f) }, line)
            Glyph.ROTATE -> {
                c.drawArc(24f, 24f, 72f, 72f, -50f, 290f, false, line)
                c.drawPath(Path().apply { moveTo(64f, 14f); lineTo(64f, 31f); lineTo(81f, 31f) }, line)
            }
            Glyph.FAR, Glyph.NEAR -> {
                val up = glyph == Glyph.FAR
                c.drawLine(48f, 26f, 48f, 70f, line)
                val tip = if (up) 26f else 70f
                val back = if (up) 42f else 54f
                c.drawPath(Path().apply { moveTo(32f, back); lineTo(48f, tip); lineTo(64f, back) }, line)
                c.drawLine(if (up) 34f else 24f, if (up) 14f else 82f, if (up) 62f else 72f, if (up) 14f else 82f, line)
            }
            Glyph.CORNER -> c.drawArc(RectF(-34f, -34f, 74f, 74f), 0f, 90f, false, line.apply { strokeWidth = 11f })
            Glyph.MINUS -> c.drawLine(28f, 48f, 68f, 48f, line)
            Glyph.PLUS -> { c.drawLine(28f, 48f, 68f, 48f, line); c.drawLine(48f, 28f, 48f, 68f, line) }
            Glyph.CINEMA -> {
                c.drawRoundRect(10f, 22f, 86f, 66f, 8f, 8f, line)
                c.drawPath(Path().apply { moveTo(41f, 33f); lineTo(41f, 55f); lineTo(59f, 44f); close() }, fill)
                c.drawLine(32f, 79f, 64f, 79f, line)
            }
            Glyph.ARRANGE -> {
                c.drawRoundRect(8f, 34f, 28f, 66f, 5f, 5f, line)
                c.drawRoundRect(36f, 26f, 60f, 62f, 5f, 5f, line)
                c.drawRoundRect(68f, 34f, 88f, 66f, 5f, 5f, line)
                c.drawArc(RectF(14f, 52f, 82f, 84f), 20f, 140f, false, line)
            }
            Glyph.RECENTER -> {
                c.drawCircle(48f, 48f, 22f, line)
                c.drawCircle(48f, 48f, 6f, fill)
                for ((x1, y1, x2, y2) in listOf(listOf(48f, 8f, 48f, 22f), listOf(48f, 74f, 48f, 88f), listOf(8f, 48f, 22f, 48f), listOf(74f, 48f, 88f, 48f)))
                    c.drawLine(x1, y1, x2, y2, line)
            }
            Glyph.IMMERSE -> {
                c.drawCircle(48f, 48f, 32f, line)
                c.drawArc(RectF(22f, 22f, 74f, 74f), 90f, 180f, true, fill)
            }
            Glyph.SCREEN -> {
                c.drawRoundRect(10f, 18f, 86f, 60f, 8f, 8f, line)
                c.drawLine(48f, 60f, 48f, 79f, line)
                c.drawLine(30f, 80f, 66f, 80f, line)
            }
            Glyph.CHECK -> {
                line.strokeWidth = 9f
                c.drawPath(Path().apply { moveTo(22f, 50f); lineTo(40f, 68f); lineTo(74f, 30f) }, line)
            }
            Glyph.PLAY -> {
                c.drawPath(Path().apply { moveTo(32f, 22f); lineTo(74f, 48f); lineTo(32f, 74f); close() }, fill)
            }
            Glyph.FLIP -> {
                c.drawPath(Path().apply { moveTo(18f, 36f); lineTo(42f, 18f); lineTo(42f, 78f); close() }, line)
                c.drawPath(Path().apply { moveTo(78f, 36f); lineTo(54f, 18f); lineTo(54f, 78f); close() }, fill)
            }
            Glyph.KEYBOARD -> {
                c.drawRoundRect(10f, 24f, 86f, 72f, 10f, 10f, line)
                for (row in 0..1) for (col in 0..4) {
                    c.drawCircle(24f + col * 12f, 39f + row * 12f, 3.2f, fill)
                }
                c.drawLine(30f, 62f, 66f, 62f, line.apply { strokeWidth = 6f })
            }
            Glyph.VOLUME -> {
                c.drawPath(Path().apply {
                    moveTo(16f, 38f); lineTo(32f, 38f); lineTo(50f, 22f); lineTo(50f, 74f); lineTo(32f, 58f); lineTo(16f, 58f); close()
                }, fill)
                c.drawArc(RectF(48f, 33f, 66f, 63f), -48f, 96f, false, line)
                c.drawArc(RectF(52f, 22f, 80f, 74f), -52f, 104f, false, line)
            }
            Glyph.MUTE -> {
                c.drawPath(Path().apply {
                    moveTo(16f, 38f); lineTo(32f, 38f); lineTo(50f, 22f); lineTo(50f, 74f); lineTo(32f, 58f); lineTo(16f, 58f); close()
                }, fill)
                c.drawLine(60f, 34f, 82f, 62f, line)
                c.drawLine(82f, 34f, 60f, 62f, line)
            }
            Glyph.STAR -> {
                val star = Path()
                for (i in 0 until 10) {
                    val r = if (i % 2 == 0) 34f else 15f
                    val ang = Math.toRadians((i * 36.0) - 90.0)
                    val px = 48f + (r * kotlin.math.cos(ang)).toFloat()
                    val py = 50f + (r * kotlin.math.sin(ang)).toFloat()
                    if (i == 0) star.moveTo(px, py) else star.lineTo(px, py)
                }
                star.close()
                c.drawPath(star, line)
            }
            Glyph.SEARCH -> {
                c.drawCircle(42f, 42f, 22f, line)
                c.drawLine(58f, 58f, 78f, 78f, line)
            }
        }
        upload(bitmap)
    }

    private fun upload(bitmap: Bitmap) = Tex(Gl.texture(bitmap), bitmap.width, bitmap.height).also { bitmap.recycle() }

    companion object {
        const val PX = 56f
    }
}
