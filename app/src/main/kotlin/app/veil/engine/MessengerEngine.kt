package app.veil.engine

import android.content.Context
import android.net.Uri
import app.veil.crypto.SignalSessionManager
import app.veil.crypto.VeilCrypto
import app.veil.data.ContactRecord
import app.veil.data.ContactRepository
import app.veil.data.GroupRecord
import app.veil.data.GroupRepository
import app.veil.data.IdentityRepository
import app.veil.data.InviteManager
import app.veil.data.MediaChunkReader
import app.veil.data.MediaRepository
import app.veil.data.MediaSender
import app.veil.data.MessageRecord
import app.veil.data.MessageRepository

import app.veil.data.SignalStore
import app.veil.log.VeilLog
import app.veil.net.PeerTransport
import app.veil.net.TorClientAuth
import app.veil.notifications.NotificationPresenter
import app.veil.protocol.AckPayload
import app.veil.protocol.CanonicalJson
import app.veil.protocol.ChatPayload
import app.veil.protocol.ContactCard
import app.veil.protocol.Encoding
import app.veil.protocol.Envelope
import app.veil.protocol.GroupPlaintext
import app.veil.protocol.Limits
import app.veil.protocol.MediaChunkPayload
import app.veil.protocol.MediaCompletePayload
import app.veil.protocol.MediaMetaPayload
import app.veil.protocol.PairingRequestPayload
import app.veil.protocol.ReactionPayload
import app.veil.protocol.SignedInvite
import app.veil.protocol.Signing
import app.veil.protocol.WireFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class MessengerEngine(
    private val context: Context,
    private val identityRepo: IdentityRepository,
    private val contactRepo: ContactRepository,
    private val messageRepo: MessageRepository,
    private val groupRepo: GroupRepository,
    private val mediaRepo: MediaRepository,
    private val inviteManager: InviteManager,
    private val sessionManager: SignalSessionManager,
    private val store: SignalStore,
    private val peerTransport: PeerTransport,
    private val authStore: TorClientAuth,
    private val notificationPresenter: NotificationPresenter,
    private val attachmentSender: MediaSender,
    private val preKeys: app.veil.data.PreKeyManager
) : HandlerContext {
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val featureRegistry = FeatureRegistry()
    private val pendingAcks = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()
    private val outgoingMutex = Mutex()
    private val unknownPreKeyTimes = ArrayDeque<Long>()
    /** Serializes every change to the pairing attempt: import, retry, cancel and expiry. */
    private val pairingMutex = Mutex()
    private val outgoingScope = object : HandlerContext.OutgoingScope {
        override suspend fun send(
            userId: String,
            type: String,
            payload: JsonObject,
            messageId: String,
            counter: Long?
        ): Boolean = sendEnvelopeUnlocked(userId, type, payload, messageId, counter)

        override suspend fun send(envelope: Envelope): Boolean = sendEnvelopeUnlocked(envelope)
    }
    private val status = MutableStateFlow(EngineStatus())
    private var pairingSilenceReported = false
    @Volatile private var pairingRequestSent = false
    override val identity: IdentityRepository get() = identityRepo
    override val contacts: ContactRepository get() = contactRepo
    override val messages: MessageRepository get() = messageRepo
    override val groups: GroupRepository get() = groupRepo
    override val media: MediaRepository get() = mediaRepo
    override val invites: InviteManager get() = inviteManager
    override val sessions: SignalSessionManager get() = sessionManager
    override val transport: PeerTransport get() = peerTransport
    override val clientAuth: TorClientAuth get() = authStore
    override val notifications: NotificationPresenter get() = notificationPresenter
    override val registry: FeatureRegistry get() = featureRegistry

    val state: StateFlow<EngineStatus> = status.asStateFlow()

    init {
        featureRegistry.register(PairingHandler(this))
        featureRegistry.register(DirectHandler(this))
        featureRegistry.register(MediaHandler(this))
        featureRegistry.register(GroupHandler(
            this, store,
            { id, delivered -> pendingAcks.remove(id)?.complete(delivered) },
            { id, ack ->
                if (ack == null) pendingAcks.remove(id) else pendingAcks[id] = ack
            }
        ))
    }

    fun start() {
        if (status.value.running) return
        if (!scope.isActive) scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        identity.requireIdentity()
        // Nothing can still be in flight on a connection that does not exist yet.
        media.failUnfinished()
        cleanupExpiredInvites()
        status.value = EngineStatus(
            running = true,
            tor = "starting",
            torProgress = status.value.torProgress,
            torSummary = status.value.torSummary
        )
        refreshPairingStatus()
        transport.listener = ::receive
        transport.start()
        VeilLog.i(
            VeilLog.ENGINE,
            "engine started; connecting to ${contacts.contacts.value.size} known contacts"
        )
        contacts.contacts.value.forEach { transport.connect(it.card()) }
        scope.launch { resumePairing() }
        scope.launch { maintainConnections() }
        // A pairing request goes out the moment its socket comes up, not at the next retry tick.
        scope.launch {
            var wasConnected = false
            transport.states.collect { peers ->
                val pending = status.value.pairing
                val connected = pending != null && peers[pending.userId]?.connected == true
                if (connected && !wasConnected) scope.launch { resumePairing() }
                wasConnected = connected
            }
        }
        scope.launch {
            transport.states.collect { peers -> status.value = status.value.copy(peers = peers) }
        }
    }

    fun stop() {
        if (!status.value.running) return
        VeilLog.i(VeilLog.ENGINE, "engine stopped")
        status.value = status.value.copy(running = false, tor = "off", peers = emptyMap())
        transport.stop()
        pendingAcks.values.forEach { it.complete(false) }
        pendingAcks.clear()
        scope.cancel()
    }

    fun setTorState(tor: String, onionAddress: String?) {
        VeilLog.i(
            VeilLog.ENGINE,
            "tor state $tor; onion ${VeilLog.onion(onionAddress)}"
        )
        status.value = status.value.copy(
            tor = tor,
            onionAddress = onionAddress,
            lastError = null,
            torProgress = if (tor == "on") 100 else status.value.torProgress,
            torSummary = if (tor == "on") "Connected" else status.value.torSummary
        )
        if (tor == "on" && status.value.running) {
            val address = onionAddress
            if (address == null) {
                VeilLog.e(VeilLog.ENGINE, "Tor reported connected without an onion address")
                return
            }
            // Neither the identity write nor a single contact reconnect may take the engine down:
            // the caller is usually the service, whose failure path stops Tor altogether.
            runCatching { identity.setOnionAddress(address) }
                .onFailure { VeilLog.e(VeilLog.ENGINE, "could not store the onion address", it) }
            contacts.contacts.value.forEach { contact ->
                runCatching { transport.connect(contact.card()) }
                    .onFailure {
                        VeilLog.w(
                            VeilLog.ENGINE,
                            "could not connect to ${VeilLog.onion(contact.onionAddress)}",
                            it
                        )
                    }
            }
            scope.launch { resumePairing() }
        }
    }

    /** Bootstrap progress reported while Tor is still coming up, before the engine starts. */
    fun setTorProgress(progress: Int, summary: String?) {
        if (status.value.tor == "on" || progress >= 100) return
        if (status.value.torProgress == progress && status.value.torSummary == summary) return
        status.value = status.value.copy(torProgress = progress, torSummary = summary)
    }

    override fun reportError(message: String) {
        VeilLog.e(VeilLog.ENGINE, "error reported: $message")
        status.value = status.value.copy(lastError = message)
    }

    suspend fun createInvite(): String = withContext(Dispatchers.IO) {
        if (status.value.tor != "on") {
            VeilLog.w(
                VeilLog.ENGINE,
                "invite refused: engine reports tor=${status.value.tor}, running=${status.value.running}, " +
                    "progress=${status.value.torProgress}"
            )
        }
        require(status.value.tor == "on") { "Tor is not connected" }
        cleanupExpiredInvites()
        val invite = invites.create()
        // No client-authorization file is written for our own onion service: the invitee installs
        // the key it needs, while a second entry for one address in our own ClientOnionAuthDir makes
        // tor refuse to start the next time Veil launches.
        VeilLog.i(
            VeilLog.ENGINE,
            "invite ${invite.payload.inviteId.take(8)} created; expires ${invite.payload.expiresAt}"
        )
        invites.encode(invite)
    }

    suspend fun importInvite(encoded: String) = withContext(Dispatchers.IO) {
        if (status.value.tor != "on") {
            VeilLog.w(
                VeilLog.ENGINE,
                "import refused: engine reports tor=${status.value.tor}, running=${status.value.running}"
            )
        }
        require(status.value.tor == "on") { "Tor is not connected" }
        pairingMutex.withLock {
            cleanupExpiredInvites()
            val invite = invites.decode(encoded)
            val card = invite.payload.card
            val remoteId = card.userId
            val local = identity.requireIdentity()
            VeilLog.i(VeilLog.ENGINE, "invite decoded for ${VeilLog.onion(card.onionAddress)}")
            require(remoteId != local.userId && card.onionAddress != local.onionAddress) {
                "This is your own invite. Send it to the person you want to add."
            }
            require(contacts.get(remoteId) == null) { "This contact is already paired" }
            require(contacts.contacts.value.none { it.onionAddress == card.onionAddress }) {
                "That onion address already belongs to another contact"
            }
            val pending = invites.pendingInvite()
            if (pending != null && pending.payload.inviteId == invite.payload.inviteId &&
                invites.pairingLocal() != null
            ) {
                // The same link again: keep the session the inviter may already have answered.
                VeilLog.i(VeilLog.ENGINE, "this invite is already being paired; retrying now")
            } else {
                if (pending != null || invites.pairingLocal() != null) {
                    VeilLog.w(VeilLog.ENGINE, "replacing an unfinished pairing with the new invite")
                    cancelPairingLocked()
                }
                preparePairing(encoded, invite)
            }
        }
        scope.launch { resumePairing() }
        Unit
    }

    private fun preparePairing(encoded: String, invite: SignedInvite) {
        val remoteId = invite.payload.card.userId
        try {
            clientAuth.install(
                invite.payload.card.onionAddress,
                Encoding.decodeBase32(invite.payload.torClientAuthPrivate),
                "out:$remoteId"
            )
            // Never installed locally: an authorization entry for our own onion service is useless,
            // and a second one makes tor reject its configuration.
            val (_, torPrivate) = VeilCrypto.torClientAuthKeyPair()
            val card = invites.createLocalCard()
            sessions.initiate(invite.payload.card)
            invites.savePending(encoded)
            invites.savePairingLocal(
                InviteManager.PairingLocalState(card, Encoding.base32(torPrivate), "in:$remoteId")
            )
            pairingSilenceReported = false
            pairingRequestSent = false
            status.value = status.value.copy(lastError = null)
            refreshPairingStatus()
        } catch (error: Exception) {
            VeilLog.e(VeilLog.ENGINE, "could not start pairing", error)
            runCatching { clientAuth.revoke("out:$remoteId") }
            invites.clearPending()
            invites.clearPairingLocal()
            store.deleteUnknownState(remoteId)
            refreshPairingStatus()
            throw error
        }
    }

    suspend fun sendText(contactId: String, body: String): Boolean = withContext(Dispatchers.IO) {
        val contact = contacts.require(contactId)
        require(contact.verified) { "Verify this contact before sending" }
        require(transport.isConnected(contactId)) { "Contact is offline" }
        MessageRepository.validateBody(body)
        val conversationId = app.veil.data.ConversationRecord.directId(contactId)
        // On the wire a direct conversation is named after its sender; that is also the name the
        // recipient stores it under. All direct traffic shares that one counter sequence.
        val wireId = wireConversationId()
        val payload = ChatPayload(wireId, body)
        withOutgoingLock { scope ->
            val counter = messages.nextOutgoingCounter(identity.requireIdentity().userId, wireId)
            val messageId = UUID.randomUUID().toString()
            messages.insertOutgoing(conversationId, identity.requireIdentity().userId, body, counter, messageId)
            val sent = scope.send(
                contactId, Envelope.TYPE_CHAT, Signing.payload(payload, ChatPayload.serializer()), messageId, counter
            )
            if (!sent) messages.markFailed(messageId)
            sent
        }
    }

    suspend fun sendReaction(contactId: String, targetMessageId: String, emoji: String): Boolean = withContext(Dispatchers.IO) {
        val contact = contacts.require(contactId)
        require(contact.verified && transport.isConnected(contactId))
        require(messages.messages(app.veil.data.ConversationRecord.directId(contactId)).value.any { it.id == targetMessageId })
        MediaRepository.validateEmoji(emoji)
        val payload = ReactionPayload(targetMessageId, emoji, wireConversationId())
        val sent = send(contactId, Envelope.TYPE_REACTION, Signing.payload(payload, ReactionPayload.serializer()))
        if (sent) media.addReaction(targetMessageId, identity.requireIdentity().userId, emoji)
        sent
    }

    /** Attachments move one at a time; the receiver abandons an older one when a newer starts. */
    private val mediaMutex = Mutex()
    private val transferState = MutableStateFlow<Map<String, Float>>(emptyMap())
    /** Share of each outgoing attachment, by message id, that has been written to the connection. */
    val transfers: StateFlow<Map<String, Float>> = transferState.asStateFlow()

    private fun progress(messageId: String, value: Float?) = transferState.update {
        if (value == null) it - messageId else it + (messageId to value)
    }

    suspend fun sendMedia(contactId: String, uri: Uri, caption: String): Boolean = withContext(Dispatchers.IO) {
        mediaMutex.withLock {
            var messageId: String? = null
            try {
                transferDirect(contactId, uri, caption) { messageId = it }
            } catch (error: Exception) {
                // Whatever interrupted it, the bubble must not go on claiming it was sent.
                messageId?.let(::failMedia)
                throw error
            } finally {
                messageId?.let { progress(it, null) }
            }
        }
    }

    private fun failMedia(messageId: String) {
        messages.markFailed(messageId)
        media.attachmentForMessage(messageId)?.let { media.markFailed(it.id) }
    }

    private suspend fun transferDirect(
        contactId: String,
        uri: Uri,
        caption: String,
        started: (String) -> Unit
    ): Boolean {
        val contact = contacts.require(contactId)
        require(contact.verified && transport.isConnected(contactId)) { "Contact is offline" }
        val prepared = attachmentSender.prepare(
            uri, app.veil.data.ConversationRecord.directId(contactId), caption, identity.requireIdentity().userId
        )
        val localId = identity.requireIdentity().userId
        val messageId = UUID.randomUUID().toString()
        val wireId = wireConversationId()
        val metaPayload = Signing.payload(prepared.meta.copy(conversationId = wireId), MediaMetaPayload.serializer())
        val metaSent = withOutgoingLock { scope ->
            val counter = messages.nextOutgoingCounter(localId, wireId)
            messages.insertOutgoing(prepared.meta.conversationId, localId, caption, counter, messageId, allowBlank = true)
            media.attachToMessage(messageId, prepared.meta.attachmentId)
            started(messageId)
            progress(messageId, 0f)
            scope.send(contactId, Envelope.TYPE_MEDIA_META, metaPayload, messageId, counter)
        }
        if (!metaSent) {
            messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId); return false
        }
        val reader = MediaChunkReader(prepared)
        try {
            for (index in 0 until reader.chunkCount) {
                val payload = MediaChunkPayload(prepared.meta.attachmentId, index, Encoding.base64Url(reader.read(index)))
                if (!send(
                        contactId, Envelope.TYPE_MEDIA_CHUNK,
                        Signing.payload(payload, MediaChunkPayload.serializer())
                    )) {
                    messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId); return false
                }
                progress(messageId, (index + 1f) / reader.chunkCount)
            }
        } finally {
            reader.close()
        }
        val complete = MediaCompletePayload(prepared.meta.attachmentId)
        val sent = send(
            contactId, Envelope.TYPE_MEDIA_COMPLETE,
            Signing.payload(complete, MediaCompletePayload.serializer())
        )
        if (!sent) { messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId) }
        return sent
    }

    suspend fun createGroup(name: String, contactIds: List<String>) = withContext(Dispatchers.IO) {
        require(contactIds.distinct().size in 1..Limits.MAX_GROUP_MEMBERS - 1)
        val selected = contactIds.map(contacts::require)
        groupHandler.create(name, selected)
    }

    suspend fun sendGroupText(groupId: String, body: String): Boolean = withContext(Dispatchers.IO) {
        val group = groups.require(groupId)
        require(group.state == GroupRecord.ACTIVE)
        MessageRepository.validateBody(body)
        val messageId = UUID.randomUUID().toString()
        val result = groupHandler.send(groupId, GroupPlaintext.TYPE_GROUP_CHAT, Signing.payload(
            ChatPayload(groupId, body), ChatPayload.serializer()
        ), messageId, expectAck = true)
        messages.insertOutgoing(groupId, identity.requireIdentity().userId, body, result.counter, messageId)
        if (!result.delivered) messages.markFailed(messageId)
        result.delivered
    }

    suspend fun sendGroupReaction(groupId: String, targetMessageId: String, emoji: String): Boolean = withContext(Dispatchers.IO) {
        val group = groups.require(groupId)
        require(group.state == GroupRecord.ACTIVE)
        require(messages.messages(groupId).value.any { it.id == targetMessageId })
        MediaRepository.validateEmoji(emoji)
        val sent = groupHandler.send(groupId, GroupPlaintext.TYPE_GROUP_REACTION, Signing.payload(
            ReactionPayload(targetMessageId, emoji), ReactionPayload.serializer()
        ), expectAck = false).delivered
        if (sent) media.addReaction(targetMessageId, identity.requireIdentity().userId, emoji)
        sent
    }

    suspend fun sendGroupMedia(groupId: String, uri: Uri, caption: String): Boolean = withContext(Dispatchers.IO) {
        mediaMutex.withLock {
            var messageId: String? = null
            try {
                transferGroup(groupId, uri, caption) { messageId = it }
            } catch (error: Exception) {
                messageId?.let(::failMedia)
                throw error
            } finally {
                messageId?.let { progress(it, null) }
            }
        }
    }

    private suspend fun transferGroup(
        groupId: String,
        uri: Uri,
        caption: String,
        started: (String) -> Unit
    ): Boolean {
        val group = groups.require(groupId)
        require(group.state == GroupRecord.ACTIVE)
        val prepared = attachmentSender.prepare(uri, groupId, caption, identity.requireIdentity().userId)
        val localId = identity.requireIdentity().userId
        val messageId = UUID.randomUUID().toString()
        val metaResult = groupHandler.send(groupId, GroupPlaintext.TYPE_GROUP_MEDIA_META,
            Signing.payload(prepared.meta, MediaMetaPayload.serializer()), messageId, expectAck = true)
        messages.insertOutgoing(groupId, localId, caption, metaResult.counter, messageId, allowBlank = true)
        media.attachToMessage(messageId, prepared.meta.attachmentId)
        started(messageId)
        progress(messageId, 0f)
        if (!metaResult.delivered) {
            messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId); return false
        }
        val reader = MediaChunkReader(prepared)
        try {
            for (index in 0 until reader.chunkCount) {
                val payload = MediaChunkPayload(prepared.meta.attachmentId, index, Encoding.base64Url(reader.read(index)))
                if (!groupHandler.send(groupId, GroupPlaintext.TYPE_GROUP_MEDIA_CHUNK,
                        Signing.payload(payload, MediaChunkPayload.serializer()), expectAck = false).delivered) {
                    messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId); return false
                }
                progress(messageId, (index + 1f) / reader.chunkCount)
            }
        } finally { reader.close() }
        val sent = groupHandler.send(groupId, GroupPlaintext.TYPE_GROUP_MEDIA_COMPLETE,
            Signing.payload(MediaCompletePayload(prepared.meta.attachmentId), MediaCompletePayload.serializer()), expectAck = true).delivered
        if (!sent) { messages.markFailed(messageId); media.markFailed(prepared.meta.attachmentId) }
        return sent
    }

    suspend fun leaveGroup(groupId: String): Boolean = withContext(Dispatchers.IO) {
        val group = groups.require(groupId)
        val payload = app.veil.protocol.GroupLeavePayload(groupId, group.epoch)
        try {
            send(group.ownerId, Envelope.TYPE_GROUP_LEAVE, Signing.payload(payload, app.veil.protocol.GroupLeavePayload.serializer()))
        } finally {
            groupHandler.leaveLocally(groupId)
        }
    }

    fun verifyContact(contactId: String) = contacts.markVerified(contactId)

    suspend fun deleteContact(contactId: String) = withContext(Dispatchers.IO) {
        val contact = contacts.get(contactId) ?: return@withContext
        val conversationId = app.veil.data.ConversationRecord.directId(contactId)
        transport.disconnect(contactId)
        clientAuth.revoke(contact.torAuthKey)
        clientAuth.revoke(contact.inboundAuthKey)
        // Encrypted files and cached transcripts do not go away with the database cascade.
        media.deleteForConversation(conversationId)
        messages.deleteConversation(conversationId)
        contacts.delete(contactId)
        notifications.cancelConversation(conversationId)
    }

    private suspend fun receive(senderId: String, frame: WireFrame.Decoded, authenticated: () -> Unit): Boolean {
        var failing = "frame"
        var verified = false
        val hadSession = sessions.hasSession(senderId)
        return try {
            require(Limits.validUserId(senderId) && Encoding.base64Url(frame.senderId) == senderId)
            require(senderId != identity.requireIdentity().userId) { "Frame claims to come from this device" }
            val unknown = contacts.get(senderId) == null
            if (unknown && frame.kind == app.veil.protocol.WireFrame.PREKEY) {
                require(tryAcquireUnknownPreKey()) { "Unknown prekey rate limit" }
            }
            val plaintext = sessions.decrypt(senderId, frame)
            require(plaintext.size <= Limits.MAX_FRAME_BYTES)
            require(sessions.identityMatches(senderId)) { "Sender id does not match its identity key" }
            val envelope = CanonicalJson.json.decodeFromString(Envelope.serializer(), String(plaintext, Charsets.UTF_8))
            failing = envelope.type
            require(envelope.senderId == senderId && envelope.isValid(System.currentTimeMillis()))
            verifyEnvelopeSignature(envelope)
            require(envelope.scope == scopeFor(envelope.type, envelope.payload, identity.requireIdentity().userId))
            verified = true
            authenticated()
            val handler = registry.handler(envelope.type) ?: error("Unsupported message type")
            handler.handle(envelope)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            // A handler that fails used to disconnect without a trace, so a peer that refused a
            // pairing looked identical to one that was offline.
            VeilLog.e(VeilLog.ENGINE, "inbound $failing from ${VeilLog.onion(senderId)} failed", error)
            val known = contacts.get(senderId) != null
            val pairingPeer = runCatching { invites.pendingInvite()?.payload?.card?.userId }.getOrNull() == senderId
            // Only discard state this frame created. Anyone can claim a sender id, so a bad frame
            // must not be able to destroy a session that already existed.
            if (!known && !pairingPeer && !hadSession) {
                store.deleteUnknownState(senderId)
                preKeys.ensureSupply()
            }
            // An authenticated contact keeps its connection (for example a message sent before this
            // side verified it). The peer we are pairing with may ping before its accept arrives.
            (verified && known) || (pairingPeer && !verified && failing != "frame")
        }
    }

    private fun verifyEnvelopeSignature(envelope: Envelope) {
        val publicKey = when (envelope.type) {
            Envelope.TYPE_PAIRING_REQUEST -> {
                val payload = CanonicalJson.json.decodeFromJsonElement(PairingRequestPayload.serializer(), envelope.payload)
                ContactRepository.validateCard(payload.card)
                require(payload.card.userId == envelope.senderId)
                Encoding.decodeBase64Url(payload.card.signingKey)
            }
            Envelope.TYPE_PAIRING_ACCEPT, Envelope.TYPE_PAIRING_REJECT -> {
                val pending = invites.pendingInvite() ?: error("No pending pairing")
                require(pending.payload.card.userId == envelope.senderId)
                Encoding.decodeBase64Url(pending.payload.card.signingKey)
            }
            else -> contacts.require(envelope.senderId).signingKey
        }
        val signature = Encoding.decodeBase64Url(envelope.signature)
        check(VeilCrypto.verify(Signing.envelopeBytes(envelope.copy(signature = "")), signature, publicKey)) {
            "Invalid envelope signature"
        }
    }

    override suspend fun send(userId: String, type: String, payload: JsonObject, messageId: String): Boolean =
        withOutgoingLock { it.send(userId, type, payload, messageId) }

    override suspend fun send(envelope: Envelope): Boolean =
        withOutgoingLock { it.send(envelope) }

    private suspend fun sendEnvelopeUnlocked(
        userId: String,
        type: String,
        payload: JsonObject,
        messageId: String = UUID.randomUUID().toString(),
        counter: Long? = null
    ): Boolean {
        // Encrypting for a peer that is not there only burns ratchet keys and counters.
        if (!transport.isConnected(userId)) return false
        val local = identity.requireIdentity()
        val scope = scopeFor(type, payload, userId)
        val allocatedCounter = counter ?: messages.nextOutgoingCounter(local.userId, scope)
        val timestamp = System.currentTimeMillis()
        val unsigned = Envelope(
            version = Limits.PROTOCOL_VERSION,
            type = type,
            senderId = local.userId,
            messageId = messageId,
            counter = allocatedCounter,
            scope = scope,
            timestamp = timestamp,
            payload = payload,
            signature = ""
        )
        val envelope = unsigned.copy(signature = Encoding.base64Url(
            VeilCrypto.sign(Signing.envelopeBytes(unsigned), local.signingSecret)
        ))
        val encrypted = sessions.encrypt(userId, CanonicalJson.json.encodeToString(Envelope.serializer(), envelope).toByteArray())
        return transport.send(userId, encrypted.kind, encrypted.ciphertext)
    }

    private suspend fun sendEnvelopeUnlocked(envelope: Envelope): Boolean = sendEnvelopeUnlocked(
        envelope.senderId, envelope.type, envelope.payload, envelope.messageId, envelope.counter
    )

    private fun scopeFor(type: String, payload: JsonObject, targetUserId: String): String = when (type) {
        Envelope.TYPE_CHAT, Envelope.TYPE_ACK, Envelope.TYPE_MEDIA_META, Envelope.TYPE_REACTION ->
            (payload.getValue("conversationId") as JsonPrimitive).content
        Envelope.TYPE_MEDIA_CHUNK, Envelope.TYPE_MEDIA_COMPLETE -> "media:$targetUserId"
        Envelope.TYPE_GROUP_INVITE, Envelope.TYPE_GROUP_KEYS, Envelope.TYPE_GROUP_READY,
        Envelope.TYPE_GROUP_COMMIT, Envelope.TYPE_GROUP_LEAVE, Envelope.TYPE_GROUP_REMOVED ->
            "group:${(payload.getValue("groupId") as JsonPrimitive).content}"
        Envelope.TYPE_GROUP_RELAY -> "relay:${(payload.getValue("groupId") as JsonPrimitive).content}"
        Envelope.TYPE_GROUP_RELAY_ACK -> "relay-ack:$targetUserId"
        Envelope.TYPE_PAIRING_REQUEST, Envelope.TYPE_PAIRING_ACCEPT, Envelope.TYPE_PAIRING_REJECT -> "pairing"
        Envelope.TYPE_PING, Envelope.TYPE_PONG -> "control:$targetUserId"
        else -> error("Unsupported message scope")
    }

    override fun acceptControl(envelope: Envelope): Boolean =
        messages.acceptControl(envelope.senderId, envelope.scope, envelope.counter)
    override suspend fun <T> withOutgoingLock(block: suspend (HandlerContext.OutgoingScope) -> T): T =
        outgoingMutex.withLock { block(outgoingScope) }
    override fun disconnect(userId: String) = transport.disconnect(userId)
    override fun pairingEnded() {
        pairingSilenceReported = false
        pairingRequestSent = false
        status.value = status.value.copy(lastError = null)
        refreshPairingStatus()
    }

    fun dismissError() {
        status.value = status.value.copy(lastError = null)
    }

    private fun wireConversationId(): String =
        app.veil.data.ConversationRecord.directId(identity.requireIdentity().userId)

    private fun refreshPairingStatus() {
        val card = runCatching { invites.pendingInvite()?.payload?.card }.getOrNull()
        status.value = status.value.copy(
            pairing = card?.let { PairingStatus(it.userId, it.displayName, pairingRequestSent) }
        )
    }

    private fun tryAcquireUnknownPreKey(): Boolean = synchronized(unknownPreKeyTimes) {
        val cutoff = System.currentTimeMillis() - 60_000L
        while (unknownPreKeyTimes.isNotEmpty() && unknownPreKeyTimes.first() < cutoff) {
            unknownPreKeyTimes.removeFirst()
        }
        if (unknownPreKeyTimes.size >= 10) return false
        unknownPreKeyTimes.addLast(System.currentTimeMillis())
        true
    }

    private fun cleanupExpiredInvites() {
        invites.expiredInvites().forEach { inviteId ->
            clientAuth.revoke("in:invite:$inviteId")
            invites.deleteInvite(inviteId)
        }
        invites.expiredPendingInvite()?.let { expired ->
            val local = invites.pairingLocal()
            if (local != null) {
                clientAuth.revoke("out:${expired.payload.card.userId}")
                clientAuth.revoke(local.inboundAuthKey)
            }
            invites.clearPending()
            invites.clearPairingLocal()
            store.deleteUnknownState(expired.payload.card.userId)
            pairingEnded()
            reportError(
                "The invite from ${expired.payload.card.displayName} expired before they answered. " +
                    "Ask for a new link."
            )
        }
    }

    /**
     * Drops a pairing attempt and everything it installed. Safe to call when nothing is pending; the
     * invite used for the attempt may already be consumed, so a new link is needed after cancelling.
     */
    suspend fun cancelPairing() = withContext(Dispatchers.IO) {
        pairingMutex.withLock { cancelPairingLocked() }
    }

    private fun cancelPairingLocked() {
        // Read the raw record: an expired invite must still be cancellable.
        val pending = runCatching { invites.pendingInvite() ?: invites.expiredPendingInvite() }.getOrNull()
        val local = invites.pairingLocal()
        val remoteId = pending?.payload?.card?.userId
        runCatching { invites.clearPending() }
        runCatching { invites.clearPairingLocal() }
        runCatching { invites.clearPairingStartedAt() }
        remoteId?.let { id ->
            if (contacts.get(id) == null) {
                runCatching { clientAuth.revoke("out:$id") }
                local?.let { runCatching { clientAuth.revoke(it.inboundAuthKey) } }
                runCatching { transport.disconnect(id) }
                runCatching { store.deleteUnknownState(id) }
            }
        }
        pairingEnded()
        VeilLog.i(VeilLog.ENGINE, "pairing attempt cancelled")
    }

    /**
     * Sends the pairing request, dialing first when needed. It repeats until the peer answers or the
     * invite expires: the other phone may be asleep or its onion service not yet reachable.
     */
    private suspend fun resumePairing() {
        if (status.value.tor != "on" || !pairingMutex.tryLock()) return
        try {
            runCatching { cleanupExpiredInvites() }
            val pending = invites.pendingInvite() ?: return
            val local = invites.pairingLocal() ?: return
            val card = pending.payload.card
            if (contacts.get(card.userId) != null) {
                invites.clearPending()
                invites.clearPairingLocal()
                pairingEnded()
                return
            }
            reportPairingSilence(pending)
            refreshPairingStatus()
            if (!sessions.hasSession(card.userId)) sessions.initiate(card)
            if (!transport.isConnected(card.userId)) {
                transport.connect(card)
                return
            }
            val payload = PairingRequestPayload(
                pending.payload.inviteId, pending.payload.pairingSecret,
                local.torAuthPrivate, local.card
            )
            if (send(card.userId, Envelope.TYPE_PAIRING_REQUEST,
                    Signing.payload(payload, PairingRequestPayload.serializer()))
            ) {
                VeilLog.i(VeilLog.ENGINE, "pairing request sent; waiting for the peer to answer")
                // The answer may already have ended the pairing while this frame was being written.
                if (invites.pendingInvite() != null) {
                    pairingRequestSent = true
                    refreshPairingStatus()
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            VeilLog.w(VeilLog.ENGINE, "pairing retry could not reach the peer yet", error)
        } finally {
            pairingMutex.unlock()
        }
    }

    /** Explains a long wait once, while the retries continue. */
    private fun reportPairingSilence(pending: SignedInvite) {
        if (pairingSilenceReported) return
        val started = invites.pairingStartedAt() ?: return
        if (System.currentTimeMillis() - started < PAIRING_NO_ANSWER_MS) return
        pairingSilenceReported = true
        val name = pending.payload.card.displayName
        VeilLog.w(VeilLog.ENGINE, "no pairing answer from the peer yet")
        reportError(
            "No answer from $name yet. Both phones need Veil open and connected to Tor. " +
                "Veil keeps trying until the invite expires."
        )
    }

    private suspend fun maintainConnections() {
        while (scope.isActive && status.value.running) {
            delay(15_000)
            if (status.value.tor != "on") continue
            scope.launch { resumePairing() }
            runCatching {
                contacts.contacts.value.filterNot { transport.isConnected(it.userId) }
                    .forEach { transport.connect(it.card()) }
                contacts.contacts.value.filter { transport.isConnected(it.userId) }.forEach { contact ->
                    send(contact.userId, Envelope.TYPE_PING, kotlinx.serialization.json.JsonObject(emptyMap()))
                }
            }.onFailure {
                if (it is CancellationException) throw it
                VeilLog.w(VeilLog.ENGINE, "connection maintenance failed", it)
            }
        }
    }

    private val groupHandler: GroupHandler
        get() = featureRegistry.handler(Envelope.TYPE_GROUP_INVITE) as GroupHandler

    private companion object {
        /** How long to retry before telling the user that the other device is not answering. */
        const val PAIRING_NO_ANSWER_MS = 75_000L
    }
}
