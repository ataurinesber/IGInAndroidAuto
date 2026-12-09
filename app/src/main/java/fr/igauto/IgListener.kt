package fr.igauto

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

/** Lit les messages privés Instagram et les republie au format messagerie d'Android Auto. */
class IgListener : NotificationListenerService() {

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (!Bridge.inCar(ctx)) Bridge.hideAll(ctx)
        }
    }

    override fun onListenerConnected() {
        ContextCompat.registerReceiver(this, carReceiver, IntentFilter(Bridge.CAR_UPDATED), ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onListenerDisconnected() {
        runCatching { unregisterReceiver(carReceiver) }
    }

    private fun Icon?.toBitmapOrNull(): Bitmap? =
        try { this?.loadDrawable(this@IgListener)?.toBitmap() } catch (e: Exception) { null }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (sbn.packageName != Bridge.IG) return
        val n = sbn.notification
        if (n.channelId != "ig_direct" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val igReply = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        Bridge.lastIgHadReply = igReply != null
        val c = Bridge.conv(n.shortcutId ?: sbn.tag ?: sbn.key)
        if (igReply != null) c.igReply = igReply
        n.getLargeIcon().toBitmapOrNull()?.let { c.picture = it }

        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        var added = false
        if (style != null) {
            c.isGroup = style.isGroupConversation
            c.title = style.conversationTitle?.toString()
            for (m in style.messages) {
                val text = m.text ?: continue
                if (isReaction(text.toString())) continue
                val name = m.person?.name?.toString()
                if (name != null) m.person?.icon?.toIcon(this).toBitmapOrNull()?.let { c.avatars[name] = it }
                added = appendIfNew(c.msgs, Msg(name, text.toString(), m.timestamp)) || added
            }
        } else {
            val e = n.extras
            val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            if (isReaction(text)) return
            c.title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() ?: c.title
            c.isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            val sender = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Instagram"
            if (!c.isGroup) c.picture?.let { c.avatars[sender] = it }
            added = appendIfNew(c.msgs, Msg(sender, text, sbn.postTime))
        }
        if (Bridge.inCar(this)) {
            if (added) Bridge.post(this, c, silent = false)
        } else Bridge.hideAll(this)
    }
}
