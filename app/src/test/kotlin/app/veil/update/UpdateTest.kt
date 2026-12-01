package app.veil.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException

class UpdateTest {
    private fun body(response: String, limit: Long = 100): String {
        val output = ByteArrayOutputStream()
        HttpResponse.read(response.byteInputStream()).copyTo(output, limit)
        return output.toString("UTF-8")
    }

    @Test
    fun `plain and chunked bodies are read`() {
        assertEquals("hello", body("HTTP/1.1 200 OK\r\nContent-Length: 5\r\n\r\nhello"))
        assertEquals(
            "hello",
            body("HTTP/1.1 200 OK\r\nTransfer-Encoding: chunked\r\n\r\n3\r\nhel\r\n2\r\nlo\r\n0\r\n\r\n")
        )
    }

    @Test
    fun `short, oversized and unsized bodies fail`() {
        listOf(
            "HTTP/1.1 200 OK\r\nContent-Length: 9\r\n\r\nhello",
            "HTTP/1.1 200 OK\r\nContent-Length: 500\r\n\r\nhello",
            "HTTP/1.1 200 OK\r\n\r\nhello"
        ).forEach { assertThrows(IOException::class.java) { body(it) } }
    }

    private fun manifest(apk: String = "veil-0.4.1.apk", hash: String = "a".repeat(64)) =
        """{"versionCode":10,"versionName":"0.4.1","apk":"$apk","size":1000,"sha256":"$hash"}"""

    @Test
    fun `a release manifest is parsed, byte order mark included`() {
        assertEquals(10L, UpdateManifest.parse("\uFEFF" + manifest()).versionCode)
    }

    @Test
    fun `a manifest cannot point elsewhere or carry a bad hash`() {
        listOf(
            manifest(apk = "https://example.com/x.apk"),
            manifest(apk = "../x.apk"),
            manifest(hash = "zz")
        ).forEach { assertThrows(IllegalArgumentException::class.java) { UpdateManifest.parse(it) } }
    }
}
