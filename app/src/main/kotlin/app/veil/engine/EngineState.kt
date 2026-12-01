package app.veil.engine

import app.veil.net.PeerTransport

data class EngineStatus(
    val running: Boolean = false,
    val tor: String = "off",
    val onionAddress: String? = null,
    val peers: Map<String, PeerTransport.PeerState> = emptyMap(),
    val lastError: String? = null,
    /** Bootstrap progress reported by Tor, 0-100. */
    val torProgress: Int = 0,
    /** Tor's own description of the current bootstrap step, when it has one. */
    val torSummary: String? = null,
    /** The pairing this device started and is still waiting on, if any. */
    val pairing: PairingStatus? = null
)

data class PairingStatus(
    val userId: String,
    val displayName: String,
    /** True once the request has been written to a live connection at least once. */
    val requestSent: Boolean = false
)
