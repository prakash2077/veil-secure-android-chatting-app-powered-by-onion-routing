package app.veil.net

import app.veil.log.VeilLog
import app.veil.protocol.ContactCard
import app.veil.protocol.Encoding
import app.veil.protocol.Limits
import app.veil.protocol.WireFrame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.atomic.AtomicBoolean

class TorTransport(
    private val localPort: Int,
    /** This device's user id, stamped on every outgoing frame so the receiver knows who sent it. */
    private val localUserId: () -> String?,
    private val socksPortProvider: () -> Int
) : StatefulPeerTransport() {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    // One peer can be reachable in both directions at once: it may dial us at the same moment we
    // dial it. Keeping a single entry per peer made the second connection close the first, which
    // silently dropped pairing requests and their answers.
    private val outbound = ConcurrentHashMap<String, Connection>()
    private val inbound = ConcurrentHashMap<String, Connection>()
    /** Peers with a dial in progress, so retries do not stack parallel dials to one onion. */
    private val dialing: MutableSet<String> = ConcurrentHashMap.newKeySet()
    // Separate budgets: strangers connecting to the onion service cannot starve our own dials.
    private val outboundLimit = Semaphore(Limits.MAX_CONCURRENT_CONNECTIONS)
    private val inboundLimit = Semaphore(Limits.MAX_CONCURRENT_CONNECTIONS)
    private val running = AtomicBoolean(false)
    private var server: ServerSocket? = null

    /** Tor's torrc forwards the onion service to 127.0.0.1, never to the IPv6 loopback. */
    private val loopback = InetAddress.getByAddress(byteArrayOf(127, 0, 0, 1))

    override var listener: (suspend (String, WireFrame.Decoded, () -> Unit) -> Boolean)? = null

    override fun start() {
        check(running.compareAndSet(false, true)) { "Transport already running" }
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val socket = ServerSocket()
        socket.reuseAddress = true
        // The onion service forwards to 127.0.0.1, so the listener must be there and not on ::1.
        socket.bind(java.net.InetSocketAddress(loopback, localPort))
        server = socket
        scope.launch { acceptLoop(socket) }
    }

    override fun stop() {
        if (!running.compareAndSet(true, false)) return
        server?.close()
        server = null
        outbound.values.forEach { it.close() }
        outbound.clear()
        inbound.values.forEach { it.close() }
        inbound.clear()
        dialing.clear()
        clearStates()
        scope.cancel()
    }

    override fun connect(card: ContactCard) {
        check(Limits.validOnionAddress(card.onionAddress))
        if (!running.get() || isConnected(card.userId)) return
        if (!dialing.add(card.userId)) return
        scope.launch {
            var socket: Socket? = null
            var permit = false
            var connection: Connection? = null
            try {
                permit = outboundLimit.tryAcquire()
                if (!permit) {
                    VeilLog.w(VeilLog.TRANSPORT, "connect refused: connection limit reached")
                    update(PeerTransport.PeerState(card.userId, false, true, "Connection limit reached"))
                    return@launch
                }
                publish(card.userId)
                VeilLog.d(VeilLog.TRANSPORT) {
                    "connecting to ${VeilLog.onion(card.onionAddress)} over port ${socksPortProvider()}"
                }
                socket = Socks5Socket.connect(socksPortProvider(), card.onionAddress, Limits.ONION_PORT)
                // A dial that finishes after stop() must not leave a live socket behind.
                if (!running.get()) throw IOException("Transport stopped")
                configure(socket)
                val established = Connection(card.userId, socket)
                connection = established
                outbound.put(card.userId, established)?.close()
                dialing.remove(card.userId)
                publish(card.userId)
                VeilLog.i(
                    VeilLog.TRANSPORT,
                    "connected to ${VeilLog.onion(card.onionAddress)}"
                )
                readLoop(established)
            } catch (error: Exception) {
                socket?.closeQuietly()
                VeilLog.w(
                    VeilLog.TRANSPORT,
                    "connect to ${VeilLog.onion(card.onionAddress)} failed: ${error.safeMessage()}",
                    error
                )
                publish(card.userId, error.safeMessage())
            } finally {
                // Only clear the dialing mark if this attempt never produced a connection; a newer
                // dial may own it by now.
                if (connection == null) dialing.remove(card.userId)
                if (permit) outboundLimit.release()
            }
        }
    }

    override fun disconnect(userId: String) {
        outbound.remove(userId)?.close()
        inbound.remove(userId)?.close()
        update(PeerTransport.PeerState(userId, false, false))
    }

    override fun isConnected(userId: String): Boolean =
        live(outbound[userId]) != null || live(inbound[userId]) != null

    private fun live(connection: Connection?): Connection? =
        connection?.takeIf { !it.closed.get() }

    /** Whichever side of the peer has a usable socket; outgoing first so replies reuse a dial. */
    private fun connectionFor(userId: String): Connection? =
        live(outbound[userId]) ?: live(inbound[userId])

    /** Reports what is true now, so one failed socket never hides another that still works. */
    private fun publish(userId: String, error: String? = null) {
        val connected = isConnected(userId)
        update(PeerTransport.PeerState(userId, connected, !connected, if (connected) null else error))
    }

    override fun send(userId: String, kind: Int, ciphertext: ByteArray): Boolean {
        val connection = connectionFor(userId) ?: run {
            VeilLog.w(VeilLog.TRANSPORT, "send without a connection; the peer is not connected")
            return false
        }
        val sender = localUserId() ?: run {
            VeilLog.w(VeilLog.TRANSPORT, "send without a local identity")
            return false
        }
        return try {
            // The frame names its sender. [userId] only selects the socket.
            val frame = WireFrame.encode(kind, Encoding.decodeBase64Url(sender), ciphertext)
            synchronized(connection.output) {
                connection.output.write(frame)
                connection.output.flush()
            }
            true
        } catch (error: IOException) {
            VeilLog.w(VeilLog.TRANSPORT, "write to the peer failed", error)
            connection.close()
            false
        }
    }

    private fun acceptLoop(serverSocket: ServerSocket) {
        while (running.get()) {
            val socket = try {
                serverSocket.accept()
            } catch (_: SocketException) {
                break
            } catch (_: IOException) {
                continue
            }
            if (!inboundLimit.tryAcquire()) {
                VeilLog.w(VeilLog.TRANSPORT, "incoming connection refused: connection limit reached")
                socket.closeQuietly()
                continue
            }
            scope.launch { serve(socket) }
        }
    }

    /**
     * An incoming socket is only a claim until one of its frames authenticates. It is not used for
     * sending, and displaces nothing, before the listener confirms who is on the other end.
     */
    private suspend fun serve(socket: Socket) {
        try {
            configure(socket)
            socket.soTimeout = Limits.HANDSHAKE_TIMEOUT_MILLIS
            val input = DataInputStream(socket.getInputStream())
            val first = WireFrame.decode(input)
            val userId = Encoding.base64Url(first.senderId)
            check(Limits.validUserId(userId) && userId != localUserId())
            val connection = Connection(userId, socket, input)
            if (!dispatch(connection, first) || !connection.authenticated.get()) {
                VeilLog.w(VeilLog.TRANSPORT, "incoming connection did not authenticate; closing it")
                drop(connection)
                return
            }
            socket.soTimeout = Limits.SOCKET_IDLE_TIMEOUT_MILLIS.toInt()
            readLoop(connection)
        } catch (error: Exception) {
            VeilLog.w(VeilLog.TRANSPORT, "incoming connection failed", error)
            socket.closeQuietly()
        } finally {
            inboundLimit.release()
        }
    }

    private fun register(connection: Connection) {
        if (!connection.authenticated.compareAndSet(false, true)) return
        if (outbound[connection.userId] === connection) return
        if (!running.get() || connection.closed.get()) return
        inbound.put(connection.userId, connection)?.takeIf { it !== connection }?.close()
        publish(connection.userId)
    }

    private suspend fun readLoop(connection: Connection) {
        try {
            while (running.get() && !connection.closed.get()) {
                val frame = WireFrame.decode(connection.input)
                if (!dispatch(connection, frame)) break
            }
        } catch (error: kotlinx.coroutines.CancellationException) {
            throw error
        } catch (error: Exception) {
            VeilLog.d(VeilLog.TRANSPORT) { "connection ended: ${error.javaClass.simpleName}" }
        } finally {
            drop(connection)
        }
    }

    /** Closes exactly this socket; other connections to the same peer are left alone. */
    private fun drop(connection: Connection) {
        connection.close()
        val removedOutbound = outbound.remove(connection.userId, connection)
        val removedInbound = inbound.remove(connection.userId, connection)
        if (running.get() && (removedOutbound || removedInbound)) publish(connection.userId)
    }

    private suspend fun dispatch(connection: Connection, frame: WireFrame.Decoded): Boolean {
        check(Encoding.base64Url(frame.senderId) == connection.userId)
        val handler = listener ?: return false
        return handler(connection.userId, frame) { register(connection) }
    }

    private fun configure(socket: Socket) {
        socket.tcpNoDelay = true
        socket.keepAlive = true
        socket.soTimeout = Limits.SOCKET_IDLE_TIMEOUT_MILLIS.toInt()
    }

    private fun Throwable.safeMessage(): String = when (this) {
        is IOException -> "Tor connection failed"
        is IllegalArgumentException -> "Invalid connection parameters"
        else -> "Connection failed"
    }

    private class Connection(
        val userId: String,
        private val socket: Socket,
        input: DataInputStream? = null
    ) {
        val input = input ?: DataInputStream(socket.getInputStream())
        val output = DataOutputStream(socket.getOutputStream())
        val closed = AtomicBoolean(false)
        val authenticated = AtomicBoolean(false)
        fun close() {
            if (closed.compareAndSet(false, true)) socket.closeQuietly()
        }
    }
}
