package dev.airdesk.vr

import android.annotation.SuppressLint
import android.content.AttributionSource
import android.content.Context
import android.content.ContextWrapper
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Build
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.InputEvent
import android.view.KeyCharacterMap
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.system.exitProcess

/**
 * Shizuku UserService (shell/adb identity): creates virtual displays, launches apps,
 * and injects touch/scroll/key events strictly into displays it owns.
 */
@SuppressLint("PrivateApi", "DiscouragedPrivateApi", "BlockedPrivateApi")
class ShellService(base: Context) : IShellService.Stub() {
    private val hostPackage = base.packageName
    private val context = ShellContext(base)
    private val displays = ConcurrentHashMap<Int, VirtualDisplay>()

    private val inputManager = service("input", "android.hardware.input.IInputManager")
    private val keyMap by lazy { KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD) }
    private val inject = inputManager.javaClass.getMethod(
        "injectInputEvent", InputEvent::class.java, Int::class.javaPrimitiveType,
    )
    private val setDisplayId = InputEvent::class.java.getMethod("setDisplayId", Int::class.javaPrimitiveType)

    override fun destroy() {
        displays.values.forEach { it.release() }
        exitProcess(0)
    }

    @SuppressLint("WrongConstant")
    override fun createDisplay(name: String, width: Int, height: Int, dpi: Int, surface: Surface?): Int {
        val manager = DisplayManager::class.java.getDeclaredConstructor(Context::class.java)
            .apply { isAccessible = true }
            .newInstance(context)
        val display = if (Build.VERSION.SDK_INT >= 34) {
            val config = android.hardware.display.VirtualDisplayConfig.Builder(name, width, height, dpi)
                .setFlags(DISPLAY_FLAGS)
                .setSurface(surface)
                .setRequestedRefreshRate(APP_FPS)
                .build()
            runCatching { manager.createVirtualDisplay(config, null, null) }.getOrNull()
                ?: manager.createVirtualDisplay(name, width, height, dpi, surface, DISPLAY_FLAGS)
        } else {
            manager.createVirtualDisplay(name, width, height, dpi, surface, DISPLAY_FLAGS)
        }
        display ?: error("createVirtualDisplay returned null")
        val id = display.display.displayId
        displays[id] = display
        useLocalKeyboard(id)
        return id
    }

    override fun resizeDisplay(displayId: Int, width: Int, height: Int, dpi: Int) {
        displays[displayId]?.resize(width, height, dpi)
    }

    override fun setSurface(displayId: Int, surface: Surface?) {
        displays[displayId]?.surface = surface
    }

    override fun releaseDisplay(displayId: Int) {
        displays.remove(displayId)?.release()
    }

    override fun launch(displayId: Int, component: String): String? {
        if (!displays.containsKey(displayId)) return "Display closed"
        if (!COMPONENT.matches(component)) return "Invalid component"
        val process = ProcessBuilder(
            "am", "start", "--display", displayId.toString(),
            "-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER",
            "-f", "0x18000000", "-n", component,
        ).redirectErrorStream(true).start()
        val output = StringBuilder()
        val reader = Thread {
            runCatching {
                process.inputStream.bufferedReader().use { r ->
                    r.forEachLine { line -> synchronized(output) { output.appendLine(line) } }
                }
            }
        }.apply { isDaemon = true; start() }
        if (!process.waitFor(10, TimeUnit.SECONDS)) process.destroy()
        reader.join(1000)
        val text = synchronized(output) { output.toString() }
        return text.lineSequence().firstOrNull(::launchFailed)
            ?: if (process.isAlive) "Timed out" else null
    }

    private fun launchFailed(line: String): Boolean =
        line.startsWith("Error") || line.startsWith("Warning: Activity not started") || "Exception" in line

    override fun hasContent(displayId: Int): Int = if (!displays.containsKey(displayId)) -1 else try {
        val atm = Class.forName("android.app.ActivityTaskManager").getMethod("getService").invoke(null)!!
        val tasks = atm.javaClass
            .getMethod("getAllRootTaskInfosOnDisplay", Int::class.javaPrimitiveType)
            .invoke(atm, displayId) as List<*>
        val used = tasks.any { task ->
            Class.forName("android.app.TaskInfo").getField("topActivity").get(task) != null
        }
        if (used) 1 else 0
    } catch (e: Exception) {
        Log.w(TAG, "hasContent", e)
        -1
    }

    override fun touch(displayId: Int, action: Int, x: Float, y: Float, downTime: Long) {
        val props = MotionEvent.PointerProperties().apply {
            id = 0; toolType = MotionEvent.TOOL_TYPE_FINGER
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y
            pressure = if (action == MotionEvent.ACTION_UP) 0f else 1f
            size = 1f
        }
        val event = MotionEvent.obtain(
            downTime, SystemClock.uptimeMillis(), action, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0,
        )
        send(event, displayId)
        event.recycle()
    }

    override fun scroll(displayId: Int, x: Float, y: Float, h: Float, v: Float) {
        val now = SystemClock.uptimeMillis()
        val props = MotionEvent.PointerProperties().apply {
            id = 0; toolType = MotionEvent.TOOL_TYPE_MOUSE
        }
        val coords = MotionEvent.PointerCoords().apply {
            this.x = x; this.y = y
            setAxisValue(MotionEvent.AXIS_HSCROLL, h)
            setAxisValue(MotionEvent.AXIS_VSCROLL, v)
        }
        val event = MotionEvent.obtain(
            now, now, MotionEvent.ACTION_SCROLL, 1, arrayOf(props), arrayOf(coords),
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_MOUSE, 0,
        )
        send(event, displayId)
        event.recycle()
    }

    override fun key(displayId: Int, action: Int, keyCode: Int, metaState: Int) {
        val now = SystemClock.uptimeMillis()
        send(
            KeyEvent(
                now, now, action, keyCode, 0, metaState,
                KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_KEYBOARD,
            ),
            displayId,
        )
    }

    override fun text(displayId: Int, text: String?) {
        if (text.isNullOrEmpty()) return
        val events = keyMap.getEvents(text.toCharArray()) ?: return
        for (ev in events) send(ev, displayId)
    }

    override fun installApk(apk: ParcelFileDescriptor?, sizeBytes: Long): String? {
        if (apk == null || sizeBytes <= 0L) return "Invalid update package"
        return try {
            val process = ProcessBuilder("pm", "install", "-r", "-d", "-S", sizeBytes.toString())
                .redirectErrorStream(true)
                .start()
            ParcelFileDescriptor.AutoCloseInputStream(apk).use { input ->
                process.outputStream.use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                    }
                    out.flush()
                }
            }
            val output = StringBuilder()
            process.inputStream.bufferedReader().use { r ->
                r.forEachLine { output.appendLine(it) }
            }
            if (!process.waitFor(90, TimeUnit.SECONDS)) {
                process.destroyForcibly()
                return "Install timed out"
            }
            val text = output.toString().trim()
            if (process.exitValue() == 0 && text.contains("Success", ignoreCase = true)) {
                runCatching {
                    ProcessBuilder("sh", "-c", "sleep 1 && am start -n $hostPackage/${StartActivity::class.java.name} >/dev/null 2>&1 &")
                        .start()
                }
                null
            } else {
                text.ifEmpty { "pm install exited ${process.exitValue()}" }
            }
        } catch (e: Exception) {
            Log.w(TAG, "installApk", e)
            e.message ?: e.javaClass.simpleName
        }
    }

    private fun send(event: InputEvent, displayId: Int) {
        if (!displays.containsKey(displayId)) return
        try {
            setDisplayId.invoke(event, displayId)
            inject.invoke(inputManager, event, 0)
        } catch (e: Exception) {
            Log.w(TAG, "inject", e.cause ?: e)
        }
    }

    private fun useLocalKeyboard(displayId: Int) {
        try {
            val wm = service("window", "android.view.IWindowManager")
            wm.javaClass
                .getMethod("setDisplayImePolicy", Int::class.javaPrimitiveType, Int::class.javaPrimitiveType)
                .invoke(wm, displayId, 0)
        } catch (e: Exception) {
            Log.w(TAG, "ime", e.cause ?: e)
        }
    }

    private fun service(name: String, type: String): Any {
        val binder = Class.forName("android.os.ServiceManager")
            .getMethod("getService", String::class.java).invoke(null, name) as IBinder
        return Class.forName("$type\$Stub")
            .getMethod("asInterface", IBinder::class.java).invoke(null, binder)!!
    }

    private class ShellContext(base: Context) : ContextWrapper(base) {
        override fun getPackageName() = SHELL
        override fun getOpPackageName() = SHELL
        override fun getApplicationContext(): Context = this
        override fun getAttributionSource(): AttributionSource =
            if (Build.VERSION.SDK_INT >= 31) {
                AttributionSource.Builder(Process.myUid()).setPackageName(SHELL).build()
            } else {
                super.getAttributionSource()
            }
    }

    private companion object {
        const val TAG = "VyraShell"
        const val SHELL = "com.android.shell"
        const val APP_FPS = 30f
        val COMPONENT = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+/[A-Za-z0-9_.$]+")

        const val DISPLAY_FLAGS =
            (1 shl 0) or (1 shl 1) or (1 shl 3) or (1 shl 6) or
                (1 shl 8) or (1 shl 10) or (1 shl 13) or (1 shl 14)
    }
}
