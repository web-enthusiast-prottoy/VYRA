package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NeuralSpeechTest {
    @get:Rule val temp = TemporaryFolder()

    @Test
    fun normalizesDynamicRepliesAndRejectsUnsupportedText() {
        assertEquals("volume forty five percent", NeuralSpeech.normalize("Volume 45%"))
        assertEquals("speed one point five", NeuralSpeech.normalize("Speed 1.5"))
        assertEquals("one hundred", NeuralSpeech.normalize("100"))
        assertNull(NeuralSpeech.normalize("বাংলা"))
        assertNull(NeuralSpeech.normalize("12345"))
        assertNull(NeuralSpeech.normalize(" "))
    }

    @Test
    fun looksUpWordsAndUsesKnownAppPronunciationOrFallsBack() {
        val lexicon = temp.newFile().apply {
            writeText("""
                {
                "opening": "ˈOpənɪŋ",
                "ready": "ɹˈɛdi"
                }
            """.trimIndent())
        }
        assertEquals("ˈOpənɪŋ jˈutˌub.", NeuralSpeech.phonemes("Opening YouTube", lexicon))
        assertEquals("vˈIɹə, ɹˈɛdi?", NeuralSpeech.phonemes("VYRA, ready?", lexicon))
        assertNull(NeuralSpeech.phonemes("Opening unknownapp", lexicon))
    }

    @Test
    fun trimsFinalPauseAndFadesPcmWithoutClipping() {
        val pcm = NeuralSpeech.pcm(FloatArray(600) { if (it % 2 == 0) 1.2f else -1.2f }, longArrayOf(2, 4))
        assertEquals(300, pcm.size)
        assertEquals(0, pcm.first().toInt())
        assertEquals(0, pcm.last().toInt())
        assertTrue(pcm.maxOrNull()!! in 30_000..31_000)
        assertTrue(pcm.minOrNull()!! in -31_000..-30_000)
    }
}
