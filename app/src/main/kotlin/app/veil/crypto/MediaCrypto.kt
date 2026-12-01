package app.veil.crypto

import app.veil.protocol.Encoding
import app.veil.protocol.Limits
import com.goterl.lazysodium.LazySodiumAndroid
import com.goterl.lazysodium.SodiumAndroid
import com.goterl.lazysodium.interfaces.AEAD
import java.io.RandomAccessFile
import java.util.UUID

object MediaCrypto {
    private const val MAGIC = "VEILMED1"
    private const val VERSION = 1
    // Lazy, so the file-layout helpers can be exercised on the JVM without the native library.
    private val sodium by lazy { LazySodiumAndroid(SodiumAndroid()) }

    fun associatedData(attachmentId: String, index: Int, digest: ByteArray): ByteArray {
        val uuid = UUID.fromString(attachmentId)
        val id = ByteArray(16).also {
            java.nio.ByteBuffer.wrap(it).putLong(uuid.mostSignificantBits).putLong(uuid.leastSignificantBits)
        }
        return byteArrayOf(VERSION.toByte()) + id + ByteArray(4).also {
            java.nio.ByteBuffer.wrap(it).putInt(index)
        } + digest
    }

    fun encryptChunk(
        plaintext: ByteArray,
        key: ByteArray,
        attachmentId: String,
        index: Int,
        digest: ByteArray
    ): ByteArray {
        require(key.size == AEAD.XCHACHA20POLY1305_IETF_KEYBYTES)
        require(plaintext.size <= 64 * 1024)
        val nonce = VeilCrypto.randomBytes(AEAD.XCHACHA20POLY1305_IETF_NPUBBYTES)
        val ciphertext = ByteArray(plaintext.size + AEAD.XCHACHA20POLY1305_IETF_ABYTES)
        val aad = associatedData(attachmentId, index, digest)
        check(sodium.cryptoAeadXChaCha20Poly1305IetfEncrypt(
            ciphertext, null, plaintext, plaintext.size.toLong(), aad, aad.size.toLong(), null, nonce, key
        )) { "Media encryption failed" }
        return nonce + ciphertext
    }

    fun decryptChunk(
        encrypted: ByteArray,
        key: ByteArray,
        attachmentId: String,
        index: Int,
        digest: ByteArray
    ): ByteArray {
        require(key.size == AEAD.XCHACHA20POLY1305_IETF_KEYBYTES)
        require(encrypted.size in 40..64 * 1024 + 16)
        val nonce = encrypted.copyOfRange(0, 24)
        val ciphertext = encrypted.copyOfRange(24, encrypted.size)
        val plaintext = ByteArray(ciphertext.size - AEAD.XCHACHA20POLY1305_IETF_ABYTES)
        val aad = associatedData(attachmentId, index, digest)
        check(sodium.cryptoAeadXChaCha20Poly1305IetfDecrypt(
            plaintext, null, null, ciphertext, ciphertext.size.toLong(), aad, aad.size.toLong(), nonce, key
        )) { "Media authentication failed" }
        return plaintext
    }

    fun verifyDigest(plaintextHash: ByteArray, expectedDigest: ByteArray) {
        check(Encoding.constantTimeEquals(plaintextHash, expectedDigest)) { "Media digest mismatch" }
    }

    /** Reserves the header of a new attachment file and leaves it ready for the first record. */
    fun beginFile(file: RandomAccessFile) {
        file.setLength(HEADER_SIZE)
        // setLength does not move the pointer when the file grows; records start after the header.
        file.seek(HEADER_SIZE)
    }

    fun writeStoredChunk(file: RandomAccessFile, index: Int, encrypted: ByteArray) {
        file.writeInt(index)
        file.write(encrypted)
    }

    fun patchHeader(file: RandomAccessFile, chunkSize: Int, totalSize: Long, digest: ByteArray) {
        file.seek(0)
        file.write(MAGIC.toByteArray(Charsets.US_ASCII))
        file.writeByte(VERSION)
        file.writeInt(chunkSize)
        file.writeLong(totalSize)
        file.write(digest)
    }

    fun readHeader(file: RandomAccessFile): Header {
        file.seek(0)
        val magic = ByteArray(8)
        file.readFully(magic)
        check(String(magic, Charsets.US_ASCII) == MAGIC)
        check(file.readByte().toInt() == VERSION)
        val chunkSize = file.readInt()
        val totalSize = file.readLong()
        require(chunkSize in 1..64 * 1024 && totalSize in 1..Limits.MAX_MEDIA_BYTES)
        val digest = ByteArray(32)
        file.readFully(digest)
        return Header(chunkSize, totalSize, digest)
    }

    /** Nonce plus authentication tag added to every chunk. */
    const val CHUNK_OVERHEAD = 40

    fun recordOffset(headerSize: Long, chunkSize: Int, index: Int): Long =
        headerSize + index.toLong() * (4L + CHUNK_OVERHEAD + chunkSize)

    /**
     * Reads record [index] from the current position: `uint32 index | nonce | ciphertext | tag`.
     * Records carry no length field; it follows from the header.
     */
    fun readStoredChunk(file: RandomAccessFile, header: Header, index: Int): ByteArray {
        val remaining = header.totalSize - index.toLong() * header.chunkSize
        require(index >= 0 && remaining > 0) { "No such media chunk" }
        check(file.readInt() == index) { "Out-of-order media chunk" }
        val length = minOf(header.chunkSize.toLong(), remaining).toInt() + CHUNK_OVERHEAD
        return ByteArray(length).also(file::readFully)
    }

    data class Header(val chunkSize: Int, val totalSize: Long, val digest: ByteArray) {
        val size: Long get() = HEADER_SIZE
    }

    const val HEADER_SIZE = 53L
}
