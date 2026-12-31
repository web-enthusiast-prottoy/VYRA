package dev.airdesk.vr

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Automatic GitHub Releases OTA updater for web-enthusiast-prottoy/VYRA.
 * Automatically downloads newer APKs and installs silently via ShellService when Wireless Debugging /
 * Shizuku is active, or launches the 1-tap system FileProvider installer otherwise.
 */
object GitHubUpdater {
    private const val TAG = "VyraUpdater"
    private const val REPO = "web-enthusiast-prottoy/VYRA"
    private const val WEB_LATEST_URL = "https://github.com/$REPO/releases/latest"
    private const val WEB_TAG_BASE = "https://github.com/$REPO/releases/tag/"
    private const val WEB_ASSETS_BASE = "https://github.com/$REPO/releases/expanded_assets/"
    private const val LATEST_URL = "https://api.github.com/repos/$REPO/releases/latest"
    private const val LIST_URL = "https://api.github.com/repos/$REPO/releases?per_page=5"
    private const val AUTO_CHECK_COOLDOWN_MS = 15 * 60 * 1000L

    data class ReleaseInfo(
        val tag: String,
        val notes: String,
        val htmlUrl: String,
        val apkName: String,
        val apkUrl: String,
        val apkBytes: Long,
    )

    sealed class Status {
        data object Idle : Status()
        data object Checking : Status()
        data class UpToDate(val version: String) : Status()
        data class Downloading(val tag: String, val percent: Int) : Status()
        data class Installing(val tag: String) : Status()
        data class ReadyToInstall(val release: ReleaseInfo, val file: File, val message: String) : Status()
        data class Failed(val message: String) : Status()
    }

    private val io = Executors.newSingleThreadExecutor()
    private val busy = AtomicBoolean(false)
    @Volatile var currentStatus: Status = Status.Idle
        private set

    fun maybeAutoCheck(context: Context, prefs: Prefs, shell: IShellService?, onUpdate: (Status) -> Unit) {
        if (!prefs.autoUpdate) return
        val now = System.currentTimeMillis()
        if (now - prefs.lastUpdateCheckMs < AUTO_CHECK_COOLDOWN_MS) return
        checkAndUpdate(context, prefs, shell, manual = false, onUpdate = onUpdate)
    }

    fun checkAndUpdate(
        context: Context,
        prefs: Prefs,
        shell: IShellService?,
        manual: Boolean,
        onUpdate: (Status) -> Unit,
    ) {
        if (!busy.compareAndSet(false, true)) return
        val app = context.applicationContext
        fun emit(s: Status) {
            currentStatus = s
            onUpdate(s)
        }
        io.execute {
            try {
                emit(Status.Checking)
                prefs.lastUpdateCheckMs = System.currentTimeMillis()
                val release = fetchLatestRelease()
                if (release == null) {
                    emit(if (manual) Status.UpToDate(BuildConfig.VERSION_NAME) else Status.Idle)
                    return@execute
                }
                if (!isNewerVersion(release.tag, BuildConfig.VERSION_NAME)) {
                    emit(Status.UpToDate(BuildConfig.VERSION_NAME))
                    return@execute
                }
                val file = downloadApk(app, release) { pct ->
                    emit(Status.Downloading(release.tag, pct))
                }
                if (file == null || !file.isFile || file.length() < 1024L) {
                    emit(Status.Failed("Couldn't download update ${release.tag}"))
                    return@execute
                }
                emit(Status.Installing(release.tag))
                val silentError = installViaShell(shell, file)
                if (silentError == null && shell != null) {
                    // ShellService started pm install + relaunch cleanly.
                    return@execute
                }
                if (!manual && !prefs.autoUpdate) {
                    emit(Status.ReadyToInstall(release, file, "Update ${release.tag} downloaded"))
                    return@execute
                }
                val reason = if (silentError != null) "Tap to update (${silentError.take(40)})" else "Update ${release.tag} ready"
                emit(Status.ReadyToInstall(release, file, reason))
                launchSystemInstaller(app, file)
            } catch (e: Exception) {
                Log.w(TAG, "update check failed", e)
                emit(if (manual) Status.Failed("Update check failed: ${e.message ?: e.javaClass.simpleName}") else Status.Idle)
            } finally {
                busy.set(false)
            }
        }
    }

    private fun installViaShell(shell: IShellService?, file: File): String? {
        if (shell == null) return null
        return try {
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use { pfd ->
                shell.installApk(pfd, file.length())
            }
        } catch (e: Exception) {
            Log.w(TAG, "shell install failed", e)
            e.message ?: "shell install error"
        }
    }

    fun launchSystemInstaller(context: Context, file: File): Boolean {
        if (!file.isFile) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val perm = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { context.startActivity(perm) }
            return false
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching { context.startActivity(intent); true }.getOrDefault(false)
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        fetchLatestFromWeb()?.let { return it }
        val latest = httpGet(LATEST_URL)?.let(::parseReleaseObject)
        if (latest != null) return latest
        val listText = httpGet(LIST_URL) ?: return null
        return parseReleasesArray(listText)
    }

    private fun fetchLatestFromWeb(): ReleaseInfo? {
        val tag = resolveLatestTagRedirect() ?: return null
        val expanded = httpGet("$WEB_ASSETS_BASE${Uri.encode(tag)}", accept = "text/html")
        if (expanded != null) {
            parseExpandedAssetsHtml(tag, expanded)?.let { return it }
        }
        val expectedName = "vyra-$tag.apk"
        val expectedUrl = "https://github.com/$REPO/releases/download/$tag/$expectedName"
        if (urlExists(expectedUrl)) {
            return ReleaseInfo(tag, "", "$WEB_TAG_BASE$tag", expectedName, expectedUrl, 0L)
        }
        return null
    }

    private fun resolveLatestTagRedirect(): String? {
        val conn = (URL(WEB_LATEST_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 7000
            readTimeout = 10_000
            instanceFollowRedirects = false
            setRequestProperty("User-Agent", "VYRA/${BuildConfig.VERSION_NAME}")
        }
        return try {
            val code = conn.responseCode
            if (code in 300..399) {
                conn.getHeaderField("Location")?.let(::parseTagFromRedirectUrl)
            } else null
        } finally {
            conn.disconnect()
        }
    }

    private fun urlExists(url: String): Boolean {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "HEAD"
            connectTimeout = 7000
            readTimeout = 10_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VYRA/${BuildConfig.VERSION_NAME}")
        }
        return try {
            conn.responseCode in 200..299
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseTagFromRedirectUrl(location: String): String? {
        val clean = location.trim().substringBefore('?').substringBefore('#').trimEnd('/')
        val marker = "/releases/tag/"
        val idx = clean.indexOf(marker)
        if (idx < 0) return null
        val tag = clean.substring(idx + marker.length).trim()
        return tag.takeIf { it.isNotEmpty() && '/' !in it }
    }

    internal fun parseExpandedAssetsHtml(tag: String, html: String): ReleaseInfo? {
        val regex = Regex("""/$REPO/releases/download/([^/"\s]+)/([^/"\s]+\.apk)""", RegexOption.IGNORE_CASE)
        var fallback: Pair<String, String>? = null
        var chosen: Pair<String, String>? = null
        for (match in regex.findAll(html)) {
            val name = match.groupValues[2]
            val path = match.value
            val url = "https://github.com$path"
            if (name.contains("vyra", ignoreCase = true) || name.equals("app-debug.apk", ignoreCase = true)) {
                chosen = name to url
                break
            } else if (fallback == null) {
                fallback = name to url
            }
        }
        val asset = chosen ?: fallback ?: return null
        return ReleaseInfo(
            tag = tag,
            notes = "",
            htmlUrl = "$WEB_TAG_BASE$tag",
            apkName = asset.first,
            apkUrl = asset.second,
            apkBytes = 0L,
        )
    }

    private fun httpGet(url: String, accept: String = "application/vnd.github+json"): String? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 7000
            readTimeout = 10_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", accept)
            setRequestProperty("User-Agent", "VYRA/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (conn.responseCode !in 200..299) null
            else conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadApk(context: Context, release: ReleaseInfo, onProgress: (Int) -> Unit): File? {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        val safeTag = release.tag.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val dest = File(dir, "vyra-$safeTag.apk")
        if (dest.isFile && release.apkBytes > 0 && dest.length() == release.apkBytes) {
            onProgress(100)
            return dest
        }
        val part = File(dir, "vyra-$safeTag.apk.part")
        val conn = (URL(release.apkUrl).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "VYRA/${BuildConfig.VERSION_NAME}")
        }
        return try {
            if (conn.responseCode !in 200..299) return null
            val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkBytes
            var downloaded = 0L
            var lastEmit = 0L
            onProgress(0)
            conn.inputStream.use { input ->
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        downloaded += n
                        val now = SystemClock.uptimeMillis()
                        if (total > 0 && now - lastEmit > 160L) {
                            lastEmit = now
                            onProgress(((downloaded * 100L) / total).toInt().coerceIn(0, 99))
                        }
                    }
                    out.fd.sync()
                }
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) return null
            onProgress(100)
            dest
        } finally {
            conn.disconnect()
        }
    }

    internal fun parseReleasesArray(jsonText: String): ReleaseInfo? {
        val list = JsonMini.parse(jsonText) as? List<*> ?: return null
        for (item in list) {
            @Suppress("UNCHECKED_CAST")
            val obj = item as? Map<String, Any?> ?: continue
            val info = parseReleaseObject(obj)
            if (info != null) return info
        }
        return null
    }

    internal fun parseReleaseObject(jsonText: String): ReleaseInfo? {
        @Suppress("UNCHECKED_CAST")
        val obj = JsonMini.parse(jsonText) as? Map<String, Any?> ?: return null
        return parseReleaseObject(obj)
    }

    private fun parseReleaseObject(obj: Map<String, Any?>): ReleaseInfo? {
        if (obj["draft"] as? Boolean == true) return null
        val tag = (obj["tag_name"] as? String).orEmpty().trim()
        if (tag.isEmpty()) return null
        val assets = obj["assets"] as? List<*> ?: return null
        var fallback: Triple<String, String, Long>? = null
        var chosen: Triple<String, String, Long>? = null
        for (rawAsset in assets) {
            @Suppress("UNCHECKED_CAST")
            val a = rawAsset as? Map<String, Any?> ?: continue
            val name = (a["name"] as? String).orEmpty()
            val url = (a["browser_download_url"] as? String).orEmpty()
            val size = (a["size"] as? Number)?.toLong() ?: 0L
            if (!name.endsWith(".apk", ignoreCase = true) || url.isEmpty()) continue
            val triple = Triple(name, url, size)
            if (name.contains("vyra", ignoreCase = true) || name.equals("app-debug.apk", ignoreCase = true)) {
                chosen = triple
                break
            } else if (fallback == null) {
                fallback = triple
            }
        }
        val asset = chosen ?: fallback ?: return null
        return ReleaseInfo(
            tag = tag,
            notes = (obj["body"] as? String).orEmpty(),
            htmlUrl = (obj["html_url"] as? String).orEmpty(),
            apkName = asset.first,
            apkUrl = asset.second,
            apkBytes = asset.third,
        )
    }

    /** Minimal pure-Kotlin RFC 8259 JSON parser so release metadata parses cleanly on both Android and JVM tests. */
    private object JsonMini {
        fun parse(text: String): Any? = runCatching { Parser(text).readValue() }.getOrNull()

        private class Parser(private val s: String) {
            private var i = 0

            private fun skipWs() {
                while (i < s.length && s[i].isWhitespace()) i++
            }

            fun readValue(): Any? {
                skipWs()
                if (i >= s.length) return null
                return when (s[i]) {
                    '{' -> readObject()
                    '[' -> readArray()
                    '"' -> readString()
                    't' -> if (s.startsWith("true", i)) { i += 4; true } else null
                    'f' -> if (s.startsWith("false", i)) { i += 5; false } else null
                    'n' -> if (s.startsWith("null", i)) { i += 4; null } else null
                    else -> readNumber()
                }
            }

            private fun readObject(): Map<String, Any?> {
                i++ // '{'
                val map = LinkedHashMap<String, Any?>()
                skipWs()
                if (i < s.length && s[i] == '}') { i++; return map }
                while (i < s.length) {
                    skipWs()
                    val key = readString()
                    skipWs()
                    if (i < s.length && s[i] == ':') i++
                    map[key] = readValue()
                    skipWs()
                    if (i < s.length && s[i] == ',') { i++; continue }
                    if (i < s.length && s[i] == '}') { i++; break }
                    break
                }
                return map
            }

            private fun readArray(): List<Any?> {
                i++ // '['
                val list = ArrayList<Any?>()
                skipWs()
                if (i < s.length && s[i] == ']') { i++; return list }
                while (i < s.length) {
                    list += readValue()
                    skipWs()
                    if (i < s.length && s[i] == ',') { i++; continue }
                    if (i < s.length && s[i] == ']') { i++; break }
                    break
                }
                return list
            }

            private fun readString(): String {
                if (i >= s.length || s[i] != '"') return ""
                i++ // '"'
                val sb = StringBuilder()
                while (i < s.length) {
                    val ch = s[i++]
                    if (ch == '"') break
                    if (ch == '\\' && i < s.length) {
                        val esc = s[i++]
                        when (esc) {
                            '"', '\\', '/' -> sb.append(esc)
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> if (i + 4 <= s.length) {
                                sb.append(s.substring(i, i + 4).toInt(16).toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(ch)
                    }
                }
                return sb.toString()
            }

            private fun readNumber(): Number? {
                val start = i
                while (i < s.length && (s[i].isDigit() || s[i] in "-+.eE")) i++
                val raw = s.substring(start, i)
                return if ('.' in raw || 'e' in raw || 'E' in raw) raw.toDoubleOrNull() else raw.toLongOrNull()
            }
        }
    }

    /** Extracts numeric components from version strings like "v0.19", "0.18.2", or "v1.2-beta3". */
    internal fun parseVersionParts(version: String): List<Int> {
        val core = version.trim().removePrefix("v").removePrefix("V").substringBefore('-').substringBefore('+')
        val nums = Regex("\\d+").findAll(core).mapNotNull { it.value.toIntOrNull() }.toList()
        return nums
    }

    /** True when [remoteTag] represents a strictly newer version than [currentVersion]. */
    internal fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val r = parseVersionParts(remoteTag)
        val c = parseVersionParts(currentVersion)
        if (r.isEmpty() || c.isEmpty()) return false
        val len = maxOf(r.size, c.size)
        for (i in 0 until len) {
            val rv = r.getOrElse(i) { 0 }
            val cv = c.getOrElse(i) { 0 }
            if (rv != cv) return rv > cv
        }
        // A stable release should also reach testers on the same numbered preview.
        return currentVersion.endsWith("-preview") && '-' !in remoteTag
    }
}
