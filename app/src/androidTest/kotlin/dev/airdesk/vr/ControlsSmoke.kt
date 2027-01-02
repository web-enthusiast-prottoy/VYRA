package dev.airdesk.vr

import android.content.Intent
import android.os.SystemClock
import android.opengl.Matrix
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

fun TrackingSmoke.verifyWindows(): String {
    val prefs = Prefs(targetContext)
    prefs.tutorialDone = true
    prefs.room = false
    prefs.stereo = false
    prefs.environment = 0
    prefs.hands = false
    val activity = startActivitySync(Intent(targetContext, VrActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as VrActivity
    fun field(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
    val deadline = SystemClock.uptimeMillis() + 25000
    while ((field(activity,"scene")==null || (field(activity,"apps") as List<*>).isEmpty()) && SystemClock.uptimeMillis() < deadline) Thread.sleep(50)
    val scene = field(activity,"scene") as Scene
    val client = field(activity,"shell") as ShellClient
    val clock = (field(activity,"apps") as List<AppEntry>).first { it.component.startsWith("com.google.android.deskclock/") }
    fun gl(action: ()->Unit) {
        val done = CountDownLatch(1)
        var failure: Throwable? = null
        activity.onGl {
            try { action() } catch(e:Throwable){ failure=e } finally { done.countDown() }
        }
        check(done.await(10,TimeUnit.SECONDS))
        failure?.let { throw it }
    }
    lateinit var w: AppWindow
    fun method(name:String, vararg types:Class<*>) = Scene::class.java.getDeclaredMethod(name,*types).apply { isAccessible=true }
    fun aim(p:Panel, e:Element) {
        val m = p.matrix
        val eye = field(scene,"eye") as FloatArray
        val dir = FloatArray(3) { m[12 + it] + m[it]*e.x + m[4 + it]*e.y - eye[it] }
        val n = Matrix.length(dir[0], dir[1], dir[2])
        scene.setRay(dir[0]/n,dir[1]/n,dir[2]/n,true)
    }
    fun click(name:String, p:Panel=w.panel) {
        val e = p.elements.first { it.tooltip == name }
        check(e.alpha > .4f && !e.disabled) { "Not clickable: $name, alpha=${e.alpha}" }
        aim(p,e)
        check(scene.press()) { "Missed $name" }
        scene.release()
    }
    fun mark(text: String) { android.util.Log.i("ControlsSmoke",text) }
    gl {
        w = AppWindow(clock, false, client)
        (field(scene,"windows") as MutableList<Window3D>).add(w)
        method("buildWindow",Window3D::class.java).invoke(scene,w)
        method("arrange").invoke(scene)
        w.panel.settle()
        method("setHome",Boolean::class.javaPrimitiveType!!).invoke(scene,false)
    }
    Thread.sleep(1200)
    gl {
        check(w.panel.elements.count { it.onClick!=null && it.alpha>.4f } == 1)
        mark("compact")
    }
    Thread.sleep(3600)
    gl {
        val menu = w.panel.elements.first {it.tooltip=="Window controls"}
        check(menu.alpha < .2f)
        aim(w.panel,menu)
        repeat(10) { scene.update(.05f) }
        click("Window controls")
    }
    Thread.sleep(600)
    gl {
        check(w.panel.elements.count { it.onClick!=null && it.alpha>.4f } == 13)
        mark("expanded")
    }
    Thread.sleep(1450)
    gl { click("Adjust tilt"); click("Increase Roll") }
    Thread.sleep(400)
    gl {
        click("Decrease Pitch")
        check(w.panel.rollTrim==2 && w.panel.pitchTrim == -2)
        mark("tilt")
    }
    Thread.sleep(1300)
    gl {
        click("Reset tilt")
        check(w.panel.rollTrim==0 && w.panel.pitchTrim==0)
        click("Done")
        click("Hide controls")
    }
    Thread.sleep(600)
    gl {
        val head = FloatArray(16).apply { Matrix.setIdentityM(this,0) }
        scene.pointWithHand(head,.033f,false,false)
        // Use actual panel transforms. A scaled, tilted or repositioned window is not at z=-2.
        fun handTarget(p: Panel, e: Element): Pair<Float, Float> {
            aim(p, e)
            val ray = field(scene, "ray") as FloatArray
            return ray[0] / -ray[2] to ray[1] / -ray[2]
        }
        val (cx, cy) = handTarget(w.panel, w.panel.elements.first { it.window === w })
        fun stroke(dy: Float, reliable: Boolean = true) {
            scene.handAt(FloatArray(10) { if (it % 2 == 0) cx else cy + dy }, .95f, .4f, reliableMotion = reliable)
        }
        fun beginStroke() {
            repeat(8) {
                stroke(0f)
                scene.pointWithHand(head, .033f, false, false)
                scene.update(.033f)
            }
            // The mock clock has no virtual display to produce its first video frame.
            w.panel.elements.first { it.window === w }.alpha = 1f
            scene.handPress()
            check((field(w, "downTime") as Long) > 0L) { "App content missed" }
        }
        beginStroke()
        stroke(.11f) // Entire swipe and release between two GL frames.
        scene.handRelease()
        check(field(w, "dragging") == true) { "Fast stroke became a tap" }
        check((field(w, "lastY") as Float) < (field(w, "startY") as Float) - 12f)
        scene.handGone()
        beginStroke()
        stroke(.006f)
        stroke(.13f, reliable = false)
        repeat(4) { scene.pointWithHand(head,.033f,false,false); scene.update(.033f) }
        scene.handRelease()
        check(field(w, "dragging") == false) { "Opening fingers dragged the window content" }
        scene.handGone()
        mark("fast swipe and steady tap")
        val grip = w.panel.elements.first { it.grab }
        val (x, y) = handTarget(w.panel, grip)
        val start = w.panel.targetPos[0]
        fun hand(dx:Float) {
            scene.handAt(FloatArray(10){if(it%2==0) x+dx else y},.9f,.4f)
            scene.pointWithHand(head,.033f,false,false)
            scene.update(.033f)
        }
        repeat(10){hand(0f)}
        scene.handPress()
        repeat(10){hand(it*.018f)}
        scene.handRelease()
        check(w.panel.targetPos[0] > start + .16f) { "Move missed ${w.panel.targetPos[0]} vs $start" }
        scene.handGone()
        method("openWrist").invoke(scene)
        repeat(12){scene.update(.033f)}
        val wrist=field(scene,"wrist") as Panel
        click("Open another app",wrist)
        repeat(12){scene.update(.033f)}
        val home=field(scene,"home") as Panel
        check(home.visible && !wrist.visible && home.elements.count { it.page == 0 && it.onClick != null } == 13)
        check(scene.openWindows().contains(w))
        mark("full grid")

        val tabs = field(scene, "tabs") as Panel
        val status = field(scene, "status") as Panel
        val launcherGrip = tabs.elements.single { it.grab }
        val page = field(scene, "page")
        val initial = home.pos.copyOf()
        aim(tabs, launcherGrip)
        val ray = (field(scene, "ray") as FloatArray).copyOf()
        check(scene.press()) { "Missed launcher grip" }
        scene.update(.033f)
        check(home.pos.indices.all { kotlin.math.abs(home.pos[it] - initial[it]) < .001f })
        val n = Matrix.length(ray[0] + .3f, ray[1], ray[2])
        scene.setRay((ray[0] + .3f) / n, ray[1] / n, ray[2] / n, true)
        repeat(12) { scene.update(.033f) }
        scene.release()
        check(home.pos[0] > initial[0] + .15f) { "Launcher did not move" }
        check(field(scene, "page") == page) { "Dragging the launcher changed pages" }
        for (i in 0..2) {
            val up = home.matrix[4 + i]
            check(kotlin.math.abs(tabs.pos[i] - home.pos[i] + .86f * up) < .001f)
            check(kotlin.math.abs(status.pos[i] - home.pos[i] - .84f * up) < .001f)
        }
        val moved = home.pos.copyOf()
        scene.onHome()
        scene.update(.033f)
        scene.onHome()
        repeat(12) { scene.update(.033f) }
        check(home.pos.contentEquals(moved)) { "Reopening moved the launcher" }
        scene.recentered()
        scene.update(.033f)
        check(kotlin.math.abs(home.pos[0] - initial[0]) < .001f)
        check(home.dist == 2f)

        aim(tabs, launcherGrip)
        val gripRay = (field(scene, "ray") as FloatArray).copyOf()
        val gripX = gripRay[0] / -gripRay[2]
        val gripY = gripRay[1] / -gripRay[2]
        fun pinchLauncher(dx: Float) {
            scene.handAt(FloatArray(10) { if (it % 2 == 0) gripX + dx else gripY }, .9f, .4f)
            scene.pointWithHand(head, .033f, false, false)
            scene.update(.033f)
        }
        repeat(10) { pinchLauncher(0f) }
        scene.handPress()
        repeat(12) { pinchLauncher(-it * .02f) }
        scene.handRelease()
        scene.handGone()
        check(home.pos[0] < initial[0] - .15f) { "Pinch failed to move the launcher" }
        check(field(scene, "page") == page)
        mark("launcher grip")
        if ((field(scene, "pageCount") as Int) > 1) {
            val icon = home.elements.first { it.page == 0 && it.onClick != null }
            val (ix, iy) = handTarget(home, icon)
            fun across(dx: Float) = scene.handAt(FloatArray(10) { if (it % 2 == 0) ix + dx else iy }, .95f, .4f)
            repeat(8) {
                across(0f)
                scene.pointWithHand(head, .033f, false, false)
                scene.update(.033f)
            }
            scene.handPress()
            across(-.18f)
            scene.handRelease()
            check(field(scene, "page") == 1 && home.visible) { "Fast launcher swipe opened an app" }
            scene.handGone()
            mark("fast launcher swipe")
        }
    }
    Thread.sleep(1000)
    return "PASS compact, hidden, hover, expand, tilt, reset, fast swipe, steady tap, pinch-drag, wrist full grid and launcher grip"
}
