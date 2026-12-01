package app.veil.update

import app.veil.net.Socks5Socket
import app.veil.net.closeQuietly
import java.io.BufferedInputStream
import java.io.IOException
import java.net.URI
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** HTTPS GET that can only travel through the local Tor proxy. */
class TorHttps(private val socksPort: () -> Int) {
    /** Follows redirects, then hands the final response to [block] while the connection is open. */
    fun <T> get(url: String, rangeFrom: Long = 0, block: (HttpResponse) -> T): T {
        var target = URI(url)
        repeat(MAX_REDIRECTS) {
            if (target.scheme != "https" || target.host == null) throw IOException("Updates require HTTPS")
            val port = if (target.port == -1) 443 else target.port
            val proxy = socksPort()
            if (proxy !in 1..65535) throw IOException("Tor is not connected")
            val raw = Socks5Socket.connectHost(proxy, target.host, port)
            try {
                raw.soTimeout = READ_TIMEOUT_MILLIS
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val tls = factory.createSocket(raw, target.host, port, true) as SSLSocket
                // A bare SSLSocket checks the chain but not the name unless asked to.
                tls.sslParameters = tls.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
                tls.startHandshake()
                val path = (target.rawPath.ifEmpty { "/" }) + (target.rawQuery?.let { "?$it" } ?: "")
                // Nothing identifying: no cookies, no version, no device details.
                val request = buildString {
                    append("GET $path HTTP/1.1\r\n")
                    append("Host: ${target.host}\r\n")
                    append("User-Agent: Veil\r\n")
                    append("Accept: */*\r\n")
                    append("Accept-Encoding: identity\r\n")
                    if (rangeFrom > 0) append("Range: bytes=$rangeFrom-\r\n")
                    append("Connection: close\r\n\r\n")
                }
                tls.outputStream.write(request.toByteArray(Charsets.US_ASCII))
                tls.outputStream.flush()
                val response = HttpResponse.read(BufferedInputStream(tls.inputStream))
                if (response.status !in REDIRECTS) return block(response)
                val location = response.header("location") ?: throw IOException("Redirect without a target")
                target = target.resolve(URI(location))
            } finally {
                raw.closeQuietly()
            }
        }
        throw IOException("Too many redirects")
    }

    private companion object {
        const val MAX_REDIRECTS = 6
        const val READ_TIMEOUT_MILLIS = 120_000
        val REDIRECTS = setOf(301, 302, 303, 307, 308)
    }
}
