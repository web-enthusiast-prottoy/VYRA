package dev.airdesk.vr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceWakeTest {
    @Test fun greetingAloneWaitsForAnotherUtterance() {
        for (greeting in listOf("Hey VYRA", "Hey, Vira!", "Hi Vera.", "হে ভাইরা।", "হেই ভিরা!")) {
            assertEquals(greeting, "", VoiceWake.command(greeting))
        }
    }

    @Test fun immediateCommandPreservesPayload() {
        assertEquals("Open YouTube!", VoiceWake.command("Hey, Vira Open YouTube!"))
        assertEquals("search for A & B", VoiceWake.command("HEY VYRA: search for A & B"))
        assertEquals("চাঁদে নিয়ে যাও", VoiceWake.command("হেই ভায়রা, চাঁদে নিয়ে যাও"))
        assertEquals("ইউটিউব খোলো", VoiceWake.command("হে ভেরা। ইউটিউব খোলো"))
        assertEquals("Pause", VoiceWake.command("Hey Vyra, Pause"))
    }

    @Test fun backgroundSpeechNeverStartsACommand() {
        for (text in listOf("", "open YouTube", "Vyra", "hey", "they said hey Vyra", "hey virtual",
            "Hey Vyran", "হে", "ভাইরা", "ভিডিও চালাও", "কেউ বলল হেই ভিরা")) {
            assertNull(text, VoiceWake.command(text))
        }
    }
}
