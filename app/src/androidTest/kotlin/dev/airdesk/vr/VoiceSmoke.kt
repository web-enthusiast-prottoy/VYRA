package dev.airdesk.vr

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

/** Explicit debug-device checks. See docs/VYRA_VOICE.md for fixture formats and arguments. */
class VoiceSmoke : Instrumentation() {
    private var options = Bundle()
    private val report = StringBuilder()
    private var spokenOpen: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        options = arguments ?: Bundle()
        start()
    }

    override fun onStart() {
        val result = runCatching {
            val settings = VoiceSettings(targetContext)
            if (options.getString("download") == "true" && !settings.ready) {
                VoiceModels.install(settings.modelDir, cancelled = { false }, progress = {})
                check(settings.ready)
                report.appendLine("PASS verified installation")
            }
            if (options.getString("recognition") == "true") recognize(settings)
            if (options.getString("wake") == "true") verifyWake(settings)
            if (options.getString("scene") == "true") verifyScene(settings)
            if (options.getString("synthesis") == "true") synthesize()
            check(report.isNotEmpty()) { "Select download, recognition, scene or synthesis" }
        }
        result.exceptionOrNull()?.let { report.appendLine(it.stackTraceToString()) }
        finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED,
            Bundle().apply { putString("stream", "\n$report") })
    }

    private fun recognize(settings: VoiceSettings) {
        check(settings.ready) { "Install the voice pack first" }
        check(VoiceEngine.transcribe(settings.modelDir, "en", ShortArray(32_000)).isBlank())
        report.appendLine("PASS silence")
        val fixtures = targetContext.cacheDir.listFiles().orEmpty()
            .filter { it.name.matches(Regex("(en|bn)-[a-z0-9-]+[.]pcm")) }.sortedBy { it.name }
        check(fixtures.isNotEmpty()) { "Supply 16 kHz signed PCM fixtures in the app cache" }
        for (file in fixtures) {
            val bytes = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val pcm = ShortArray(bytes.remaining()).also { bytes.get(it) }
            for (language in listOf(file.name.substringBefore('-'), "auto")) {
                val start = SystemClock.elapsedRealtime()
                val text = VoiceEngine.transcribe(settings.modelDir, language, pcm)
                report.appendLine("${file.name} $language (${SystemClock.elapsedRealtime() - start} ms) $text")
                if (file.name.startsWith("bn-real")) {
                    check(text.any { it in '\u0980'..'\u09FF' }) { "Expected Bengali transcription" }
                }
                if (file.name.endsWith("-youtube.pcm")) {
                    check(VoiceCommands.parse(text) == VoiceCommands.Open("youtube")) { "Expected YouTube" }
                    if (language == "auto") spokenOpen = text
                }
            }
        }
    }

    private fun verifyWake(settings: VoiceSettings) {
        check(settings.ready && settings.enabled && settings.wake) { "Enable Voice and Hey VYRA first" }
        val fixture = File(targetContext.cacheDir, "wake-youtube.pcm")
        if (fixture.isFile) {
            val bytes = ByteBuffer.wrap(fixture.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
            val pcm = ShortArray(bytes.remaining()).also { bytes.get(it) }
            val text = VoiceEngine.transcribe(settings.modelDir, "auto", pcm, wake = true)
            check(VoiceCommands.parse(text) == VoiceCommands.Open("youtube")) { "Wrong wake command: $text" }
            report.appendLine("PASS Hey VYRA → $text")
        }
        val states = java.util.concurrent.LinkedBlockingQueue<String>()
        val engine = VoiceEngine(settings.modelDir, settings.language,
            onState = { states.add(it) },
            onText = { states.add("command") },
            onError = { states.add("error: $it") },
        )
        fun expect(value: String) {
            val actual = states.poll(15, TimeUnit.SECONDS)
            check(actual == value) { "Expected $value, got $actual" }
        }
        engine.use {
            it.start(continuous = false, wake = true)
            expect("loading")
            expect("armed")
            it.activate(continuous = false)
            expect("listening")
            expect("armed") // ten seconds of silence after manual activation
        }
        report.appendLine("PASS wake standby, activation, timeout and close")
    }

    private fun synthesize() {
        val dir = VoiceReplyModels.dir(targetContext)
        if (!VoiceReplyModels.installed(dir)) {
            VoiceReplyModels.install(dir, cancelled = { false }, progress = {})
        }
        check(VoiceReplyModels.installed(dir))
        for (message in listOf("Opening YouTube", "Volume 45%", "Hello, I am VYRA.")) {
            val start = SystemClock.elapsedRealtime()
            val pcm = checkNotNull(NeuralSpeech.synthesize(dir, message))
            val elapsed = SystemClock.elapsedRealtime() - start
            check(pcm.size > NeuralSpeech.SAMPLE_RATE / 4 && pcm.any { it > 500 })
            report.appendLine("PASS neural synthesis $message (${pcm.size} samples, $elapsed ms)")
        }
        check(NeuralSpeech.synthesize(dir, "বাংলা") == null)
        val replies = VoiceReplies(targetContext)
        val finished = java.util.concurrent.CountDownLatch(1)
        try {
            runOnMainSync { replies.speak("Your workspace is ready.") { finished.countDown() } }
            await("AudioTrack playing") {
                var playing = false
                runOnMainSync {
                    val track = field(replies, "playback") as? android.media.AudioTrack
                    playing = track?.playState == android.media.AudioTrack.PLAYSTATE_PLAYING
                }
                playing
            }
            check(finished.await(6, TimeUnit.SECONDS))
            report.appendLine("PASS voice preview playback and completion")
        } finally { runOnMainSync { replies.close() } }
    }

    private fun field(owner: Any, name: String) =
        owner.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(owner)

    private fun await(label: String, predicate: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 15000
        while (!predicate()) {
            check(SystemClock.uptimeMillis() < end) { "Timeout waiting for $label" }
            Thread.sleep(50)
        }
    }

    private fun verifyScene(settings: VoiceSettings) {
        val prefs = Prefs(targetContext)
        val saved = listOf(prefs.tutorialDone, prefs.room, prefs.stereo, prefs.hands, prefs.worldMuted)
        val world = prefs.environment
        val blend = prefs.blendKind
        var activity: VrActivity? = null
        try {
            prefs.tutorialDone = true
            prefs.room = false
            prefs.stereo = false
            prefs.hands = false
            prefs.worldMuted = true
            prefs.environment = 0
            val vr = startActivitySync(Intent(targetContext, VrActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as VrActivity
            activity = vr
            await("GL startup") { field(vr, "scene") != null && vr.hasWindowFocus() }
            val scene = field(vr, "scene") as Scene
            fun <T> gl(block: () -> T): T {
                val task = FutureTask { block() }
                vr.onGl { task.run() }
                return task.get(10, TimeUnit.SECONDS)
            }
            fun command(text: String) {
                val reply = gl { scene.executeVoice(text) }
                report.appendLine("$text → $reply")
            }
            if (options.getString("hud") == "true") {
                val panel = field(scene, "voicePanel") as Panel
                fun checkBadge() {
                    val logo = panel.elements.single { it.mode == Shaders.VOICE }
                    check(logo.x == 0f && logo.w == logo.h && logo.tex != 0)
                    val labels = panel.elements.filter { it.mode == Shaders.IMAGE }
                    check(labels.isNotEmpty() && labels.all { it.x == 0f && it.y < logo.y })
                }
                if (settings.wake) await("standby") { gl { field(scene, "voiceState") == VoiceWake.ARMED } }
                gl {
                    scene.showVoiceState("Understanding…")
                    checkBadge()
                    check(field(scene, "voiceWorking") == true)
                    check(panel.elements.single { it.tooltip == "Stop listening" }.allowDwell.not())
                }
                Thread.sleep(1500)
                gl {
                    scene.showVoiceOutcome("Open YouTube", VoiceActions.Result(VoiceActions.Outcome.COMPLETED, "Opening YouTube"))
                    scene.showVoiceState(VoiceWake.ARMED)
                    checkBadge()
                    check(panel.elements.count { it.mode == Shaders.IMAGE } == 2)
                }
                await("return to standby") { gl { panel.elements.count { it.mode == Shaders.IMAGE } == 1 } }
                report.appendLine("PASS voice badge, centered captions, working and outcome transitions")
                return
            }
            val status = field(scene, "status") as Panel
            fun mic() = gl { status.elements.firstOrNull { it.tooltip == "Speak one command" } }
            if (settings.enabled && settings.ready) {
                await("VR microphone") { mic() != null }
                check(!mic()!!.allowDwell)
                if (options.getString("microphone") == "true") {
                    if (settings.wake) {
                        await("Hey VYRA standby") { gl { field(scene, "voiceState") == VoiceWake.ARMED } }
                    }
                    val button = mic()!!
                    gl { button.onClick!!.invoke() }
                    await("listening") { gl { field(scene, "voiceState") == "Listening" } }
                    runOnMainSync { vr.onBackPressedDispatcher.onBackPressed() }
                    await("mic shutdown") { gl { field(scene, "voiceState") == null } }
                    report.appendLine("PASS microphone startup and Back interruption")
                    if (settings.wake) {
                        fun arm() = gl { status.elements.firstOrNull { it.tooltip == "Arm Hey VYRA" } }
                        await("rearm control") { arm() != null }
                        val control = arm()!!
                        check(!control.allowDwell)
                        gl { control.onClick!!.invoke() }
                        await("standby rearm") { gl { field(scene, "voiceState") == VoiceWake.ARMED } }
                        runOnMainSync { vr.onBackPressedDispatcher.onBackPressed() }
                        await("standby shutdown") { gl { field(scene, "voiceState") == null } }
                        report.appendLine("PASS VR wake standby, manual activation and rearming")
                    }
                    if (prefs.voiceGesture) {
                        val joints = FloatArray(42)
                        fun point(i: Int, x: Float, y: Float) { joints[2*i] = x; joints[2*i+1] = y }
                        point(5, -.03f, .1f); point(6, -.04f, .14f); point(8, -.08f, .20f)
                        point(9, 0f, .1f); point(10, .01f, .14f); point(12, .035f, .215f)
                        point(14, .03f, .12f); point(16, .03f, .065f)
                        point(17, .05f, .08f); point(18, .05f, .10f); point(20, .05f, .065f)
                        repeat(16) {
                            gl {
                                scene.handJoints(joints)
                                scene.handAt(FloatArray(10), .1f, .4f)
                            }
                            Thread.sleep(45)
                        }
                        await("V sign activation") { gl { field(scene, "voiceState") == "Listening" } }
                        gl { scene.handGone() }
                        runOnMainSync { vr.onBackPressedDispatcher.onBackPressed() }
                        await("gesture shutdown") { gl { field(scene, "voiceState") == null } }
                        report.appendLine("PASS V sign to microphone and Back")
                    }
                    if (settings.continuous) {
                        await("conversation control") { gl { status.elements.any { it.tooltip == "Start conversation" } } }
                        gl { status.elements.first { it.tooltip == "Start conversation" }.onClick!!.invoke() }
                        await("conversation") { gl { field(scene, "voiceState") == "Conversation" } }
                        command("থামো")
                        await("spoken interruption") { gl { field(scene, "voiceState") == null } }
                        report.appendLine("PASS conversation and stop dispatch")
                    }
                }
            } else {
                gl { scene.update(.05f) }
                check(mic() == null)
                report.appendLine("PASS hidden while disabled")
            }
            command("চাঁদে নিয়ে যাও")
            check(prefs.environment == 1)
            command("Blend the Moon with my room at fifty percent")
            check(prefs.environment == Environment.CAMERA && prefs.blendKind == 1 && gl { field(scene, "immersion") == 50 })
            command("Increase immersion")
            check(gl { field(scene, "immersion") == 75 })
            command("Mute the world sound")
            check(prefs.worldMuted)
            command("Unmute world sound")
            check(!prefs.worldMuted)
            command(spokenOpen ?: "Open YouTube")
            val web = gl { (field(scene, "windows") as List<*>).filterIsInstance<WebWindow>().single() }
            val x = gl { web.panel.targetPos[0] }
            command("Move it left")
            check(gl { web.panel.targetPos[0] < x })
            val size = gl { web.size }
            command("এটা বড় করো")
            check(gl { web.size > size })
            command("আগের মতো করো")
            check(gl { web.size == size })
            command("Tilt it toward me")
            check(gl { web.panel.pitchTrim != 0 })
            command("Reset tilt")
            check(gl { web.panel.pitchTrim == 0 })
            command("Open browser")
            val browser = gl { (field(scene, "windows") as List<*>).filterIsInstance<WebWindow>()
                .single { it.title == "Browser" } }
            check(!web.closed)
            command("Put Browser beside YouTube")
            check(gl { browser.panel.targetYaw != web.panel.targetYaw })
            command("Show numbers")
            check(gl { field(scene, "numbersVisible") == true })
            command("1")
            check(gl { field(scene, "numbersVisible") == false && field(scene, "focused") === web })
            command("Type hello world")
            check(gl { field(scene, "voiceDictationDraft") == "hello world" })
            command("Delete the last word")
            check(gl { field(scene, "voiceDictationDraft") == "hello " })
            command("Discard text")
            check(gl { field(scene, "voiceDictationDraft") == null })
            val webPose = gl { web.panel.targetPos.copyOf() }
            command("Arrange windows")
            command("Undo")
            check(gl { web.panel.targetPos.contentEquals(webPose) })
            command("Close browser")
            check(gl { browser.closed && !web.closed })
            command("Close YouTube")
            check(gl { web.closed })
            command("Open Settings")
            check(gl { field(scene, "homeVisible") == true })
            command("Search apps for clock")
            check(gl { field(scene, "appQuery") == "clock" })
            report.appendLine("PASS world, blend, web, place-beside, tilt, numbers, dictation, and close")
            val movie = File(targetContext.cacheDir, "voice-test.mp4")
            if (movie.exists()) {
                gl { scene.openMovie(Uri.fromFile(movie), "Voice test") }
                val player = gl { field(scene, "movieWindow") as MovieWindow }
                await("movie") { player.playing }
                gl {
                    player.touchDown(.5f, .5f, true)
                    player.touchMove(.5f, .25f)
                    player.touchUp(allowTap = false)
                    player.touchDown(.5f, .5f, true)
                    player.touchCancel()
                }
                waitForIdleSync()
                check(player.playing) { "Swipe or tracking loss paused the movie" }
                command("Pause video")
                await("pause") { !player.playing }
                command("Switch to 3D side by side")
                check(gl { player.formatLabel() == "3D SBS" })
                command("Switch to 2D")
                check(gl { player.formatLabel() == "Flat" })
                command("Rewind 10 seconds, then set speed to 1.5x")
                check(gl { player.speedLabel() == "1.5×" })
                command("ভিডিও চালাও")
                await("resume") { player.playing }
                gl { scene.close(player) }
                report.appendLine("PASS local movie format, compound seek+speed, pause and resume")
            }
        } finally {
            runOnMainSync { activity?.finish() }
            prefs.tutorialDone = saved[0]
            prefs.room = saved[1]
            prefs.stereo = saved[2]
            prefs.hands = saved[3]
            prefs.worldMuted = saved[4]
            prefs.environment = world
            prefs.blendKind = blend
        }
    }
}
