package app.veil.crypto

import org.signal.libsignal.protocol.ecc.ECPrivateKey
import org.signal.libsignal.protocol.ecc.ECPublicKey

/**
 * Transport for a member's sender-key distribution message: signed by the member's identity key,
 * then sealed to one recipient.
 *
 * Sealing alone says nothing about who produced the content, and the message travels through the
 * group owner. A distribution message carries a freshly generated signing key, not the identity key,
 * so the identity signature is what ties that key to the member.
 */
object GroupKeySeal {
    private val INFO = "veil-group-sender-key-v1".toByteArray(Charsets.UTF_8)
    private val SIGNATURE_DOMAIN = "veil-group-sender-key-signature-v1\u0000".toByteArray(Charsets.UTF_8)
    private const val SIGNATURE_BYTES = 64

    fun seal(
        distribution: ByteArray,
        sender: ECPrivateKey,
        recipient: ECPublicKey,
        associatedData: ByteArray
    ): ByteArray {
        val signature = sender.calculateSignature(signedBytes(associatedData, distribution))
        check(signature.size == SIGNATURE_BYTES)
        return recipient.seal(signature + distribution, INFO, associatedData)
    }

    /** Returns the distribution message, or throws when it was not produced by [sender]. */
    fun open(
        sealed: ByteArray,
        recipient: ECPrivateKey,
        sender: ECPublicKey,
        associatedData: ByteArray
    ): ByteArray {
        val opened = recipient.open(sealed, INFO, associatedData)
        require(opened.size > SIGNATURE_BYTES) { "Truncated sender key" }
        val signature = opened.copyOfRange(0, SIGNATURE_BYTES)
        val distribution = opened.copyOfRange(SIGNATURE_BYTES, opened.size)
        check(sender.verifySignature(signedBytes(associatedData, distribution), signature)) {
            "Sender key is not signed by that member"
        }
        return distribution
    }

    // The associated data has a fixed length (group, epoch, sender, recipient), so this is unambiguous.
    private fun signedBytes(associatedData: ByteArray, distribution: ByteArray): ByteArray =
        SIGNATURE_DOMAIN + associatedData + distribution
}
