package app.veil.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File
import java.io.RandomAccessFile

/** The on-disk attachment layout, read back exactly as the sender and receiver write it. */
class MediaRecordTest {
    private val chunkSize = 100
    private val totalSize = 250L
    private val digest = ByteArray(32) { 7 }

    private fun chunk(index: Int): ByteArray {
        val plain = if (index == 2) 50 else chunkSize
        return ByteArray(plain + MediaCrypto.CHUNK_OVERHEAD) { (index + 1).toByte() }
    }

    private fun withFile(block: (RandomAccessFile) -> Unit) {
        val file = File.createTempFile("veil-media", ".bin")
        try {
            RandomAccessFile(file, "rw").use { access ->
                access.setLength(MediaCrypto.HEADER_SIZE)
                repeat(3) { index ->
                    access.seek(access.length())
                    access.writeInt(index)
                    access.write(chunk(index))
                }
                MediaCrypto.patchHeader(access, chunkSize, totalSize, digest)
                block(access)
            }
        } finally {
            file.delete()
        }
    }

    @Test
    fun `records are read sequentially including the short last one`() = withFile { access ->
        val header = MediaCrypto.readHeader(access)
        repeat(3) { assertArrayEquals(chunk(it), MediaCrypto.readStoredChunk(access, header, it)) }
        assertEquals(access.length(), access.filePointer)
    }

    @Test
    fun `records are addressable by index`() = withFile { access ->
        val header = MediaCrypto.readHeader(access)
        for (index in listOf(2, 0, 1)) {
            access.seek(MediaCrypto.recordOffset(header.size, header.chunkSize, index))
            assertArrayEquals(chunk(index), MediaCrypto.readStoredChunk(access, header, index))
        }
    }

    @Test
    fun `a misplaced or missing record is rejected`() = withFile { access ->
        val header = MediaCrypto.readHeader(access)
        assertThrows(IllegalStateException::class.java) { MediaCrypto.readStoredChunk(access, header, 1) }
        assertThrows(IllegalArgumentException::class.java) { MediaCrypto.readStoredChunk(access, header, 3) }
    }
}
