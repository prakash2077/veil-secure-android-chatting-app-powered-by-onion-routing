package app.veil.data

import app.veil.crypto.MediaCrypto
import app.veil.protocol.Encoding
import java.io.RandomAccessFile

class MediaChunkReader(prepared: MediaSender.PreparedMedia) {
    private val access = RandomAccessFile(prepared.encryptedFile, "r")
    private val header = MediaCrypto.readHeader(access)
    private val attachmentId = prepared.meta.attachmentId

    val chunkCount: Int = ((header.totalSize + header.chunkSize - 1) / header.chunkSize).toInt()

    fun read(index: Int): ByteArray {
        require(index in 0 until chunkCount)
        access.seek(MediaCrypto.recordOffset(header.size, header.chunkSize, index))
        return MediaCrypto.readStoredChunk(access, header, index)
    }

    fun close() = access.close()
}
