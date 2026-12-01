package app.veil.net

import app.veil.protocol.ContactCard
import app.veil.protocol.Encoding
import app.veil.protocol.Limits
import app.veil.protocol.WireFrame
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** Two real transports talking over loopback, with a minimal SOCKS5 proxy standing in for Tor. */
class TorTransportTest {
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))
    private val closers = mutableListOf<() -> Unit>()

    private val aliceId = Encoding.userId(ByteArray(33) { 1 })
    private val bobId = Encoding.userId(ByteArray(33) { 2 })

    private class Received(val senderId: String, val frame: WireFrame.Decoded)

    private inner class Peer(val userId: String, proxyPort: () -> Int) {
        val port = freePort()
        val inbox = LinkedBlockingQueue<Received>()
        /** Frames whose payload starts with this byte are treated as forgeries. */
        val transport = TorTransport(port, { userId }, proxyPort).also { transport ->
            transport.listener = { sender, frame, authenticated ->
                if (frame.ciphertext[0] == FORGED) {
                    false
                } else {
                    authenticated()
                    inbox.put(Received(sender, frame))
                    true
                }
            }
            transport.start()
            closers += transport::stop
        }

        fun next(): Received? = inbox.poll(5, TimeUnit.SECONDS)
    }

    @After
    fun tearDown() = closers.forEach { it() }

    @Test
    fun `frames name their sender and replies travel back over the incoming connection`() {
        var alicePort = 0
        val proxy = proxy { alicePort }
        val alice = Peer(aliceId) { proxy }
        val bob = Peer(bobId) { proxy }
        alicePort = alice.port

        bob.transport.connect(card(aliceId))
        await { bob.transport.isConnected(aliceId) }
        assertTrue(bob.transport.send(aliceId, WireFrame.PREKEY, byteArrayOf(10, 11)))

        val request = alice.next()
        assertNotNull("the request never arrived", request)
        assertEquals(bobId, request!!.senderId)
        assertEquals(bobId, Encoding.base64Url(request.frame.senderId))

        assertTrue(alice.transport.send(bobId, WireFrame.SIGNAL, byteArrayOf(20)))
        val answer = bob.next()
        assertNotNull("the answer never arrived", answer)
        assertEquals(aliceId, answer!!.senderId)
        assertArrayEquals(byteArrayOf(20), answer.frame.ciphertext)
    }

    @Test
    fun `an unauthenticated connection claiming a peer cannot take over or cut its route`() {
        var alicePort = 0
        val proxy = proxy { alicePort }
        val alice = Peer(aliceId) { proxy }
        val bob = Peer(bobId) { proxy }
        alicePort = alice.port

        bob.transport.connect(card(aliceId))
        await { bob.transport.isConnected(aliceId) }
        bob.transport.send(aliceId, WireFrame.PREKEY, byteArrayOf(10))
        assertNotNull(alice.next())

        Socket(loopback, alice.port).use { intruder ->
            intruder.soTimeout = 5_000
            intruder.getOutputStream().write(
                WireFrame.encode(WireFrame.SIGNAL, Encoding.decodeBase64Url(bobId), byteArrayOf(FORGED))
            )
            assertEquals("the forged connection must be closed", -1, intruder.getInputStream().read())
        }

        assertTrue(alice.transport.isConnected(bobId))
        assertTrue(alice.transport.send(bobId, WireFrame.SIGNAL, byteArrayOf(30)))
        assertArrayEquals(byteArrayOf(30), bob.next()!!.frame.ciphertext)
    }

    @Test
    fun `a forged first frame never makes a peer appear connected`() {
        val alice = Peer(aliceId) { 0 }
        Socket(loopback, alice.port).use { intruder ->
            intruder.soTimeout = 5_000
            intruder.getOutputStream().write(
                WireFrame.encode(WireFrame.SIGNAL, Encoding.decodeBase64Url(bobId), byteArrayOf(FORGED))
            )
            assertEquals(-1, intruder.getInputStream().read())
        }
        assertFalse(alice.transport.isConnected(bobId))
        assertNull(alice.inbox.poll())
    }

    private fun card(userId: String) = ContactCard(
        userId = userId,
        displayName = "Peer",
        onionAddress = "a".repeat(56) + ".onion",
        identityKey = "",
        signingKey = "",
        registrationId = 1,
        signedPreKeyId = 1,
        signedPreKeyPublic = "",
        signedPreKeySignature = "",
        kyberPreKeyId = 1,
        kyberPreKeyPublic = "",
        kyberPreKeySignature = "",
        preKeyId = -1
    )

    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "condition not met in time" }
            Thread.sleep(10)
        }
    }

    private fun freePort(): Int = ServerSocket(0, 1, loopback).use { it.localPort }

    private fun proxy(target: () -> Int): Int {
        val server = ServerSocket(0, 8, loopback)
        closers += server::close
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val client = runCatching { server.accept() }.getOrNull() ?: break
                thread(isDaemon = true) {
                    runCatching {
                        val input = DataInputStream(client.getInputStream())
                        val output = client.getOutputStream()
                        input.readFully(ByteArray(3))
                        output.write(byteArrayOf(5, 0))
                        input.readFully(ByteArray(4))
                        val host = ByteArray(input.readUnsignedByte()).also(input::readFully)
                        check(String(host).endsWith(".onion"))
                        check(input.readUnsignedShort() == Limits.ONION_PORT)
                        val upstream = Socket(loopback, target())
                        output.write(byteArrayOf(5, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                        output.flush()
                        pipe(input, upstream.getOutputStream(), upstream)
                        pipe(upstream.getInputStream(), output, client)
                    }
                }
            }
        }
        return server.localPort
    }

    private fun pipe(from: InputStream, to: OutputStream, closeOnEnd: Socket) {
        thread(isDaemon = true) {
            val buffer = ByteArray(4096)
            runCatching {
                while (true) {
                    val read = from.read(buffer)
                    if (read < 0) break
                    to.write(buffer, 0, read)
                    to.flush()
                }
            }
            runCatching { closeOnEnd.close() }
        }
    }

    private companion object {
        const val FORGED: Byte = 99
    }
}
