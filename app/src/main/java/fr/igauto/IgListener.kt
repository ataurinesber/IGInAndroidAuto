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
    companion object {
        @Volatile var instance: IgListener? = null
        fun convKey(sbn: StatusBarNotification): String = sbn.notification.shortcutId ?: sbn.tag ?: sbn.key
        fun consume(sbn: StatusBarNotification) { instance?.handle(sbn, false) }
    }

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) {
            if (!Bridge.inCar(ctx)) Bridge.hideAll(ctx)
            else republishActive()
        }
    }

    override fun onListenerConnected() {
        instance = this
        runCatching { activeNotifications?.filter { it.packageName == Bridge.IG } }
            .getOrNull().orEmpty().forEach { handle(it, false) }
        runCatching { unregisterReceiver(carReceiver) }
        ContextCompat.registerReceiver(this, carReceiver, IntentFilter(Bridge.CAR_UPDATED), ContextCompat.RECEIVER_EXPORTED)
        if (Bridge.inCar(this)) republishActive()
    }

    override fun onListenerDisconnected() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(carReceiver) }
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        runCatching { unregisterReceiver(carReceiver) }
        super.onDestroy()
    }

    private fun Icon?.toBitmapOrNull(): Bitmap? =
        try { this?.loadDrawable(this@IgListener)?.toBitmap() } catch (e: Exception) { null }

    private fun republishActive() {
        runCatching { activeNotifications?.filter { it.packageName == Bridge.IG } }
            .getOrNull().orEmpty().forEach {
                handle(it, false)
                Bridge.convs[convKey(it)]?.let { c -> Bridge.post(this, c, silent = true) }
            }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handle(sbn, true)
    }

    private fun handle(sbn: StatusBarNotification, alert: Boolean) {
        if (sbn.packageName != Bridge.IG) return
        val n = sbn.notification
        if (n.channelId?.startsWith("ig_direct") != true || n.channelId == "ig_direct_video_chat" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val igReply = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        Bridge.lastIgHadReply = igReply != null
        val c = Bridge.conv(convKey(sbn))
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
                val message = Msg(name, text.toString(), m.timestamp)
                if (isEchoOfMine(c.msgs, message)) {
                    c.seen.add(message)
                    while (c.seen.size > 200) c.seen.remove(c.seen.first())
                } else {
                    added = appendIfNew(c.msgs, message, seen = c.seen) || added
                }
            }
        } else {
            val e = n.extras
            val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            c.title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString() ?: c.title
            c.isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            val sender = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Instagram"
            if (isReaction("$sender $text")) return
            if (!c.isGroup) c.picture?.let { c.avatars[sender] = it }
            added = appendIfNew(c.msgs, Msg(sender, text, sbn.postTime), seen = c.seen, fallback = true)
        }
        if (Bridge.inCar(this)) {
            if (alert && added) Bridge.post(this, c, silent = false)
        } else Bridge.hideAll(this)
    }
}
