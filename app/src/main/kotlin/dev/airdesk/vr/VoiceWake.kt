package dev.airdesk.vr

import java.text.Normalizer

/** Accept only an utterance that starts with the greeting and name. Keep the original command. */
internal object VoiceWake {
    const val ARMED = "Say “Hey VYRA”"

    private val phrase = Regex(
        """^[\s\p{P}]*(?:hey|hi|হে|হেই|হাই)[\s\p{P}]+""" +
            """(?:vyra|vira|vera|vaira|vyrah|ভাইরা|ভায়রা|ভিরা|ভীরা|ভেরা|ভিডড়া)""" +
            """(?=$|[\s\p{P}])[\s\p{P}]*""",
        RegexOption.IGNORE_CASE,
    )

    /** null ignores background speech, an empty command waits for the next utterance. */
    fun command(text: String): String? {
        val normalized = Normalizer.normalize(text, Normalizer.Form.NFC)
        val match = phrase.find(normalized) ?: return null
        return normalized.substring(match.range.last + 1).trim()
    }
}
