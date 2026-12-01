package app.veil.crypto

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.signal.libsignal.protocol.IdentityKeyPair
import org.signal.libsignal.protocol.SignalProtocolAddress
import org.signal.libsignal.protocol.groups.GroupCipher
import org.signal.libsignal.protocol.groups.GroupSessionBuilder
import org.signal.libsignal.protocol.message.SenderKeyDistributionMessage
import org.signal.libsignal.protocol.state.impl.InMemorySignalProtocolStore
import java.util.UUID

class GroupKeySealTest {
    private val alice = IdentityKeyPair.generate()
    private val bob = IdentityKeyPair.generate()
    private val context = ByteArray(84) { it.toByte() }

    @Test
    fun `a sealed sender key reaches the recipient and decrypts group messages`() {
        val aliceStore = InMemorySignalProtocolStore(alice, 1)
        val bobStore = InMemorySignalProtocolStore(bob, 2)
        val aliceAddress = SignalProtocolAddress("alice", 1)
        val distributionId = UUID.randomUUID()
        val distribution = GroupSessionBuilder(aliceStore).create(aliceAddress, distributionId)
        // The reason the identity signature exists: the sender key has its own signing key.
        assertNotEquals(alice.publicKey.publicKey, distribution.signatureKey)

        val sealed = GroupKeySeal.seal(distribution.serialize(), alice.privateKey, bob.publicKey.publicKey, context)
        val opened = GroupKeySeal.open(sealed, bob.privateKey, alice.publicKey.publicKey, context)
        GroupSessionBuilder(bobStore).process(aliceAddress, SenderKeyDistributionMessage(opened))

        val message = GroupCipher(aliceStore, aliceAddress).encrypt(distributionId, "hello group".toByteArray())
        assertArrayEquals(
            "hello group".toByteArray(),
            GroupCipher(bobStore, aliceAddress).decrypt(message.serialize())
        )
    }

    @Test
    fun `a sender key signed by someone else is rejected`() {
        val mallory = IdentityKeyPair.generate()
        val forged = GroupKeySeal.seal(byteArrayOf(1, 2, 3), mallory.privateKey, bob.publicKey.publicKey, context)
        assertThrows(IllegalStateException::class.java) {
            GroupKeySeal.open(forged, bob.privateKey, alice.publicKey.publicKey, context)
        }
    }

    @Test
    fun `a sender key cannot be moved to another group, epoch or recipient`() {
        val sealed = GroupKeySeal.seal(byteArrayOf(1, 2, 3), alice.privateKey, bob.publicKey.publicKey, context)
        val other = context.copyOf().also { it[0] = 99 }
        assertThrows(Exception::class.java) {
            GroupKeySeal.open(sealed, bob.privateKey, alice.publicKey.publicKey, other)
        }
    }
}
