package dev.airdesk.vr

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.hypot

/** Optional offline device check. Supply a 320x240 I420 fixture in the debug app's cache. */
class TrackingSmoke : Instrumentation() {
    private var tutorialOnly = false
    private var gesturesOnly = false
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        tutorialOnly = arguments?.getString("tutorialOnly") == "true"
        gesturesOnly = arguments?.getString("gesturesOnly") == "true"
        start()
    }

    override fun onStart() {
        val result = runCatching { if (gesturesOnly) verifyWindows() else if (tutorialOnly) verifyGestures() else verify() + "\n" + verifyGestures() }
        val output = result.getOrElse { it.stackTraceToString() }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", "\n$output\n") })
    }

    /** Replay an intentional short tap and a held slide through the live GL hit tester. */
    private fun verifyGestures(): String {
        val activity = startActivitySync(Intent(targetContext, VrActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as VrActivity
        val field = VrActivity::class.java.getDeclaredField("scene").apply { isAccessible = true }
        try {
            val until = SystemClock.uptimeMillis() + 10000
            while (field.get(activity) == null && SystemClock.uptimeMillis() < until) Thread.sleep(25)
            val done = CountDownLatch(1)
            var failure: Throwable? = null
            activity.onGl {
                try {
                    val scene = field.get(activity) as Scene
                    scene.setHead(FloatArray(3))
                    scene.setRay(0f, 0f, -1f, true)
                    scene.startTutorial(notifyHost = false)
                    val tutorial = scene.tutorial
                    repeat(20) { tutorial.update(.1f, true, true) }
                    check(tutorial.step == TutorialController.Step.PINCH_CLICK)
                    val head = FloatArray(16).apply { android.opengl.Matrix.setIdentityM(this, 0) }
                    scene.pointWithHand(head, .033f, false, false)
                    repeat(12) { scene.update(.033f) }
                    val pinch = PinchDetector(object : PinchDetector.Sink {
                        override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) =
                            scene.handAt(tips, closeness, depth, palm)
                        override fun onPinchDown() = scene.handPress()
                        override fun onPinchUp() = scene.handRelease()
                        override fun onHandLost() = scene.handGone()
                    })
                    val panel = Scene::class.java.getDeclaredField("tutorialPanel").apply { isAccessible = true }.get(scene) as Panel
                    var time = 0L
                    fun sample(x: Float, gap: Float) {
                        val tips = FloatArray(10) { if (it % 2 == 0) x * panel.scale / panel.dist else 0f }
                        time += 33
                        pinch.update(tips, gap, .4f, nowMs = time)
                        scene.pointWithHand(head, .033f, false, false)
                        scene.update(.033f)
                    }
                    for (x in listOf(-.32f, 0f, .32f)) {
                        repeat(9) { sample(x, .32f) }
                        for (gap in listOf(.19f, .065f, .07f, .24f)) sample(x, gap)
                    }
                    check(tutorial.step == TutorialController.Step.PINCH_SLIDE) { "Missed pinch at target ${tutorial.clickTargetIndex}" }
                    repeat(9) { sample(-.40f, .32f) }
                    repeat(3) { sample(-.40f, .075f) }
                    repeat(14) { sample(-.40f + it * .058f, .07f) }
                    repeat(2) { sample(.35f, .45f) }
                    check(tutorial.step == TutorialController.Step.COMPLETE) { "Missed drag" }
                } catch (error: Throwable) {
                    failure = error
                } finally { done.countDown() }
            }
            check(done.await(10, TimeUnit.SECONDS))
            failure?.let { throw it }
            return "PASS three pinch targets and held drag in GL tutorial"
        } finally { runOnMainSync { activity.finish() } }
    }

    private fun verify(): String {
        val src = File(targetContext.cacheDir, "hand_test.yuv").readBytes()
        check(src.size == 320 * 240 * 3 / 2)
        fun channel(i: Int) = (src[i].toInt() and 255)
        val pixels = ByteArray(320 * 240 * 4)
        for (i in 0 until 320 * 240) {
            val c = i / 640 * 160 + i % 320 / 2
            val y = channel(i)
            val u = channel(76800 + c) - 128
            val v = channel(96000 + c) - 128
            pixels[i*4] = (y + 1.402*v).toInt().coerceIn(0,255).toByte()
            pixels[i*4+1] = (y - .344*u - .714*v).toInt().coerceIn(0,255).toByte()
            pixels[i*4+2] = (y + 1.772*u).toInt().coerceIn(0,255).toByte()
            pixels[i*4+3] = -1
        }
        val activity = startActivitySync(Intent(targetContext, StartActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as StartActivity
        val found = CountDownLatch(1)
        var x = 0f; var y = 0f
        val detector = PinchDetector(object : PinchDetector.Sink {
            override fun onHand(tips: FloatArray, closeness: Float, depth: Float, palm: Float) {
                x = (tips[2]+1)*160; y = (1-tips[3])*120
                found.countDown()
            }
            override fun onPinchDown() = Unit
            override fun onPinchUp() = Unit
            override fun onHandLost() = Unit
        })
        val feed = CameraFeed(activity, detector, {}, { error -> android.util.Log.e("TrackingSmoke", error) })
        try {
            val start = SystemClock.uptimeMillis()
            while (SystemClock.uptimeMillis() - start < 30000 && found.count > 0) {
                val input = feed.handBuffer(320,240)
                if (input != null) {
                    input.clear(); input.put(pixels); input.flip()
                    feed.submitBuffer(320,240,floatArrayOf(-1f,-1f,1f,1f),true)
                }
                found.await(40, TimeUnit.MILLISECONDS)
            }
            check(found.count == 0L) { "No landmarks in ${feed.inferenceCount} runs on ${feed.activeDelegate}" }
            check(hypot(x-156f,y-45f) <= 22f) { "Unexpected index tip $x, $y" }
            return "PASS ${feed.activeDelegate} index tip ($x, $y), inference ${feed.inferenceMs} ms"
        } finally {
            runOnMainSync { feed.close(); activity.finish() }
        }
    }
}
