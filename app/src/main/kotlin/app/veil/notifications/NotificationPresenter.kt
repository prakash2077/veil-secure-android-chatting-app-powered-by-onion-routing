package app.veil.notifications

import app.veil.data.AttachmentRecord
import app.veil.data.MessageRecord

interface NotificationPresenter {
    fun notifyMessage(message: MessageRecord, title: String, senderName: String, attachment: AttachmentRecord?)
    /** Tells the inviter that someone used their invite and now needs to be verified. */
    fun notifyContactAdded(userId: String, displayName: String)
    fun cancelConversation(conversationId: String)
}
