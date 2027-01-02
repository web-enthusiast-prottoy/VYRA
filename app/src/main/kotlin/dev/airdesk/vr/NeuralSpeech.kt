package dev.airdesk.vr

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.zip.ZipFile
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToInt

/** English command feedback for KittenTTS 2 Nano. Unsupported input falls back to Android TTS. */
internal object NeuralSpeech {
    const val SAMPLE_RATE = 24_000
    private val words = Regex("[a-z]+(?:'[a-z]+)?|[.,!?:;]")
    private val numbers = Regex("[0-9]+")
    private val decimal = Regex("(?<=\\d)\\.(?=\\d)")
    private val english = Regex("[a-z'.,!?:;\\s]+")
    private val pronunciations = mapOf(
        "vyra" to "vˈIɹə",
        "pc" to "pˌisˈi",
        "vr" to "vˌiˈɑɹ",
        "youtube" to "jˈutˌub",
        "wifi" to "wˈIfˌI",
    )
    private val units = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
        "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen", "nineteen")
    private val tens = listOf("", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety")

    private fun number(value: Int): String = when {
        value < 20 -> units[value]
        value < 100 -> tens[value / 10] + if (value % 10 == 0) "" else " " + units[value % 10]
        else -> units[value / 100] + " hundred" + if (value % 100 == 0) "" else " " + number(value % 100)
    }

    internal fun normalize(message: String): String? {
        if (message.isBlank() || message.length > 120) return null
        val text = message.lowercase().replace('’', '\'').replace('-', ' ')
            .replace("&", " and ").replace("%", " percent ")
            .replace(decimal, " point ")
        val result = numbers.replace(text) {
            val value = it.value.toIntOrNull()
            if (value != null && value <= 999) number(value) else it.value
        }
        return result.trim().takeIf { it.matches(english) }
    }

    internal fun phonemes(message: String, lexicon: File): String? {
        val text = normalize(message) ?: return null
        val tokens = words.findAll(text).map { it.value }.toList()
        val needed = tokens.filter { it.first().isLetter() }.toMutableSet()
        if (needed.isEmpty()) return null
        val dictionary = pronunciations.toMutableMap()
        needed.removeAll(dictionary.keys)
        // The pinned CMU file has one entry per line. Retain only the words of this reply.
        lexicon.useLines { lines ->
            for (line in lines) {
                if (needed.isEmpty()) break
                val end = line.indexOf('"', 1)
                if (end < 0) continue
                val key = line.substring(1, end)
                if (needed.remove(key)) dictionary[key] = line.substringAfter(": \"").substringBefore('"')
            }
        }
        if (needed.isNotEmpty()) return null
        return buildString {
            for (token in tokens) {
                if (token.first().isLetter()) {
                    if (isNotEmpty()) append(' ')
                    append(dictionary.getValue(token))
                } else append(token)
            }
            if (last() !in ".?!") append('.')
        }
    }

    fun synthesize(dir: File, message: String): ShortArray? {
        val phones = phonemes(message, File(dir, VoiceReplyModels.LEXICON)) ?: return null
        if (phones.length > 220) return null
        val vocab = JSONObject(File(dir, VoiceReplyModels.VOCAB).readText())
        // KittenTTS uses a leading zero, an end-of-utterance token and a final zero.
        val ids = LongArray(phones.length + 3)
        phones.forEachIndexed { index, ch -> ids[index + 1] = vocab.getLong(ch.toString()) }
        ids[ids.lastIndex - 1] = 10
        val style = style(File(dir, VoiceReplyModels.VOICES), ids.size - 1)
        val env = OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(2)
            env.createSession(File(dir, VoiceReplyModels.MODEL).absolutePath, options).use { session ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1, ids.size.toLong())).use { input ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(style), longArrayOf(1, 256)).use { vector ->
                        OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(1f)), longArrayOf(1)).use { speed ->
                            val inputs = mapOf("input_ids" to input, "style" to vector, "speed" to speed)
                            session.run(inputs).use { result ->
                                return pcm(result[0].value as FloatArray, result[1].value as LongArray)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun style(file: File, row: Int): FloatArray {
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("serena.npy")
            // The verified NumPy v1 file contains a 128-byte header, then 510 rows of 256 float32 values.
            check(entry.size == 128L + 510L * 256 * 4 && row in 0 until 510)
            DataInputStream(zip.getInputStream(entry)).use { input ->
                val offset = 128 + row * 256 * 4
                check(input.skipBytes(offset) == offset)
                val bytes = ByteArray(256 * 4)
                input.readFully(bytes)
                return FloatArray(256).also {
                    ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(it)
                }
            }
        }
    }

    internal fun pcm(wave: FloatArray, durations: LongArray): ShortArray {
        val frames = durations.sum()
        check(frames > 0 && durations.last() > 0 && wave.size in 1..SAMPLE_RATE * 12)
        val samplesPerFrame = (wave.size.toDouble() / frames).roundToInt()
        val end = wave.size - ((durations.last() - 1) * samplesPerFrame).toInt()
        check(end in 1..wave.size)
        val fade = minOf(120, end / 8)
        val peak = wave.maxOf { abs(it) }
        check(peak.isFinite() && peak > .001f)
        val scale = minOf(1.5f, .94f / peak)
        return ShortArray(end) { index ->
            val gain = if (fade == 0) 1f else minOf(index, end - index - 1, fade).toFloat() / fade
            (wave[index] * scale * gain * Short.MAX_VALUE).roundToInt().toShort()
        }
    }
}
