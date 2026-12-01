package app.veil.update

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** The small part of HTTP/1.1 an update download needs, read from an already secured stream. */
class HttpResponse private constructor(
    val status: Int,
    private val headers: Map<String, String>,
    private val input: InputStream
) {
    fun header(name: String): String? = headers[name.lowercase()]

    /**
     * Copies the body to [output], failing beyond [limit] bytes. A body that ends before its
     * declared length is an error, so a dropped circuit is never mistaken for a finished file.
     */
    fun copyTo(output: OutputStream, limit: Long, onProgress: (Long) -> Unit = {}) {
        var total = 0L
        val buffer = ByteArray(32 * 1024)
        fun copy(count: Long) {
            var remaining = count
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (read < 0) throw IOException("Download ended early")
                total += read
                if (total > limit) throw IOException("Download is larger than expected")
                output.write(buffer, 0, read)
                remaining -= read
                onProgress(total)
            }
        }
        if (header("transfer-encoding")?.contains("chunked", ignoreCase = true) == true) {
            while (true) {
                val size = readLine(input).substringBefore(';').trim().toLongOrNull(16)
                    ?: throw IOException("Invalid chunk size")
                if (size < 0) throw IOException("Invalid chunk size")
                if (size == 0L) return
                copy(size)
                if (readLine(input).isNotEmpty()) throw IOException("Invalid chunk ending")
            }
        } else {
            val length = header("content-length")?.toLongOrNull()
                ?: throw IOException("The server did not say how large the download is")
            if (length !in 0..limit) throw IOException("Download is larger than expected")
            copy(length)
        }
    }

    companion object {
        private const val MAX_LINE = 16 * 1024
        private const val MAX_HEADERS = 100

        fun read(input: InputStream): HttpResponse {
            val parts = readLine(input).split(' ', limit = 3)
            val status = parts.getOrNull(1)?.toIntOrNull()
            if (!parts[0].startsWith("HTTP/1.") || status == null) throw IOException("Invalid HTTP response")
            val headers = mutableMapOf<String, String>()
            repeat(MAX_HEADERS) {
                val line = readLine(input)
                if (line.isEmpty()) return HttpResponse(status, headers, input)
                val colon = line.indexOf(':')
                if (colon > 0) headers[line.substring(0, colon).lowercase()] = line.substring(colon + 1).trim()
            }
            throw IOException("Too many response headers")
        }

        private fun readLine(input: InputStream): String {
            val line = StringBuilder()
            while (true) {
                val next = input.read()
                if (next < 0) throw IOException("Connection closed during the response")
                if (next == '\n'.code) return line.toString().removeSuffix("\r")
                if (line.length >= MAX_LINE) throw IOException("Response line is too long")
                line.append(next.toChar())
            }
        }
    }
}
