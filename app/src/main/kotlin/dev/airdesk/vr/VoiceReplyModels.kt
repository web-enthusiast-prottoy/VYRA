package dev.airdesk.vr

import android.content.Context
import java.io.File

/** KittenTTS 2 Nano (Apache 2.0). The model, style vectors and pronunciation data share one revision. */
internal object VoiceReplyModels {
    private const val BASE = "https://huggingface.co/KittenML/kitten-tts-2-nano/resolve/" +
        "0843ae614780b04e4260c91b601e374c4b81250d/"
    const val MODEL = "kitten_tts_2_nano_en_int4.onnx"
    const val VOICES = "voices_en.npz"
    const val LEXICON = "cmu_misaki_us.json"
    const val VOCAB = "vocab.json"

    private fun file(name: String, size: Long, hash: String) =
        VoiceModels.Model(name, size, size, hash, gzip = false)

    private val files = listOf(
        file(MODEL, 8_832_023, "f6a5c905c0cdc079c224dd569e934dd7aa1a3fd10b045624b34d3128779c21c2"),
        file(VOICES, 5_224_846, "8dd673489b0130f23dd32d8c8b7cd49cf454cad029eaa6f0cd8c0f386c374e3e"),
        file(LEXICON, 3_418_388, "ae564e1a76df3501058a5ec99d135d016759c9475042fb6c3811374daee1ef04"),
        file(VOCAB, 1_313, "f96ba7baac25095152c28d9d23bca33685cd7411aad802f9fb1c9a3d2b06d046"),
    )
    val downloadBytes = files.sumOf { it.size }

    fun dir(context: Context) = File(context.noBackupFilesDir, "voice-replies")
    fun installed(dir: File) = VoiceModels.installed(dir, files)
    fun remove(dir: File) = dir.deleteRecursively()

    fun install(dir: File, cancelled: () -> Boolean, progress: (Int) -> Unit) {
        VoiceModels.install(dir, files, { name ->
            val path = if (name == LEXICON) "g2p/$name" else name
            VoiceModels.openUrl(BASE + path)
        }, cancelled, progress)
    }
}

internal object VoiceReplyDownloads : VoiceDownloader(VoiceReplyModels::installed, VoiceReplyModels::install)
