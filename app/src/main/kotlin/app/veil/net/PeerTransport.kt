package app.veil.net

import app.veil.protocol.ContactCard
import app.veil.protocol.WireFrame
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

interface PeerTransport {
    data class PeerState(
        val userId: String,
        val connected: Boolean,
        val reconnecting: Boolean = false,
        val lastError: String? = null
    )

    val states: StateFlow<Map<String, PeerState>>

    /**
     * Receives every incoming frame. The listener calls `authenticated` once it has proved the frame
     * comes from `senderId`, before replying to it, and returns false when the connection that
     * carried the frame must be closed.
     */
    var listener: (suspend (senderId: String, frame: WireFrame.Decoded, authenticated: () -> Unit) -> Boolean)?

    fun start()
    fun stop()
    fun connect(card: ContactCard)
    fun disconnect(userId: String)
    fun isConnected(userId: String): Boolean
    /** Sends to [userId]; the frame itself carries this device's own id as its sender. */
    fun send(userId: String, kind: Int, ciphertext: ByteArray): Boolean
}

abstract class StatefulPeerTransport : PeerTransport {
    private val mutableStates = MutableStateFlow<Map<String, PeerTransport.PeerState>>(emptyMap())
    override val states: StateFlow<Map<String, PeerTransport.PeerState>> = mutableStates.asStateFlow()

    protected fun update(state: PeerTransport.PeerState) {
        mutableStates.update { it + (state.userId to state) }
    }

    protected fun clearStates() {
        mutableStates.value = emptyMap()
    }
}
