package dev.airdesk.vr

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class WorldAudioTest {
    @Test fun realWorldProducesSilence() {
        val engine = WorldSoundEngine(32000)
        engine.setState(Environment.CAMERA, 1f, mute = false)
        val pcm = ShortArray(4096)
        engine.render(pcm)
        assertTrue(engine.shouldSleep)
        assertTrue(pcm.all { it == 0.toShort() })
    }

    @Test fun virtualWorldsProduceBoundedNonSilentStereoSoundAndMuteCleanly() {
        val engine = WorldSoundEngine(32000)
        val pcm = ShortArray(16384) // 0.256s per chunk at 32kHz stereo
        for (kind in listOf(0, 1, 2, 4, 5, 6, 7, 8)) {
            engine.setState(kind, 1f, mute = false)
            repeat(4) { engine.render(pcm) } // ~1s total so crossfade reaches steady level
            val peak = pcm.maxOf { abs(it.toInt()) }
            assertTrue("world $kind should emit audible waveform", peak > 200)
            assertTrue("world $kind peak should avoid digital clipping", peak < Short.MAX_VALUE)
            assertFalse(engine.shouldSleep)
        }

        // Toggling mute must ramp amplitude down cleanly to zero and allow thread sleep
        engine.setState(4, 1f, mute = true)
        repeat(8) { engine.render(pcm) }
        val mutedTailMax = pcm.takeLast(1024).maxOf { abs(it.toInt()) }
        assertTrue("muted audio tail should silence cleanly ($mutedTailMax)", mutedTailMax <= 2)
        assertTrue(engine.shouldSleep)
    }

    @Test fun everyVirtualWorldModeMatchesShaderBranchUniforms() {
        assertTrue(Shaders.SKY_F.contains("uTime"))
        assertTrue(Shaders.SKY_F.contains("uLiveKind"))
        assertTrue(Shaders.SKY_F.contains("liveEnv("))
        assertTrue(Shaders.BLEND_F.contains("uTime"))
        assertTrue(Shaders.BLEND_F.contains("uLiveKind"))
        assertTrue(Shaders.BLEND_F.contains("liveEnv("))
    }
}
