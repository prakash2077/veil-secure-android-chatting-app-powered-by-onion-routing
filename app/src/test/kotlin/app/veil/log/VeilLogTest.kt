package app.veil.log

import app.veil.protocol.CanonicalJson
import app.veil.protocol.PairingRequestPayload
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test

class VeilLogTest {
    @Test
    fun `parser errors never carry their input into the log`() {
        val secret = "do-not-log-this-secret"
        val failure = runCatching {
            CanonicalJson.json.decodeFromString(PairingRequestPayload.serializer(), "{\"pairingSecret\":\"$secret\" oops")
        }.exceptionOrNull()!!
        val logged = VeilLog.redact(IllegalStateException(failure.message, failure))!!
        assertFalse(logged.stackTraceToString().contains(secret))
    }

    @Test
    fun `other errors are logged as they are`() {
        val failure = IllegalStateException("Tor is not connected")
        assertSame(failure, VeilLog.redact(failure))
    }
}
