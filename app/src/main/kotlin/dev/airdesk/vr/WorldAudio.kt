package dev.airdesk.vr

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Real-time procedural stereo ambient soundscape synthesizer for VYRA worlds.
 * Runs in pure Kotlin float math so [render] can also be tested deterministically on the JVM.
 */
class WorldSoundEngine(val sampleRate: Int = DEFAULT_SAMPLE_RATE) {
    @Volatile private var targetKind = -1
    @Volatile private var targetGain = 0f
    @Volatile private var muted = false

    private var activeKind = -1
    private var crossfadeGain = 0f
    private var masterGain = 0f
    private var muteEnv = 1f

    // SplitMix/xorshift PRNG state per channel
    private var rngL = 0x9E3779B9L
    private var rngR = 0x7F4A7C15L

    // Pink-noise Voss / 3-pole Paul Kellet filters L/R
    private val bL = FloatArray(4)
    private val bR = FloatArray(4)

    // Resonant sweeping wind & water filter states L/R
    private var lpL = 0f; private var bpL = 0f
    private var lpR = 0f; private var bpR = 0f
    private var loL = 0f; private var loR = 0f

    // LFO & harmonic phases (radians or 0..1 cycles)
    private var tSec = 0.0
    private var p0 = 0.0
    private var p1 = 0.0
    private var p2 = 0.0
    private var p3 = 0.0

    // Transient droplet / bird / chime voice states
    private var pingFreq = 900f
    private var pingEnv = 0f
    private var pingPhase = 0.0
    private var pingPan = 0.5f
    private var pingCountdown = 24000

    private var birdFreq = 2200f
    private var birdEnv = 0f
    private var birdPhase = 0.0
    private var birdSlide = 0f
    private var birdPan = 0.5f
    private var birdCountdown = 48000

    fun setState(kind: Int, level: Float, mute: Boolean) {
        val validKind = if (kind == Environment.CAMERA || kind !in 0..Environment.MAX_KIND) -1 else kind
        targetKind = validKind
        targetGain = if (validKind < 0) 0f else level.coerceIn(0f, 1f)
        muted = mute
    }

    val isSilent: Boolean
        get() = targetGain <= 0.0005f && masterGain <= 0.0005f && (!muted || muteEnv <= 0.0005f) ||
            (muted && muteEnv <= 0.0005f && masterGain <= 0.0005f)

    val shouldSleep: Boolean
        get() = (targetGain <= 0.0005f || muted) && (masterGain <= 0.0005f || muteEnv <= 0.0005f)

    private fun nextWhite(left: Boolean): Float {
        var x = if (left) rngL else rngR
        x = x xor (x shl 13)
        x = x xor (x ushr 17)
        x = x xor (x shl 5)
        if (left) rngL = x else rngR = x
        return ((x and 0xFFFFL).toFloat() / 32768f) - 1f
    }

    private fun nextPink(w: Float, b: FloatArray): Float {
        b[0] = 0.99765f * b[0] + w * 0.0990460f
        b[1] = 0.96300f * b[1] + w * 0.2965164f
        b[2] = 0.57000f * b[2] + w * 1.0526913f
        val out = b[0] + b[1] + b[2] + w * 0.1848f
        b[3] = w * 0.055f
        return (out + b[3]) * 0.18f
    }

    private fun resonant(x: Float, fCutHz: Float, damp: Float, left: Boolean): Float {
        val f = (2f * sin((PI * fCutHz.coerceIn(60f, sampleRate * 0.35f) / sampleRate))).toFloat()
        var lp = if (left) lpL else lpR
        var bp = if (left) bpL else bpR
        lp += f * bp
        val hp = x - lp - damp * bp
        bp += f * hp
        if (!lp.isFinite()) lp = 0f
        if (!bp.isFinite()) bp = 0f
        if (left) { lpL = lp; bpL = bp } else { lpR = lp; bpR = bp }
        return bp
    }

    /** Renders stereo interleaved 16-bit PCM into [out] (length = frames * 2). */
    fun render(out: ShortArray, frames: Int = out.size / 2) {
        val invSr = 1.0 / sampleRate
        val envStep = (1f / (sampleRate * 0.45f))
        val muteStep = (1f / (sampleRate * 0.20f))

        for (i in 0 until frames) {
            val wantedKind = targetKind
            if (activeKind != wantedKind) {
                crossfadeGain = (crossfadeGain - envStep * 1.5f).coerceAtLeast(0f)
                if (crossfadeGain <= 0f) {
                    activeKind = wantedKind
                    lpL = 0f; bpL = 0f; lpR = 0f; bpR = 0f
                    pingEnv = 0f; birdEnv = 0f
                }
            } else {
                crossfadeGain = (crossfadeGain + envStep).coerceAtMost(1f)
            }

            val goalMaster = if (activeKind < 0) 0f else targetGain
            masterGain += (goalMaster - masterGain) * (envStep * 4f)
            val goalMute = if (muted) 0f else 1f
            muteEnv += (goalMute - muteEnv) * (muteStep * 6f)

            val g = (crossfadeGain * masterGain * muteEnv * AMBIENT_CEILING).coerceIn(0f, 1f)
            if (g <= 0.00005f) {
                out[i * 2] = 0
                out[i * 2 + 1] = 0
                tSec += invSr
                continue
            }

            val wL = nextWhite(true)
            val wR = nextWhite(false)
            val pkL = nextPink(wL, bL)
            val pkR = nextPink(wR, bR)
            loL += (pkL - loL) * 0.012f
            loR += (pkR - loR) * 0.012f

            var l = 0f
            var r = 0f
            val t = tSec.toFloat()

            when (activeKind) {
                0 -> {
                    // Lake: slow rhythmic shore waves + delicate droplets + calm alpine air
                    val waveL = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 0.42f))
                    val waveR = 0.35f + 0.65f * (0.5f + 0.5f * sin(t * 0.42f + 0.9f))
                    val surfL = resonant(pkL, 260f + 220f * waveL, 0.72f, true)
                    val surfR = resonant(pkR, 270f + 220f * waveR, 0.72f, false)
                    val drop = stepPing(950f, 1650f, 0.9994f, invSr, 14000, 42000)
                    l = surfL * (0.55f + 0.45f * waveL) + loL * 0.35f + drop * (1f - pingPan) * 0.32f
                    r = surfR * (0.55f + 0.45f * waveR) + loR * 0.35f + drop * pingPan * 0.32f
                }
                1 -> {
                    // Moon: serene deep cosmic drone (C2, G2, D3, G3) + soft solar wind whisper
                    p0 = (p0 + 65.41 * invSr) % 1.0
                    p1 = (p1 + 98.18 * invSr) % 1.0
                    p2 = (p2 + 146.83 * invSr) % 1.0
                    p3 = (p3 + 196.40 * invSr) % 1.0
                    val swell = 0.75f + 0.25f * sin(t * 0.28f)
                    val subL = (sin(p0 * TWO_PI) * 0.40 + sin(p1 * TWO_PI) * 0.28 + sin(p2 * TWO_PI + 0.4) * 0.16).toFloat()
                    val subR = (sin(p0 * TWO_PI + 0.3) * 0.40 + sin(p1 * TWO_PI + 0.7) * 0.28 + sin(p3 * TWO_PI) * 0.15).toFloat()
                    val airyL = resonant(pkL, 420f + 160f * sin(t * 0.19f), 0.65f, true)
                    val airyR = resonant(pkR, 440f + 160f * cos(t * 0.17f), 0.65f, false)
                    val chime = stepPing(1100f, 1950f, 0.99972f, invSr, 36000, 95000)
                    l = subL * 0.34f * swell + airyL * 0.22f + chime * (1f - pingPan) * 0.18f
                    r = subR * 0.34f * swell + airyR * 0.22f + chime * pingPan * 0.18f
                }
                2 -> {
                    // Dunes: sweeping desert canyon gusts + dry drifting sand hiss
                    val gustL = 0.5f + 0.5f * sin(t * 0.31f + sin(t * 0.13f))
                    val gustR = 0.5f + 0.5f * cos(t * 0.27f + sin(t * 0.11f))
                    val windL = resonant(pkL, 210f + 470f * gustL, 0.34f, true)
                    val windR = resonant(pkR, 230f + 450f * gustR, 0.34f, false)
                    val sandL = (wL - loL) * 0.08f * (0.4f + 0.6f * gustL)
                    val sandR = (wR - loR) * 0.08f * (0.4f + 0.6f * gustR)
                    l = windL * (0.48f + 0.45f * gustL) + sandL + loL * 0.25f
                    r = windR * (0.48f + 0.45f * gustR) + sandR + loR * 0.25f
                }
                4 -> {
                    // Forest: leafy canopy rustle + forest brook droplets + woodland songbirds
                    val canopy = 0.55f + 0.45f * sin(t * 0.47f)
                    val leafL = resonant(pkL, 620f + 360f * canopy, 0.60f, true)
                    val leafR = resonant(pkR, 640f + 340f * canopy, 0.60f, false)
                    val brook = stepPing(780f, 1520f, 0.9990f, invSr, 6000, 19000)
                    val bird = stepBird(invSr, 2100f, 3200f, 38000, 105000)
                    l = leafL * 0.50f + loL * 0.35f + brook * (1f - pingPan) * 0.22f + bird * (1f - birdPan) * 0.24f
                    r = leafR * 0.50f + loR * 0.35f + brook * pingPan * 0.22f + bird * birdPan * 0.24f
                }
                5 -> {
                    // Meadow: rolling grassy gusts + sunlit warmth + cheerful meadow birds
                    val breezeL = 0.5f + 0.5f * sin(t * 0.55f)
                    val breezeR = 0.5f + 0.5f * sin(t * 0.55f + 1.1f)
                    val grassL = resonant(pkL, 480f + 460f * breezeL, 0.68f, true)
                    val grassR = resonant(pkR, 510f + 440f * breezeR, 0.68f, false)
                    val bird = stepBird(invSr, 2350f, 3550f, 30000, 82000)
                    p0 = (p0 + 196.0 * invSr) % 1.0
                    val hum = (sin(p0 * TWO_PI) * 0.04).toFloat()
                    l = grassL * (0.45f + 0.40f * breezeL) + loL * 0.24f + bird * (1f - birdPan) * 0.26f + hum
                    r = grassR * (0.45f + 0.40f * breezeR) + loR * 0.24f + bird * birdPan * 0.26f + hum
                }
                6 -> {
                    // Rocks: rugged coastal stone wind + slow rolling ocean surf swell
                    val surf = 0.30f + 0.70f * (0.5f + 0.5f * sin(t * 0.24f))
                    val stoneL = resonant(pkL, 290f + 330f * (0.5f + 0.5f * sin(t * 0.37f)), 0.40f, true)
                    val stoneR = resonant(pkR, 310f + 310f * (0.5f + 0.5f * cos(t * 0.33f)), 0.40f, false)
                    l = stoneL * 0.55f + loL * (0.40f + 0.55f * surf)
                    r = stoneR * 0.55f + loR * (0.40f + 0.55f * surf)
                }
                7 -> {
                    // Winter night: crisp cold breeze + quiet river water under bridge + frost chimes
                    val chill = 0.5f + 0.5f * sin(t * 0.29f)
                    val airL = resonant(pkL, 350f + 220f * chill, 0.48f, true)
                    val airR = resonant(pkR, 370f + 210f * (1f - chill), 0.48f, false)
                    val iceChime = stepPing(1280f, 2320f, 0.99968f, invSr, 26000, 74000)
                    p0 = (p0 + 110.0 * invSr) % 1.0
                    val warmth = (sin(p0 * TWO_PI) * 0.05).toFloat()
                    l = airL * 0.45f + loL * 0.30f + iceChime * (1f - pingPan) * 0.22f + warmth
                    r = airR * 0.45f + loR * 0.30f + iceChime * pingPan * 0.22f + warmth
                }
                else -> {
                    // Open sky (kind == 8): wide soaring stratosphere wind + warm sunlit chord
                    val drift = 0.5f + 0.5f * sin(t * 0.22f)
                    val skyL = resonant(pkL, 380f + 280f * drift, 0.78f, true)
                    val skyR = resonant(pkR, 400f + 260f * (1f - drift), 0.78f, false)
                    p0 = (p0 + 130.81 * invSr) % 1.0
                    p1 = (p1 + 196.00 * invSr) % 1.0
                    p2 = (p2 + 246.94 * invSr) % 1.0
                    val chord = (sin(p0 * TWO_PI) * 0.16 + sin(p1 * TWO_PI) * 0.12 + sin(p2 * TWO_PI) * 0.08).toFloat()
                    l = skyL * 0.42f + loL * 0.24f + chord
                    r = skyR * 0.42f + loR * 0.24f + chord
                }
            }

            out[i * 2] = (tanh((l * g).toDouble()) * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            out[i * 2 + 1] = (tanh((r * g).toDouble()) * Short.MAX_VALUE).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            tSec += invSr
        }
    }

    private fun stepPing(
        fMin: Float, fMax: Float, decay: Float, invSr: Double, minWait: Int, maxWait: Int,
    ): Float {
        if (--pingCountdown <= 0) {
            val u0 = (nextWhite(true) + 1f) * 0.5f
            val u1 = (nextWhite(false) + 1f) * 0.5f
            pingFreq = fMin + (fMax - fMin) * u0
            pingPan = u1.coerceIn(0.1f, 0.9f)
            pingEnv = 0.85f
            pingPhase = 0.0
            pingCountdown = minWait + ((maxWait - minWait) * ((u0 + u1) * 0.5f)).toInt()
        }
        if (pingEnv <= 0.0005f) return 0f
        pingPhase = (pingPhase + pingFreq * invSr) % 1.0
        pingEnv *= decay
        return (sin(pingPhase * TWO_PI) * pingEnv).toFloat()
    }

    private fun stepBird(
        invSr: Double, fMin: Float, fMax: Float, minWait: Int, maxWait: Int,
    ): Float {
        if (--birdCountdown <= 0) {
            val u0 = (nextWhite(true) + 1f) * 0.5f
            val u1 = (nextWhite(false) + 1f) * 0.5f
            birdFreq = fMin + (fMax - fMin) * u0
            birdSlide = (u1 - 0.35f) * 900f
            birdPan = (0.15f + 0.70f * u1)
            birdEnv = 1f
            birdPhase = 0.0
            birdCountdown = minWait + ((maxWait - minWait) * u0).toInt()
        }
        if (birdEnv <= 0.001f) return 0f
        val progress = 1f - birdEnv
        val mod = 1f + 0.06f * sin(progress * 42f)
        val curF = (birdFreq + birdSlide * progress) * mod
        birdPhase = (birdPhase + curF.coerceIn(900f, 5200f) * invSr) % 1.0
        birdEnv *= 0.99925f
        val attack = exp(-((0.06f - progress).coerceAtLeast(0f)) * 45f)
        return (sin(birdPhase * TWO_PI) * birdEnv * attack).toFloat()
    }

    companion object {
        const val DEFAULT_SAMPLE_RATE = 32000
        private const val TWO_PI = 2.0 * PI
        private const val AMBIENT_CEILING = 0.36f
    }
}

/** Background Android AudioTrack driver streaming procedural spatial world audio cleanly across lifecycle events. */
class WorldAudio {
    val engine = WorldSoundEngine()
    private val wake = Object()
    @Volatile private var alive = true
    @Volatile private var paused = false
    @Volatile private var ducked = false
    @Volatile private var lastKind = -1
    @Volatile private var lastLevel = 0f
    @Volatile private var lastMuted = false

    private val thread = Thread({
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND)
        val sr = engine.sampleRate
        val minBytes = AudioTrack.getMinBufferSize(sr, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        val bufFrames = maxOf(minBytes / 4, 1024)
        val pcm = ShortArray(bufFrames * 2)
        val track = runCatching {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sr)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .build()
                )
                .setBufferSizeInBytes(bufFrames * 4 * 2)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }.onFailure { Log.w("VYRA", "WorldAudio track init failed", it) }.getOrNull() ?: return@Thread

        var playing = false
        try {
            while (alive) {
                val silent = paused || engine.shouldSleep
                if (silent) {
                    if (playing) {
                        engine.render(pcm, bufFrames)
                        runCatching {
                            track.write(pcm, 0, pcm.size)
                            track.pause()
                            track.flush()
                        }
                        playing = false
                    }
                    synchronized(wake) {
                        if (alive && (paused || engine.shouldSleep)) wake.wait(500L)
                    }
                    continue
                }
                if (!playing) {
                    runCatching { track.play() }
                    playing = true
                }
                engine.render(pcm, bufFrames)
                val wrote = track.write(pcm, 0, pcm.size)
                if (wrote < 0) Thread.sleep(20L)
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.w("VYRA", "WorldAudio loop stopped", t)
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
        }
    }, "VYRA-WorldAudio").apply { isDaemon = true; start() }

    fun setWorld(kind: Int, level: Float, muted: Boolean) {
        lastKind = kind
        lastLevel = level
        lastMuted = muted
        engine.setState(kind, if (ducked) level * 0.2f else level, muted)
        synchronized(wake) { wake.notifyAll() }
    }

    fun setDucked(duck: Boolean) {
        if (ducked == duck) return
        ducked = duck
        engine.setState(lastKind, if (duck) lastLevel * 0.2f else lastLevel, lastMuted)
        synchronized(wake) { wake.notifyAll() }
    }

    fun onPause() {
        paused = true
        synchronized(wake) { wake.notifyAll() }
    }

    fun onResume() {
        paused = false
        synchronized(wake) { wake.notifyAll() }
    }

    fun release() {
        alive = false
        paused = true
        synchronized(wake) { wake.notifyAll() }
        thread.interrupt()
    }
}
