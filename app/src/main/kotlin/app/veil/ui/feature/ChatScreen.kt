package app.veil.ui.feature

import android.graphics.drawable.Animatable
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.view.TextureView
import android.widget.ImageView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable as ComposeAnimatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CutCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.EmojiEmotions
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.veil.data.AttachmentRecord
import app.veil.data.GroupRecord
import app.veil.data.MessageRecord
import app.veil.protocol.Limits
import app.veil.ui.ChatViewModel
import app.veil.ui.Screen
import app.veil.ui.art.ArtworkView
import app.veil.ui.art.BackdropArt
import app.veil.ui.theme.Motion
import app.veil.ui.theme.Veil
import app.veil.ui.widget.Portrait
import app.veil.ui.widget.PortraitKind
import app.veil.ui.widget.StatusTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private val QuickEmoji = listOf("😀", "😂", "❤️", "👍", "🎉", "😢", "😮", "🙏")
private val ReactionEmoji = listOf("❤️", "😂", "👍", "😮", "😢", "🙏")

@Composable
fun ChatScreen(conversationId: String, viewModel: ChatViewModel) {
    val messageFlow = remember(conversationId) { viewModel.messages(conversationId) }
    val messages by messageFlow.collectAsStateWithLifecycle()
    val reactions by viewModel.reactions.collectAsStateWithLifecycle()
    val status by viewModel.status.collectAsStateWithLifecycle()
    val localIdentity by viewModel.identity.collectAsStateWithLifecycle()
    val contactId = conversationId.removePrefix("direct:")
    val isDirect = conversationId.startsWith("direct:")
    // Observed, so verification, group activation and finished transfers redraw the screen.
    val contacts by viewModel.contacts.collectAsStateWithLifecycle()
    val groups by viewModel.groups.collectAsStateWithLifecycle()
    val attachments by viewModel.attachments.collectAsStateWithLifecycle()
    val links by viewModel.attachmentLinks.collectAsStateWithLifecycle()
    val transfers by viewModel.transfers.collectAsStateWithLifecycle()
    val contact = contacts.firstOrNull { it.userId == contactId }
    val group = groups.firstOrNull { it.id == conversationId }
    val title = contact?.displayName ?: group?.name ?: "Conversation"
    val online = if (isDirect) {
        status.peers[contactId]?.connected == true
    } else {
        group?.let { current ->
            if (current.ownerId == localIdentity?.userId) {
                current.members.filter { it.userId != current.ownerId }
                    .all { status.peers[it.userId]?.connected == true }
            } else {
                status.peers[current.ownerId]?.connected == true
            }
        } == true
    }
    val verified = !isDirect || contact?.verified == true
    val pending = group?.state == GroupRecord.PENDING
    val canSend = verified && online && !pending
    // Held by the ViewModel, so leaving the chat does not throw away a half-written message.
    val restored by viewModel.restoredDraft.collectAsStateWithLifecycle()
    var draft by remember(conversationId, restored) { mutableStateOf(viewModel.draft(conversationId)) }
    fun edit(value: String) {
        draft = value.take(Limits.MAX_MESSAGE_BYTES)
        viewModel.saveDraft(conversationId, draft)
    }
    var emojiPicker by remember { mutableStateOf(false) }
    var menuOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        // Whatever was typed travels with the attachment as its caption.
        val caption = viewModel.draft(conversationId).trim()
        edit("")
        viewModel.sendMedia(conversationId, uri, caption)
    }

    // The transcript on screen is the one whose notifications are pointless.
    DisposableEffect(conversationId) {
        viewModel.setActiveConversation(conversationId)
        onDispose { viewModel.clearActiveConversation(conversationId) }
    }

    // The list is laid out from the bottom, so it stays on the newest message when the keyboard
    // opens. New arrivals only move a reader who is already there; sending always does.
    val newest = messages.lastOrNull()
    LaunchedEffect(newest?.id) {
        if (newest != null && (newest.outgoing || listState.firstVisibleItemIndex <= 1)) {
            listState.animateScrollToItem(0)
        }
    }

    // Snapshot the transcript on entry so existing history stays still while the first live
    // arrival in an empty chat still receives the bubble entrance.
    var settled by remember(conversationId) {
        mutableStateOf<Set<String>>(messageFlow.value.mapTo(mutableSetOf()) { it.id })
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().height(68.dp).background(Veil.palette.panel).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = viewModel::goBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
            Portrait(
                title,
                size = 48.dp,
                kind = when {
                    !isDirect -> PortraitKind.Group
                    !verified -> PortraitKind.Unverified
                    else -> PortraitKind.Person
                }
            )
            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                StatusTag(
                    when {
                        !verified -> "Verify first"
                        pending -> "Securing group"
                        online -> if (isDirect) "Online · verified" else "Online"
                        else -> "Offline"
                    },
                    when {
                        !verified || pending -> Veil.palette.warning
                        online -> Veil.accent
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
            if (isDirect) {
                IconButton(onClick = { viewModel.navigate(Screen.VerifyContact(contactId)) }) {
                    Icon(
                        Icons.Filled.VerifiedUser,
                        contentDescription = if (verified) "Safety number" else "Verify contact",
                        tint = if (verified) Veil.accent else Veil.palette.warning
                    )
                }
            } else if (group != null && group.ownerId != localIdentity?.userId) {
                Box {
                    IconButton(onClick = { menuOpen = true }) {
                        Icon(Icons.Filled.MoreVert, contentDescription = "More options")
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        DropdownMenuItem(
                            text = { Text("Leave group") },
                            onClick = {
                                menuOpen = false
                                viewModel.leaveGroup(group.id)
                            }
                        )
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().height(2.dp).background(Veil.accent))

        Box(Modifier.weight(1f).fillMaxWidth()) {
            ArtworkView(BackdropArt, Modifier.fillMaxSize(), crop = true)
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                reverseLayout = true,
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom)
            ) {
                items(
                    messages.asReversed(),
                    key = { it.id },
                    contentType = { if (it.body.isNotBlank()) "text" else "media" }
                ) { message ->
                    // Read `settled` here, at the leaf, so a new arrival invalidates only the
                    // affected row rather than the whole transcript.
                    val animateIn = message.id !in settled
                    val attachmentId = links[message.id]
                    val attachment = attachmentId?.let { id -> attachments.firstOrNull { it.id == id } }
                    MessageBubble(
                        message = message,
                        attachment = attachment,
                        sending = transfers[message.id],
                        reactions = reactions.filter { it.messageId == message.id },
                        animateIn = animateIn,
                        viewModel = viewModel,
                        onReact = { emoji -> viewModel.react(conversationId, message.id, emoji) },
                        onEntered = { settled = settled + message.id }
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = emojiPicker && canSend,
            enter = expandVertically(
                animationSpec = tween(Motion.Short4, easing = Motion.Standard),
                expandFrom = Alignment.Top
            ) + fadeIn(
                animationSpec = tween(Motion.Short2, delayMillis = Motion.Short2)
            ),
            exit = shrinkVertically(
                animationSpec = tween(Motion.Short4, easing = Motion.Standard),
                shrinkTowards = Alignment.Top
            ) + fadeOut(animationSpec = tween(Motion.Short2))
        ) {
            Row(
                Modifier.fillMaxWidth().background(Veil.palette.panel).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                // The row stays open so several can be added; the same button closes it.
                QuickEmoji.forEach { emoji ->
                    TextButton(onClick = { edit(draft + emoji) }) { Text(emoji) }
                }
            }
        }

        Row(
            Modifier.fillMaxWidth().background(Veil.palette.panel).padding(horizontal = 6.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            IconButton(
                onClick = { emojiPicker = !emojiPicker },
                enabled = canSend,
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                Icon(Icons.Filled.EmojiEmotions, contentDescription = "Insert emoji")
            }
            IconButton(
                onClick = {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
                },
                enabled = canSend,
                modifier = Modifier.padding(bottom = 4.dp)
            ) {
                Icon(Icons.Filled.Add, contentDescription = "Attach photo or video")
            }
            OutlinedTextField(
                value = draft,
                onValueChange = ::edit,
                modifier = Modifier.weight(1f),
                placeholder = {
                    Text(
                        when {
                            !verified -> "Verify to chat"
                            pending -> "Setting up…"
                            !online -> "Contact offline"
                            else -> "Message"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                enabled = canSend,
                maxLines = 4,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            )
            FilledIconButton(
                onClick = {
                    val body = draft
                    edit("")
                    viewModel.sendText(conversationId, body)
                },
                enabled = canSend && draft.isNotBlank(),
                shape = CutCornerShape(topStart = 12.dp, bottomEnd = 12.dp),
                modifier = Modifier.padding(start = 6.dp, bottom = 4.dp).size(48.dp)
            ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send") }
        }
    }
}

private fun messageTime(epochMillis: Long): String {
    val today = Calendar.getInstance()
    val then = Calendar.getInstance().apply { timeInMillis = epochMillis }
    val sameDay = today.get(Calendar.YEAR) == then.get(Calendar.YEAR) &&
        today.get(Calendar.DAY_OF_YEAR) == then.get(Calendar.DAY_OF_YEAR)
    return SimpleDateFormat(if (sameDay) "HH:mm" else "MMM d, HH:mm", Locale.getDefault())
        .format(Date(epochMillis))
}

@Composable
private fun MessageBubble(
    message: MessageRecord,
    attachment: AttachmentRecord?,
    sending: Float?,
    reactions: List<app.veil.data.ReactionRecord>,
    animateIn: Boolean,
    viewModel: ChatViewModel,
    onReact: (String) -> Unit,
    onEntered: () -> Unit
) {
    val outgoing = message.outgoing
    var showReactions by remember(message.id) { mutableStateOf(false) }
    val time = remember(message.timestamp) { messageTime(message.timestamp) }
    // A cut corner marks the sender's side.
    val bubbleShape = if (outgoing) CutCornerShape(bottomEnd = 14.dp) else CutCornerShape(bottomStart = 14.dp)

    // Entrance mirrors Messages' m3_motion_fade_enter: alpha 0->1 with scale 0.8->1 over medium4 on
    // the emphasized-decelerate curve. Progress is held in a leaf Animatable so the per-frame value
    // never reaches composition or UiState.
    val enter = remember(message.id) { ComposeAnimatable(if (animateIn) 0f else 1f) }
    LaunchedEffect(message.id, animateIn) {
        if (!animateIn) return@LaunchedEffect
        try {
            enter.animateTo(1f, tween(Motion.Medium4, easing = Motion.EmphasizedDecelerate))
        } finally {
            onEntered()
        }
    }

    val delivery = when {
        sending != null -> "SENDING ${(sending * 100).toInt()}%"
        !outgoing -> null
        else -> message.status.uppercase()
    }

    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (outgoing) Alignment.End else Alignment.Start) {
        Surface(
            color = if (outgoing) MaterialTheme.colorScheme.primary else Veil.palette.panel,
            contentColor = if (outgoing) MaterialTheme.colorScheme.onPrimary
            else MaterialTheme.colorScheme.onSurface,
            shape = bubbleShape,
            modifier = Modifier
                .widthIn(max = 300.dp)
                .graphicsLayer {
                    val progress = enter.value
                    alpha = progress
                    val scale = 0.8f + 0.2f * progress
                    scaleX = scale
                    scaleY = scale
                    // Grow out of the sender's corner, matching the cut corner.
                    transformOrigin = TransformOrigin(if (outgoing) 1f else 0f, 1f)
                }
                .then(if (outgoing) Modifier else Modifier.border(1.dp, Veil.palette.line, bubbleShape))
                .clickable(onClickLabel = "React") { showReactions = !showReactions }
        ) {
            Column(Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                attachment?.let { MediaContent(it, viewModel) }
                // A message with neither text nor media had its transfer cleared away.
                if (attachment == null && message.body.isBlank()) Text("Attachment unavailable")
                if (message.body.isNotBlank()) Text(message.body)
                if (sending != null) {
                    LinearProgressIndicator(
                        progress = { sending },
                        color = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Text(
                    if (delivery == null) time else "$time · $delivery",
                    style = MaterialTheme.typography.labelSmall
                )
            }
        }

        // Messages' own reaction sheet motion: slide from 100% below over medium4 on decelerate,
        // and out over medium3 on accelerate. Expanded here so it reveals in place under the bubble.
        AnimatedVisibility(
            visible = showReactions,
            enter = expandVertically(
                animationSpec = tween(Motion.Medium4, easing = Motion.AndroidDecelerate),
                expandFrom = Alignment.Bottom
            ) + slideInVertically(
                animationSpec = tween(Motion.Medium4, easing = Motion.AndroidDecelerate)
            ) { full -> full },
            exit = shrinkVertically(
                animationSpec = tween(Motion.Medium3, easing = Motion.AndroidAccelerate),
                shrinkTowards = Alignment.Bottom
            ) + slideOutVertically(
                animationSpec = tween(Motion.Medium3, easing = Motion.AndroidAccelerate)
            ) { full -> full }
        ) {
            Row(
                Modifier.background(Veil.palette.panel).horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                ReactionEmoji.forEach { emoji ->
                    TextButton(onClick = { onReact(emoji); showReactions = false }) { Text(emoji) }
                }
            }
        }

        AnimatedVisibility(
            visible = reactions.isNotEmpty(),
            enter = fadeIn(animationSpec = tween(Motion.Medium2, easing = Motion.StandardDecelerate)),
            exit = fadeOut(animationSpec = tween(Motion.Short3, easing = Motion.StandardAccelerate))
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                reactions.groupBy { it.emoji }.forEach { (emoji, values) ->
                    Text(
                        "$emoji ${values.size}",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier
                            .background(Veil.palette.panel)
                            .border(1.dp, Veil.palette.line)
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }
    }
}

/** Keeps a preview's shape while it loads, and stops extreme panoramas from taking over. */
private fun previewRatio(attachment: AttachmentRecord): Float =
    if (attachment.width > 0 && attachment.height > 0) {
        (attachment.width.toFloat() / attachment.height).coerceIn(0.6f, 2.2f)
    } else {
        4f / 3f
    }

@Composable
private fun MediaContent(attachment: AttachmentRecord, viewModel: ChatViewModel) {
    when {
        attachment.status == AttachmentRecord.FAILED -> Text("Transfer failed. Send it again.")
        attachment.status == AttachmentRecord.RECEIVING -> {
            val total = (attachment.size + Limits.MEDIA_CHUNK_BYTES - 1) / Limits.MEDIA_CHUNK_BYTES
            val progress = (attachment.receivedChunks.toFloat() / total.coerceAtLeast(1)).coerceIn(0f, 1f)
            val kind = if (attachment.mimeType.startsWith("image/")) "image" else "video"
            Column(Modifier.widthIn(min = 200.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Receiving $kind… ${(progress * 100).toInt()}%")
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
        }
        attachment.mimeType.startsWith("image/") -> EncryptedImage(attachment, viewModel)
        else -> EncryptedVideoPlayer(attachment, viewModel)
    }
}

private const val PREVIEW_PIXELS = 1_280

@Composable
private fun EncryptedImage(attachment: AttachmentRecord, viewModel: ChatViewModel) {
    // The first value says "still loading"; a failed decrypt or decode ends as success(null).
    val result by produceState<Result<Drawable?>?>(null, attachment.id) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                viewModel.decryptImage(attachment.id)?.let { bytes ->
                    android.graphics.ImageDecoder.decodeDrawable(
                        android.graphics.ImageDecoder.createSource(java.nio.ByteBuffer.wrap(bytes))
                    ) { decoder, info, _ ->
                        // Decoded at preview size: full-size photos would exhaust memory.
                        val longest = maxOf(info.size.width, info.size.height)
                        if (longest > PREVIEW_PIXELS) {
                            decoder.setTargetSize(
                                (info.size.width.toLong() * PREVIEW_PIXELS / longest).toInt().coerceAtLeast(1),
                                (info.size.height.toLong() * PREVIEW_PIXELS / longest).toInt().coerceAtLeast(1)
                            )
                        }
                    }
                }
            }
        }
    }
    Box(
        Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(previewRatio(attachment)),
        contentAlignment = Alignment.Center
    ) {
        val drawable = result?.getOrNull()
        when {
            result == null -> Text("Decrypting…", style = MaterialTheme.typography.labelSmall)
            drawable == null -> Text("Image unavailable")
            else -> AndroidView(
                factory = { context ->
                    ImageView(context).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        contentDescription = "Shared image"
                    }
                },
                update = { view ->
                    view.setImageDrawable(drawable)
                    (drawable as? Animatable)?.start()
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }
}

/** Plays inline, only when asked, straight from the encrypted file. */
@Composable
private fun EncryptedVideoPlayer(attachment: AttachmentRecord, viewModel: ChatViewModel) {
    val opened by produceState<app.veil.data.MediaRepository.OpenedMedia?>(
        null, attachment.id, attachment.status
    ) {
        value = withContext(Dispatchers.IO) { viewModel.openMedia(attachment.id) }
    }
    val current = opened
    var playing by remember(attachment.id) { mutableStateOf(false) }
    var failed by remember(attachment.id) { mutableStateOf(false) }
    Box(
        Modifier.widthIn(max = 280.dp).fillMaxWidth().aspectRatio(previewRatio(attachment)),
        contentAlignment = Alignment.Center
    ) {
        when {
            current == null || failed -> Text("Video unavailable")
            !playing -> TextButton(onClick = { playing = true }) {
                Text("▶ PLAY VIDEO", color = androidx.compose.material3.LocalContentColor.current)
            }
            else -> VideoSurface(current, onDone = { playing = false }, onError = { failed = true })
        }
    }
}

@Composable
private fun VideoSurface(
    media: app.veil.data.MediaRepository.OpenedMedia,
    onDone: () -> Unit,
    onError: () -> Unit
) {
    val holder = remember(media.record.id) { PlayerHolder() }
    DisposableEffect(media.record.id) { onDispose { holder.release() } }
    AndroidView(
        factory = { context ->
            TextureView(context).apply {
                contentDescription = "Shared video. Tap to stop."
                setOnClickListener { onDone() }
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: android.graphics.SurfaceTexture, width: Int, height: Int) {
                        runCatching {
                            val source = app.veil.ui.media.EncryptedVideoSource(media.record, media.file.absolutePath)
                            holder.source = source
                            holder.player = MediaPlayer().apply {
                                setAudioAttributes(
                                    AudioAttributes.Builder()
                                        .setUsage(AudioAttributes.USAGE_MEDIA)
                                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                                        .build()
                                )
                                setDataSource(source)
                                setSurface(android.view.Surface(surface))
                                setOnPreparedListener { it.start() }
                                setOnCompletionListener { onDone() }
                                setOnErrorListener { _, _, _ -> onError(); true }
                                prepareAsync()
                            }
                        }.onFailure { onError() }
                    }
                    override fun onSurfaceTextureSizeChanged(surface: android.graphics.SurfaceTexture, width: Int, height: Int) = Unit
                    override fun onSurfaceTextureDestroyed(surface: android.graphics.SurfaceTexture): Boolean {
                        holder.release()
                        return true
                    }
                    override fun onSurfaceTextureUpdated(surface: android.graphics.SurfaceTexture) = Unit
                }
            }
        },
        modifier = Modifier.fillMaxSize()
    )
}

private class PlayerHolder {
    var player: MediaPlayer? = null
    var source: app.veil.ui.media.EncryptedVideoSource? = null
    fun release() {
        player?.release()
        player = null
        source?.close()
        source = null
    }
}
