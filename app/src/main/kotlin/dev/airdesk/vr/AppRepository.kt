package dev.airdesk.vr

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Process
import java.text.Collator
import java.util.Locale

class AppEntry(
    val label: String,
    val component: String,
    val landscape: Boolean,
    val back: Bitmap,
    val front: Bitmap,
) {
    var backTex = 0
    var frontTex = 0
}

object AppRepository {
    const val BUILTIN_YOUTUBE = "builtin://youtube"
    const val BUILTIN_CINEMA = "builtin://cinema"
    private const val SIZE = 168
    private val LANDSCAPE = setOf(
        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
        ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE, ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
    )

    fun load(context: Context): List<AppEntry> {
        val launcher = context.getSystemService(LauncherApps::class.java)
        val collator = Collator.getInstance(Locale.getDefault())
        val installed = launcher.getActivityList(null, Process.myUserHandle())
            .filter { it.componentName.packageName != context.packageName }
            .map { info ->
                val (back, front) = layers(info.getIcon(0) ?: context.packageManager.defaultActivityIcon)
                val landscape = if (Build.VERSION.SDK_INT >= 31) info.activityInfo.screenOrientation in LANDSCAPE else false
                AppEntry(
                    info.label.toString(), info.componentName.flattenToString(),
                    landscape, back, front,
                )
            }
            .sortedWith { a, b -> collator.compare(a.label, b.label) }
        return listOf(builtInYouTube(), builtInCinema()) + installed
    }

    fun filterApps(
        apps: List<AppEntry>,
        query: String,
        onlyFavorites: Boolean,
        favorites: Set<String>,
    ): List<AppEntry> {
        val q = query.trim().lowercase(Locale.getDefault())
        return apps.filter { entry ->
            (!onlyFavorites || entry.component == BUILTIN_YOUTUBE || entry.component == BUILTIN_CINEMA || entry.component in favorites) &&
                (q.isEmpty() || entry.label.lowercase(Locale.getDefault()).contains(q))
        }
    }

    private fun builtInCinema(): AppEntry {
        val back = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(back).drawColor(0xFF1F244D.toInt())
        val front = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(front)
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0xFF8FB8FF.toInt()
            style = Paint.Style.STROKE
            strokeWidth = 9f
        }
        c.drawRoundRect(RectF(28f, 38f, SIZE - 28f, SIZE - 38f), 22f, 22f, stroke)
        val play = Path().apply {
            moveTo(70f, 58f)
            lineTo(114f, SIZE / 2f)
            lineTo(70f, SIZE - 58f)
            close()
        }
        c.drawPath(play, fill)
        return AppEntry("Local Cinema", BUILTIN_CINEMA, true, back, front)
    }

    private fun builtInYouTube(): AppEntry {
        val back = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        Canvas(back).drawColor(Color.WHITE)

        val front = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val c = Canvas(front)
        val red = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFF0033.toInt() }
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        c.drawRoundRect(RectF(28f, 44f, SIZE - 28f, SIZE - 44f), 26f, 26f, red)
        val play = Path().apply {
            moveTo(72f, 64f)
            lineTo(108f, SIZE / 2f)
            lineTo(72f, SIZE - 64f)
            close()
        }
        c.drawPath(play, white)
        return AppEntry("YouTube VR", BUILTIN_YOUTUBE, true, back, front)
    }

    private fun layers(icon: Drawable): Pair<Bitmap, Bitmap> {
        if (icon is AdaptiveIconDrawable) {
            val pad = SIZE / 4
            val back = render(icon.background ?: ColorDrawable(Color.WHITE), -pad, SIZE + pad)
            return back to render(icon.foreground, -pad, SIZE + pad)
        }
        val inset = SIZE / 6
        return render(ColorDrawable(0xFFF2F3F6.toInt()), 0, SIZE) to render(icon, inset, SIZE - inset)
    }

    private fun render(drawable: Drawable?, from: Int, to: Int): Bitmap {
        val bitmap = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        drawable?.setBounds(from, from, to, to)
        drawable?.draw(Canvas(bitmap))
        return bitmap
    }
}
