package dev.airdesk.vr

import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.zip.GZIPInputStream
import kotlin.concurrent.thread

/** TinyASR model bundle at a fixed revision. Hashes and installed sizes cover the decompressed files. */
internal object VoiceModels {
    private const val BASE = "https://raw.githubusercontent.com/dkaraush/tinyasr/" +
        "c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/"

    internal data class Model(
        val name: String,
        val compressed: Long,
        val size: Long,
        val sha256: String,
        val gzip: Boolean = true,
    )

    private val models = listOf(
        Model("bn.tzf", 35_834_382, 40_115_488, "4ffebaba81f6b29ea4a17e36c7027469b582ef53bd813c640176db3418bb8d04"),
        Model("en-ru-uk.tzf", 33_400_935, 38_257_705, "78ab8bfdf294829dcc804ec9403283bb9ce4e69483ea59812c49ea5934b7ee69"),
        Model("tinylid.bin", 3_878_012, 4_443_098, "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc"),
        Model("silero_vad.onnx", 1_936_861, 2_204_103, "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    )
    val downloadBytes = models.sumOf { it.compressed }
    val installedBytes = models.sumOf { it.size }

    fun installed(dir: File, bundle: List<Model> = models) = bundle.all { model ->
        val file = File(dir, model.name)
        file.isFile && file.length() == model.size
    }

    fun install(
        dir: File,
        bundle: List<Model> = models,
        open: (String) -> InputStream = ::openModel,
        cancelled: () -> Boolean,
        progress: (Int) -> Unit,
    ) {
        val staging = File(dir.parentFile, "${dir.name}.part")
        if (!staging.deleteRecursively() || !staging.mkdirs()) throw IOException("Cannot prepare model storage")
        try {
            var downloaded = 0L
            val total = bundle.sumOf { it.compressed }
            for (model in bundle) {
                if (cancelled()) throw CancellationException()
                open(model.name).use { source ->
                    unpack(source, File(staging, model.name), model) { bytes ->
                        if (cancelled()) throw CancellationException()
                        progress(((downloaded + bytes) * 100 / total).toInt())
                    }
                }
                downloaded += model.compressed
            }
            // A cancelled or incomplete transfer can never publish individual model files.
            synchronized(this) {
                if (cancelled()) throw CancellationException()
                if (!dir.deleteRecursively() || !staging.renameTo(dir)) throw IOException("Cannot install models")
            }
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun openModel(name: String) = openUrl("$BASE$name.gz")

    fun openUrl(url: String): InputStream =
        URL(url).openConnection().apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept-Encoding", "identity")
        }.getInputStream()

    private fun unpack(source: InputStream, file: File, model: Model, progress: (Long) -> Unit) {
        val input = object : FilterInputStream(source) {
            var count = 0L
            private fun received(bytes: Int) {
                count += bytes
                if (count > model.compressed) throw IOException("Unexpected download size")
                progress(count)
            }

            override fun read(): Int = super.read().also { if (it >= 0) received(1) }

            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                val bytes = super.read(buffer, offset, length)
                if (bytes > 0) received(bytes)
                return bytes
            }
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var written = 0L
        val stream = if (model.gzip) GZIPInputStream(input, 64 * 1024) else input
        stream.use { data ->
            file.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val bytes = data.read(buffer)
                    if (bytes < 0) break
                    written += bytes
                    if (written > model.size) throw IOException("Unexpected model size")
                    digest.update(buffer, 0, bytes)
                    output.write(buffer, 0, bytes)
                }
            }
        }
        val hash = digest.digest().joinToString("") { "%02x".format(it) }
        if (input.count != model.compressed || written != model.size || hash != model.sha256) {
            throw IOException("Model verification failed")
        }
    }
}

/** A process-wide download survives configuration changes without retaining an activity. */
internal open class VoiceDownloader(
    private val installed: (File) -> Boolean,
    private val install: (File, () -> Boolean, (Int) -> Unit) -> Unit,
) {
    @Volatile var progress: Int? = null
        private set
    @Volatile var error: String? = null
        private set
    @Volatile var cancelling = false
        private set

    @Synchronized
    fun start(dir: File) {
        if (progress != null || installed(dir)) return
        cancelling = false
        error = null
        progress = 0
        thread(name = "VoiceModelDownload") {
            try {
                install(dir, { cancelling }) { percent ->
                    if (progress != percent) progress = percent
                }
            } catch (_: CancellationException) {
                // The staging directory has been discarded.
            } catch (e: IOException) {
                if (!cancelling) error = e.message ?: "Download failed"
            } finally {
                progress = null
            }
        }
    }

    fun cancel() {
        synchronized(VoiceModels) {
            cancelling = true
        }
    }
}

internal object VoiceDownloads : VoiceDownloader(
    { VoiceModels.installed(it) },
    { dir, cancelled, progress -> VoiceModels.install(dir, cancelled = cancelled, progress = progress) },
)
