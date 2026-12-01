package app.veil.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.media.MediaMetadataRetriever
import android.net.Uri
import app.veil.crypto.MediaCrypto
import app.veil.crypto.VeilCrypto
import app.veil.log.VeilLog
import app.veil.protocol.Encoding
import app.veil.protocol.Limits
import app.veil.protocol.MediaMetaPayload
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest

class MediaSender(
    private val context: Context,
    private val repository: MediaRepository,
    private val directory: File
) {
    /** What will actually be sent: the picked file, or a converted copy held only in memory. */
    private class Source(
        val mime: String,
        val size: Long,
        val width: Int,
        val height: Int,
        val durationMillis: Long,
        val open: () -> InputStream
    )

    fun prepare(uri: Uri, conversationId: String, caption: String, senderId: String): PreparedMedia {
        val source = inspect(uri)
        val attachmentId = AttachmentRecord.newId()
        val key = VeilCrypto.randomBytes(32)
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        source.open().use { input ->
            while (true) {
                val chunk = input.readUpTo(Limits.MEDIA_CHUNK_BYTES) ?: break
                total += chunk.size
                require(total <= source.size) { "The file changed while it was being read" }
                digest.update(chunk)
            }
        }
        require(total == source.size) { "The file changed while it was being read" }
        val hash = digest.digest()

        val meta = MediaMetaPayload(
            attachmentId = attachmentId,
            conversationId = conversationId,
            mimeType = source.mime,
            size = source.size,
            sha256 = Encoding.base64Url(hash),
            mediaKey = Encoding.base64Url(key),
            width = source.width,
            height = source.height,
            durationMillis = source.durationMillis,
            caption = caption
        )
        val record = repository.createOutgoing(meta, key, senderId)
        val file = File(directory, record.fileName)
        try {
            RandomAccessFile(file, "rw").use { access ->
                MediaCrypto.beginFile(access)
                var index = 0
                source.open().use { input ->
                    while (true) {
                        val plaintext = input.readUpTo(Limits.MEDIA_CHUNK_BYTES) ?: break
                        val encrypted = MediaCrypto.encryptChunk(plaintext, key, attachmentId, index, hash)
                        MediaCrypto.writeStoredChunk(access, index, encrypted)
                        index++
                    }
                }
                MediaCrypto.patchHeader(access, Limits.MEDIA_CHUNK_BYTES, source.size, hash)
                access.fd.sync()
            }
            repository.markOutgoingReady(attachmentId)
            return PreparedMedia(meta, file, record)
        } catch (error: Exception) {
            file.delete()
            repository.delete(attachmentId)
            throw error
        }
    }

    private fun inspect(uri: Uri): Source {
        val header = openPicked(uri).use { it.readUpTo(16) } ?: throw IllegalArgumentException("That file is empty")
        // The content decides the type; providers often report a wrong or generic one.
        var mime = sniffMime(header)
        val declared = context.contentResolver.getType(uri)?.lowercase()
        // HEIC and AVIF share the MP4 container, so the brand has to be checked before calling it video.
        if (mime == "video/mp4" && isStillImage(header)) mime = null
        if (mime == "video/mp4" && declared == "video/3gpp") mime = "video/3gpp"

        if (mime?.startsWith("video/") == true) {
            val size = length(uri, Limits.MAX_MEDIA_BYTES)
            require(size <= Limits.MAX_MEDIA_BYTES) { "Videos can be up to 50 MB" }
            val (width, height, duration) = videoDimensions(uri)
            return Source(mime, size, width, height, duration) { openPicked(uri) }
        }

        require(mime != null || isStillImage(header) || declared?.startsWith("image/") == true) {
            "Only photos and videos can be sent"
        }
        val size = length(uri, Limits.MAX_IMAGE_BYTES)
        val (width, height) = imageDimensions(uri)
        val (fitWidth, fitHeight) = ImageFit.within(width, height)
        val fits = fitWidth == width && fitHeight == height && size <= Limits.MAX_IMAGE_BYTES
        if (mime != null && fits) return Source(mime, size, width, height, 0L) { openPicked(uri) }

        // Converting a GIF would silently drop its animation.
        require(mime != "image/gif") { "That GIF is too large to send" }
        return converted(uri)
    }

    /** Re-encodes a photo the recipient would refuse: too large, or a format such as HEIC. */
    private fun converted(uri: Uri): Source {
        val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
            val (width, height) = ImageFit.within(info.size.width, info.size.height)
            decoder.setTargetSize(width, height)
            decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        try {
            val png = bitmap.hasAlpha()
            val output = ByteArrayOutputStream()
            check(
                bitmap.compress(if (png) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG, 90, output)
            ) { "Could not convert that image" }
            val bytes = output.toByteArray()
            require(bytes.size <= Limits.MAX_IMAGE_BYTES) { "Image is too large" }
            VeilLog.i(VeilLog.ENGINE, "image converted to ${bitmap.width}x${bitmap.height}, ${bytes.size} bytes")
            return Source(
                if (png) "image/png" else "image/jpeg", bytes.size.toLong(), bitmap.width, bitmap.height, 0L
            ) { ByteArrayInputStream(bytes) }
        } finally {
            bitmap.recycle()
        }
    }

    private fun openPicked(uri: Uri): InputStream =
        context.contentResolver.openInputStream(uri) ?: throw IllegalArgumentException("Cannot read that file")

    /** The provider's length when it knows it; otherwise counted, stopping just past [limit]. */
    private fun length(uri: Uri, limit: Long): Long {
        val declared = context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
        if (declared > 0) return declared
        var total = 0L
        openPicked(uri).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (total <= limit) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
            }
        }
        require(total > 0) { "That file is empty" }
        return total
    }

    private fun imageDimensions(uri: Uri): Pair<Int, Int> {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        openPicked(uri).use { BitmapFactory.decodeStream(it, null, options) }
        require(options.outWidth > 0 && options.outHeight > 0) { "Cannot read that image" }
        return options.outWidth to options.outHeight
    }

    private fun videoDimensions(uri: Uri): Triple<Int, Int, Long> {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            fun number(key: Int) = retriever.extractMetadata(key)?.toLongOrNull() ?: 0L
            var width = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH).toInt()
            var height = number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT).toInt()
            // Phones record portrait video sideways and say so in the rotation tag.
            if (number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) % 180L == 90L) {
                width = height.also { height = width }
            }
            val duration = number(MediaMetadataRetriever.METADATA_KEY_DURATION)
            require(duration in 1..Limits.MAX_MEDIA_DURATION_MILLIS) { "Videos can be up to 15 minutes" }
            require(width in 0..Limits.MAX_IMAGE_DIMENSION && height in 0..Limits.MAX_IMAGE_DIMENSION) {
                "Video resolution is too large"
            }
            Triple(width, height, duration)
        } finally {
            retriever.release()
        }
    }

    private fun isStillImage(header: ByteArray): Boolean =
        header.size >= 12 && String(header, 4, 4, Charsets.US_ASCII) == "ftyp" &&
            String(header, 8, 4, Charsets.US_ASCII) in STILL_BRANDS

    private fun sniffMime(header: ByteArray): String? = when {
        header.size >= 3 && header[0] == 0xff.toByte() && header[1] == 0xd8.toByte() && header[2] == 0xff.toByte() -> "image/jpeg"
        // Compared as ISO-8859-1: the first PNG byte is 0x89, which US-ASCII cannot represent.
        header.size >= 8 && String(header, 0, 8, Charsets.ISO_8859_1) == "\u0089PNG\r\n\u001a\n" -> "image/png"
        header.size >= 6 && String(header, 0, 6, Charsets.US_ASCII) in setOf("GIF87a", "GIF89a") -> "image/gif"
        header.size >= 12 && String(header, 0, 4, Charsets.US_ASCII) == "RIFF" && String(header, 8, 4, Charsets.US_ASCII) == "WEBP" -> "image/webp"
        header.size >= 12 && String(header, 4, 4, Charsets.US_ASCII) == "ftyp" -> "video/mp4"
        header.size >= 4 && header[0] == 0x1a.toByte() && header[1] == 0x45.toByte() && header[2] == 0xdf.toByte() && header[3] == 0xa3.toByte() -> "video/webm"
        else -> null
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray? {
        val buffer = ByteArray(limit)
        var count = 0
        while (count < limit) {
            val read = read(buffer, count, limit - count)
            if (read < 0) return if (count == 0) null else buffer.copyOf(count)
            if (read > 0) count += read
        }
        return buffer
    }

    data class PreparedMedia(val meta: MediaMetaPayload, val encryptedFile: File, val record: AttachmentRecord)

    private companion object {
        val STILL_BRANDS = setOf("heic", "heix", "heim", "heis", "mif1", "msf1", "avif", "avis")
    }
}
