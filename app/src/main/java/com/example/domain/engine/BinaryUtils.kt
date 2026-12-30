package com.example.domain.engine

import java.io.File
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.ln

object BinaryUtils {

    fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun sha256HexFile(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun readHeaderBytes(file: File, maxBytes: Int = 256 * 1024): ByteArray {
        val size = minOf(file.length(), maxBytes.toLong()).toInt().coerceAtLeast(0)
        if (size == 0) return ByteArray(0)
        val out = ByteArray(size)
        file.inputStream().use { input ->
            var offset = 0
            while (offset < size) {
                val n = input.read(out, offset, size - offset)
                if (n <= 0) break
                offset += n
            }
            return if (offset == size) out else out.copyOf(offset)
        }
    }

    fun sha256Base64UrlNoPad(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return android.util.Base64.encodeToString(
            digest,
            android.util.Base64.URL_SAFE or android.util.Base64.NO_PADDING or android.util.Base64.NO_WRAP
        )
    }

    fun shannonEntropy(bytes: ByteArray, sampleLimit: Int = 256 * 1024): Double {
        if (bytes.isEmpty()) return 0.0
        val length = minOf(bytes.size, sampleLimit)
        val counts = IntArray(256)
        for (i in 0 until length) {
            counts[bytes[i].toInt() and 0xFF]++
        }
        var entropy = 0.0
        val n = length.toDouble()
        for (count in counts) {
            if (count > 0) {
                val p = count / n
                entropy -= p * (ln(p) / ln(2.0))
            }
        }
        return entropy
    }

    fun formatBytes(bytes: Long): String {
        return when {
            bytes < 1024 -> "$bytes B"
            bytes < 1024 * 1024 -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
            bytes < 1024 * 1024 * 1024 -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
            else -> String.format(Locale.US, "%.2f GB", bytes / (1024.0 * 1024.0 * 1024.0))
        }
    }

    fun hexDump(bytes: ByteArray, offset: Int = 0, maxBytes: Int = 512): String {
        if (bytes.isEmpty()) return "(empty)"
        val start = offset.coerceIn(0, bytes.size)
        val end = minOf(bytes.size, start + maxBytes)
        val sb = StringBuilder()
        var i = start
        while (i < end) {
            val lineEnd = minOf(i + 16, end)
            sb.append(String.format(Locale.US, "%08X  ", i))
            for (j in i until i + 16) {
                if (j < lineEnd) {
                    sb.append(String.format(Locale.US, "%02X ", bytes[j].toInt() and 0xFF))
                } else {
                    sb.append("   ")
                }
                if (j == i + 7) sb.append(" ")
            }
            sb.append(" |")
            for (j in i until lineEnd) {
                val b = bytes[j].toInt() and 0xFF
                sb.append(if (b in 32..126) b.toChar() else '.')
            }
            sb.append("|\n")
            i += 16
        }
        return sb.toString().trimEnd()
    }

    fun extractPrintableStrings(
        bytes: ByteArray,
        minLength: Int = 5,
        maxCount: Int = 350,
        scanLimit: Int = 2 * 1024 * 1024
    ): List<String> {
        val result = LinkedHashSet<String>()
        val limit = minOf(bytes.size, scanLimit)
        val current = StringBuilder()
        for (i in 0 until limit) {
            val b = bytes[i].toInt() and 0xFF
            if (b in 32..126) {
                current.append(b.toChar())
            } else {
                if (current.length >= minLength) {
                    result.add(current.toString())
                    if (result.size >= maxCount) break
                }
                current.setLength(0)
            }
        }
        if (result.size < maxCount && current.length >= minLength) {
            result.add(current.toString())
        }
        return result.toList()
    }

    private val URL_REGEX = Regex("""https?://[A-Za-z0-9\-._~:/?#\[\]@!$&'()*+,;=%]{4,220}""")

    fun extractUrls(strings: List<String>, maxCount: Int = 80): List<String> {
        val urls = LinkedHashSet<String>()
        for (s in strings) {
            URL_REGEX.findAll(s).forEach { match ->
                val url = match.value.trimEnd('.', ',', ';', ')', ']', '"', '\'')
                if (url.length >= 10) {
                    urls.add(url)
                    if (urls.size >= maxCount) return urls.toList()
                }
            }
        }
        return urls.toList()
    }

    fun readU16(bytes: ByteArray, off: Int, le: Boolean): Int {
        if (off < 0 || off + 2 > bytes.size) return 0
        val b0 = bytes[off].toInt() and 0xFF
        val b1 = bytes[off + 1].toInt() and 0xFF
        return if (le) b0 or (b1 shl 8) else (b0 shl 8) or b1
    }

    fun readU32(bytes: ByteArray, off: Int, le: Boolean): Long {
        if (off < 0 || off + 4 > bytes.size) return 0L
        val b0 = (bytes[off].toLong() and 0xFF)
        val b1 = (bytes[off + 1].toLong() and 0xFF)
        val b2 = (bytes[off + 2].toLong() and 0xFF)
        val b3 = (bytes[off + 3].toLong() and 0xFF)
        return if (le) {
            b0 or (b1 shl 8) or (b2 shl 16) or (b3 shl 24)
        } else {
            (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
        }
    }

    fun readU64(bytes: ByteArray, off: Int, le: Boolean): Long {
        if (off < 0 || off + 8 > bytes.size) return 0L
        val lo = readU32(bytes, if (le) off else off + 4, le)
        val hi = readU32(bytes, if (le) off + 4 else off, le)
        return (hi shl 32) or (lo and 0xFFFFFFFFL)
    }

    fun readCString(bytes: ByteArray, off: Int, maxLen: Int = 256): String {
        if (off < 0 || off >= bytes.size) return ""
        val sb = StringBuilder()
        val end = minOf(bytes.size, off + maxLen)
        for (i in off until end) {
            val b = bytes[i].toInt() and 0xFF
            if (b == 0) break
            sb.append(if (b in 32..126) b.toChar() else '.')
        }
        return sb.toString()
    }

    fun toHex(value: Long, minDigits: Int = 8): String {
        return "0x" + value.toString(16).uppercase(Locale.US).padStart(minDigits, '0')
    }
}
