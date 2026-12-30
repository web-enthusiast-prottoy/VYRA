package dev.airdesk.vr

import kotlin.math.max
import kotlin.math.round

/**
 * Pure Kotlin wire protocol for Loomis-compatible H.264 TCP streaming AND
 * recognition of VYRA's 8-digit macOS companion pairing codes.
 */
object PcStreamProtocol {
    const val DEFAULT_PORT = 47777
    const val MAC_PORT = 8765
    const val USB_ALIAS = "usb"
    const val USB_HOST = "127.0.0.1"
    const val LOGICAL_LONG = 1440

    data class MacTarget(val code: String, val host: String?, val port: Int = MAC_PORT)

    fun isUsb(host: String) = host == USB_HOST

    /** Returns true when input is an 8-digit mac/VYRA.app pairing code (with optional wireless host). */
    fun isMacCode(input: String): Boolean = parseMacTarget(input) != null

    /**
     * Parses a Mac companion pairing string:
     * - `12345678` (auto USB or Wi-Fi Bonjour discovery)
     * - `12345678@192.168.1.20` or `12345678@192.168.1.20:8765`
     * - `192.168.1.20@12345678` or `12345678 192.168.1.20`
     */
    fun parseMacTarget(input: String): MacTarget? {
        val s = input.trim()
        if (s.isEmpty()) return null
        if (s.matches(Regex("[0-9]{8}"))) return MacTarget(code = s, host = null, port = MAC_PORT)
        val parts = when {
            s.count { it == '@' } == 1 -> s.split('@').map { it.trim() }
            Regex("\\s+").containsMatchIn(s) -> s.split(Regex("\\s+")).filter { it.isNotEmpty() }
            else -> return null
        }
        if (parts.size != 2) return null
        val (code, rawHost) = when {
            parts[0].matches(Regex("[0-9]{8}")) -> parts[0] to parts[1]
            parts[1].matches(Regex("[0-9]{8}")) -> parts[1] to parts[0]
            else -> return null
        }
        val parsedHost = parseHostOnly(rawHost, MAC_PORT) ?: return null
        return MacTarget(code = code, host = parsedHost.first, port = parsedHost.second)
    }

    val HELLO = byteArrayOf('V'.code.toByte(), 'S'.code.toByte(), 'C'.code.toByte(), '1'.code.toByte())

    fun parseAddress(input: String, defaultPort: Int = DEFAULT_PORT): Pair<String, Int>? {
        val s = input.trim()
        if (s.isEmpty() || parseMacTarget(s) != null) return null
        if (s.equals(USB_ALIAS, ignoreCase = true)) return USB_HOST to defaultPort
        return parseHostOnly(s, defaultPort)
    }

    private fun parseHostOnly(input: String, defaultPort: Int): Pair<String, Int>? {
        var s = input.trim()
        var port = defaultPort
        var bracketed = false
        if (s.startsWith("[")) {
            val close = s.indexOf(']')
            if (close < 0) return null
            val rest = s.substring(close + 1)
            if (rest.startsWith(":")) port = rest.substring(1).toIntOrNull() ?: return null
            else if (rest.isNotEmpty()) return null
            s = s.substring(1, close)
            bracketed = true
        } else if (s.count { it == ':' } == 1) {
            val host = s.substringBefore(':')
            port = s.substringAfter(':').toIntOrNull() ?: return null
            s = host
        }
        if (port !in 1..65535) return null
        val valid = s.isNotEmpty() && s.length <= 253 &&
            s.all { it.isLetterOrDigit() || it == '.' || it == '-' || it == '_' || (bracketed && it == ':') }
        return if (valid) s to port else null
    }

    fun logicalSize(width: Int, height: Int): Pair<Int, Int> {
        if (width <= 0 || height <= 0) return Window3D.LONG to Window3D.SHORT
        fun even(v: Float) = ((round(v).toInt() / 2) * 2).coerceAtLeast(2)
        return if (width >= height) LOGICAL_LONG to even(LOGICAL_LONG * height.toFloat() / width)
        else even(LOGICAL_LONG * width.toFloat() / height) to LOGICAL_LONG
    }

    fun nalType(header: Int) = header and 0x1f

    class Nal(val bytes: ByteArray, val offset: Int, val length: Int)

    fun findNal(data: ByteArray, type: Int, from: Int = 0, to: Int = data.size): Nal? {
        var i = from
        while (i + 3 <= to) {
            if (data[i].toInt() == 0 && data[i + 1].toInt() == 0) {
                val third = data[i + 2].toInt() and 0xff
                val code = when {
                    third == 1 -> 3
                    third == 0 && i + 4 <= to && (data[i + 3].toInt() and 0xff) == 1 -> 4
                    else -> 0
                }
                if (code != 0) {
                    val start = i + code
                    var end = start
                    while (end < to) {
                        if (end + 3 <= to && data[end].toInt() == 0 && data[end + 1].toInt() == 0 &&
                            ((data[end + 2].toInt() and 0xff) == 1 || ((data[end + 2].toInt() and 0xff) == 0 && end + 4 <= to && (data[end + 3].toInt() and 0xff) == 1))
                        ) break
                        end++
                    }
                    if (start < end && nalType(data[start].toInt() and 0xff) == type) return Nal(data, start, end - start)
                    i = if (end > i) end else i + 1
                    continue
                }
            }
            i++
        }
        return null
    }

    fun spsSize(nal: ByteArray, offset: Int = 0, length: Int = nal.size - offset): Int? {
        if (length < 4 || nalType(nal[offset].toInt() and 0xff) != 7) return null
        val rbsp = ByteArray(length - 1)
        var n = 0; var zeros = 0
        for (i in offset + 1 until offset + length) {
            val b = nal[i].toInt() and 0xff
            if (zeros >= 2 && b == 3) { zeros = 0; continue }
            rbsp[n++] = b.toByte()
            zeros = if (b == 0) zeros + 1 else 0
        }
        return try {
            val r = BitReader(rbsp, n)
            r.bits(8); r.bits(8); r.bits(8); r.ue()
            var chroma = 1; var separate = false
            val profile = rbsp[0].toInt() and 0xff
            if (profile in HIGH_PROFILES) {
                chroma = r.ue()
                if (chroma == 3) separate = r.bit() == 1
                r.ue(); r.ue(); r.bit()
                if (r.bit() == 1) {
                    val lists = if (chroma == 3) 12 else 8
                    for (i in 0 until lists) {
                        if (r.bit() == 1) {
                            val size = if (i < 6) 16 else 64
                            var last = 8; var next = 8
                            for (j in 0 until size) {
                                if (next != 0) { val delta = r.se(); next = (last + delta + 256) % 256 }
                                last = if (next == 0) last else next
                            }
                        }
                    }
                }
            }
            r.ue()
            when (r.ue()) {
                0 -> r.ue()
                1 -> { r.bit(); r.se(); r.se(); val cycle = r.ue(); for (i in 0 until cycle) r.se() }
            }
            r.ue(); r.bit()
            val mbW = r.ue() + 1; val mapH = r.ue() + 1
            val frameMbsOnly = r.bit()
            if (frameMbsOnly == 0) r.bit()
            r.bit()
            var cropL = 0; var cropR = 0; var cropT = 0; var cropB = 0
            if (r.bit() == 1) { cropL = r.ue(); cropR = r.ue(); cropT = r.ue(); cropB = r.ue() }
            if (r.failed) return null
            val subW = when { chroma == 0 || separate -> 1; chroma == 3 -> 1; chroma == 2 -> 2; else -> 2 }
            val subH = when { chroma == 0 || separate -> 1; chroma == 3 -> 1; chroma == 2 -> 1; else -> 2 }
            val cropUnitX = if (chroma == 0 || separate) 1 else subW
            val cropUnitY = (if (chroma == 0 || separate) 1 else subH) * (2 - frameMbsOnly)
            val width = mbW * 16 - cropUnitX * (cropL + cropR)
            val height = (2 - frameMbsOnly) * mapH * 16 - cropUnitY * (cropT + cropB)
            if (width in 16..8192 && height in 16..8192) width * 8192 + height else null
        } catch (e: IndexOutOfBoundsException) {
            null
        }
    }

    private val HIGH_PROFILES = setOf(100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135)

    private class BitReader(private val data: ByteArray, private val size: Int) {
        private var pos = 0
        var failed = false
            private set

        fun bit(): Int {
            if (pos >= size * 8) { failed = true; return 0 }
            val v = (data[pos ushr 3].toInt() ushr (7 - (pos and 7))) and 1
            pos++; return v
        }

        fun bits(count: Int): Int {
            var v = 0; repeat(count) { v = (v shl 1) or bit() }; return v
        }

        fun ue(): Int {
            var zeros = 0
            while (true) {
                if (pos >= size * 8 || zeros > 31) { failed = true; return 0 }
                if (bit() == 1) break
                zeros++
            }
            return if (zeros == 0) 0 else ((1 shl zeros) - 1) + bits(zeros)
        }

        fun se(): Int {
            val v = ue()
            return if (v and 1 == 1) (v + 1) / 2 else -(v / 2)
        }
    }
}

class AnnexBSplitter(private val onAccessUnit: (ByteArray) -> Unit) {
    private var buf = ByteArray(1 shl 16)
    private var len = 0; private var scan = 0
    private var nalStart = -1; private var nalCode = 3
    private var auStart = -1; private var firstVcl = false

    fun feed(data: ByteArray, off: Int = 0, count: Int = data.size) {
        if (len + count > buf.size) buf = buf.copyOf(max(buf.size * 2, len + count))
        System.arraycopy(data, off, buf, len, count)
        len += count
        parse(false)
    }

    fun flush() {
        parse(true)
        if (nalStart >= 0) { completeNal(len); nalStart = -1 }
        if (auStart >= 0) { emit(len); auStart = -1 }
        len = 0; scan = 0; nalStart = -1; auStart = -1; firstVcl = false
    }

    private fun parse(eof: Boolean) {
        while (true) {
            val sc = findStartCode(scan)
            if (sc < 0) {
                if (eof) return
                scan = max(scan, len - 3)
                peekNextNal()
                break
            }
            val code = if ((buf[sc + 2].toInt() and 0xff) == 1) 3 else 4
            if (nalStart >= 0) completeNal(sc)
            nalStart = sc; nalCode = code; scan = sc + code
            peekNextNal()
        }
        compact()
    }

    private fun peekNextNal() {
        if (auStart < 0 || !firstVcl || nalStart < 0) return
        val payload = nalStart + nalCode
        if (payload >= len) return
        val type = PcStreamProtocol.nalType(buf[payload].toInt() and 0xff)
        val startsNext = when (type) {
            in 1..5 -> payload + 1 < len && startsNewPicture(payload, len)
            else -> true
        }
        if (startsNext) emit(nalStart)
    }

    private fun findStartCode(from: Int): Int {
        var i = max(from, 0); val limit = len - 3
        while (i <= limit) {
            if (buf[i].toInt() == 0 && buf[i + 1].toInt() == 0) {
                val third = buf[i + 2].toInt() and 0xff
                if (third == 1) return i
                if (third == 0 && i + 4 <= len && (buf[i + 3].toInt() and 0xff) == 1) return i
            }
            i++
        }
        return -1
    }

    private fun completeNal(end: Int) {
        val payload = nalStart + nalCode
        if (payload + 1 >= end) return
        val type = PcStreamProtocol.nalType(buf[payload].toInt() and 0xff)
        val vcl = type in 1..5
        if (auStart < 0) { auStart = nalStart; firstVcl = false }
        if (vcl) {
            val newPicture = !firstVcl || startsNewPicture(payload, end)
            if (newPicture) { if (firstVcl) emit(nalStart); firstVcl = true }
        } else if (firstVcl) emit(nalStart)
    }

    private fun startsNewPicture(payload: Int, end: Int): Boolean =
        payload + 1 >= end || (buf[payload + 1].toInt() and 0x80) != 0

    private fun emit(end: Int) {
        if (auStart in 0 until end) onAccessUnit(buf.copyOfRange(auStart, end))
        auStart = if (nalStart in 0..end) nalStart else -1
        firstVcl = false
    }

    private fun compact() {
        val keep = when {
            auStart >= 0 -> auStart
            nalStart >= 0 -> nalStart
            else -> max(0, len - 3)
        }
        if (keep <= 0) return
        System.arraycopy(buf, keep, buf, 0, len - keep)
        len -= keep
        if (nalStart >= 0) nalStart -= keep
        if (auStart >= 0) auStart -= keep
        scan = max(0, scan - keep)
    }
}
