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
        fun convKey(sbn: StatusBarNotification): String = sbn.notification.shortcutId?.takeIf { it.isNotBlank() } ?: sbn.tag?.takeIf { it.isNotBlank() } ?: sbn.key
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

    private fun Icon?.toBitmapOrNull(): Bitmap? = try {
        this?.loadDrawable(this@IgListener)?.toBitmap()?.let { bitmap ->
            val largest = maxOf(bitmap.width, bitmap.height)
            if (largest <= 96) bitmap else Bitmap.createScaledBitmap(bitmap, (bitmap.width * 96f / largest).toInt().coerceAtLeast(1), (bitmap.height * 96f / largest).toInt().coerceAtLeast(1), true)
        }
    } catch (e: Exception) { null }

    private fun republishActive() {
        runCatching { activeNotifications?.filter { it.packageName == Bridge.IG } }
            .getOrNull().orEmpty().forEach {
                handle(it, false)
                Bridge.convs[convKey(it)]?.takeIf { c -> c.msgs.any { m -> m.sender != null && m !in c.read } }?.let { c -> Bridge.post(this, c, silent = true) }
            }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        handle(sbn, true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (sbn.packageName != Bridge.IG) return
        val n = sbn.notification
        if (n.channelId?.startsWith("ig_direct") != true || n.channelId == "ig_direct_video_chat" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) == null && n.actions?.none { !it.remoteInputs.isNullOrEmpty() } != false) return
        if (reason !in setOf(REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL, REASON_APP_CANCEL, REASON_APP_CANCEL_ALL)) return
        val key = convKey(sbn)
        val c = Bridge.convs[key]
        if (reason == REASON_APP_CANCEL || reason == REASON_APP_CANCEL_ALL) {
            if (c != null && c.lastReplyAt > 0L && android.os.SystemClock.elapsedRealtime() - c.lastReplyAt < 10_000L) return
        }
        Bridge.markRead(this, key)
    }

    private fun handle(sbn: StatusBarNotification, alert: Boolean) {
        if (sbn.packageName != Bridge.IG) return
        val n = sbn.notification
        if (n.channelId?.startsWith("ig_direct") != true || n.channelId == "ig_direct_video_chat" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return

        val igReply = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style == null && igReply == null) return
        Bridge.lastIgHadReply = igReply != null
        val c = Bridge.conv(convKey(sbn))
        n.contentIntent?.let { c.open = it }
        if (igReply != null) c.igReply = igReply
        n.getLargeIcon().toBitmapOrNull()?.let { c.picture = it }

        var added = false
        var allAddedMine = true
        if (style != null) {
            c.isGroup = style.isGroupConversation
            style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }?.let { c.title = it }
            for (m in style.messages) {
                val text = m.text?.toString()?.takeIf { it.isNotEmpty() } ?: m.dataMimeType?.let { mime -> when {
                    mime.startsWith("image/") -> "📷 Photo"
                    mime.startsWith("audio/") -> "🎤 Message vocal"
                    mime.startsWith("video/") -> "🎬 Vidéo"
                    else -> "Pièce jointe"
                } } ?: continue
                if (isReaction(text.toString())) continue
                val name = m.person?.name?.toString()
                if (name != null) m.person?.icon?.toIcon(this).toBitmapOrNull()?.let { c.avatars[name] = it }
                val message = Msg(name, text, m.timestamp)
                if (isEchoOfMine(c.msgs, message)) {
                    c.seen.add(message)
                    while (c.seen.size > 200) c.seen.remove(c.seen.first())
                } else {
                    val wasAdded = appendIfNew(c.msgs, message, seen = c.seen)
                    if (wasAdded && name != null) allAddedMine = false
                    added = wasAdded || added
                }
            }
        } else {
            val e = n.extras
            val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return
            e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.takeIf { it.isNotBlank() }?.let { c.title = it }
            c.isGroup = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            val sender = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Instagram"
            if (isReaction("$sender $text")) return
            if (!c.isGroup) c.picture?.let { c.avatars[sender] = it }
            added = appendIfNew(c.msgs, Msg(sender, text, sbn.postTime), seen = c.seen, fallback = true)
            if (added) allAddedMine = false
        }
        if (Bridge.inCar(this)) {
            if (alert && added) {
                val now = android.os.SystemClock.elapsedRealtime()
                val muteGroups = getSharedPreferences("igauto", MODE_PRIVATE).getBoolean("mute_groups", false)
                val silent = !shouldAlert(c.lastAlertAt, now) || (c.isGroup && muteGroups) || allAddedMine
                if (!silent) c.lastAlertAt = now
                Bridge.post(this, c, silent)
            }
        } else Bridge.hideAll(this)
    }
}
