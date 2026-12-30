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
        check(w.panel.rollTrim==3 && w.panel.pitchTrim == -3)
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
        val grip = w.panel.elements.first {it.grab}
        val y = grip.y / 2f
        val x = grip.x / 2f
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
    }
    Thread.sleep(1000)
    return "PASS compact, hidden, hover, expand, tilt, reset, pinch-drag and wrist full grid"
}
