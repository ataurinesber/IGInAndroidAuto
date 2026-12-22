package fr.igauto

import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.SystemClock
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
    }

    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private var knownInCar = false

    private val carReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context, intent: Intent) { checkCar() }
    }

    /** Appelé aussi à chaque message : une annonce d'Android Auto ratée se rattrape au message suivant. */
    private fun checkCar(): Boolean {
        val inCar = Bridge.inCar(this)
        if (inCar != knownInCar) {
            knownInCar = inCar
            Bridge.notifyChanged()
            if (inCar) republishActive()
        }
        if (!inCar) Bridge.hideAll(this)
        return inCar
    }

    /** Notifications Instagram affichées en ce moment, null si Android ne répond pas. */
    fun active(): List<StatusBarNotification>? = runCatching { activeNotifications?.filter { it.packageName == Bridge.IG } }.getOrNull()

    override fun onListenerConnected() {
        instance = this
        runCatching { unregisterReceiver(carReceiver) }
        ContextCompat.registerReceiver(this, carReceiver, IntentFilter(Bridge.CAR_UPDATED), ContextCompat.RECEIVER_EXPORTED)
        knownInCar = Bridge.inCar(this)
        // Arrivé pendant que l'appli était arrêtée : on sonne seulement si c'est tout récent.
        active().orEmpty().forEach { if (!handle(it, System.currentTimeMillis() - it.postTime < 60_000)) republish(it) }
        checkCar()
        Bridge.notifyChanged()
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

    private fun republishActive() = active().orEmpty().forEach { handle(it, false); republish(it) }

    private fun republish(sbn: StatusBarNotification) {
        synchronized(Bridge.lock) { Bridge.convs[convKey(sbn)] }?.let { Bridge.post(this, it, silent = true) }
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) { handle(sbn, true) }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap, reason: Int) {
        if (sbn.packageName != Bridge.IG) return
        val n = sbn.notification
        if (n.channelId?.startsWith("ig_direct") != true || n.channelId == "ig_direct_video_chat" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        if (NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n) == null && n.actions?.none { !it.remoteInputs.isNullOrEmpty() } != false) return
        val key = convKey(sbn)
        val (shown, lastReplyAt) = synchronized(Bridge.lock) { Bridge.convs[key]?.let { c -> c.msgs.map { it.hashCode() } to c.lastReplyAt } } ?: return
        when (reason) {
            REASON_CLICK, REASON_CANCEL, REASON_CANCEL_ALL -> Bridge.markRead(this, key, shown)
            REASON_APP_CANCEL, REASON_APP_CANCEL_ALL, REASON_GROUP_SUMMARY_CANCELED -> {
                if (lastReplyAt > 0L && SystemClock.elapsedRealtime() - lastReplyAt < 10_000L) return
                // Instagram retire parfois sa notification pour la remettre aussitôt : lue seulement si elle ne revient pas.
                handler.postDelayed({ if (active()?.none { convKey(it) == key } == true) Bridge.markRead(this, key, shown) }, 1_500)
            }
        }
    }

    /** Range les messages de cette notification. Renvoie vrai si la carte de la voiture a été mise à jour. */
    fun handle(sbn: StatusBarNotification, alert: Boolean): Boolean {
        if (sbn.packageName != Bridge.IG) return false
        val n = sbn.notification
        if (n.channelId?.startsWith("ig_direct") != true || n.channelId == "ig_direct_video_chat" || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return false

        val igReply = n.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        if (style == null && igReply == null) return false
        if (igReply != null) Bridge.lastIgHadReply = true else if (Bridge.lastIgHadReply == null) Bridge.lastIgHadReply = false
        val key = convKey(sbn)
        val c = Bridge.conv(key)
        val largeIcon = n.getLargeIcon().toBitmapOrNull()
        synchronized(Bridge.lock) {
            n.contentIntent?.let { c.open = it }
            if (igReply != null) c.igReply = igReply
            if (largeIcon != null) c.picture = largeIcon
        }

        var changed = false
        var newMessage = false                  // de quelqu'un d'autre, et pas une simple réaction
        fun add(message: Msg, fallback: Boolean = false) = synchronized(Bridge.lock) {
            if (isEchoOfMine(c.msgs, message)) {
                c.seen.add(message)
                while (c.seen.size > 200) c.seen.remove(c.seen.first())
            } else if (appendIfNew(c.msgs, message, seen = c.seen, fallback = fallback)) {
                changed = true
                when {
                    // Répondu depuis le téléphone ou l'ordinateur : tout ce qui précède est lu.
                    message.sender == null -> Bridge.setRead(this, key, c.msgs.filter { it.time <= message.time }.map { it.hashCode() })
                    Bridge.wasRead(this, message) -> c.read.add(message)
                    !isReaction(message.text, message.sender) -> newMessage = true
                }
            }
        }
        if (style != null) {
            synchronized(Bridge.lock) {
                c.isGroup = style.isGroupConversation
                style.conversationTitle?.toString()?.takeIf { it.isNotBlank() }?.let { c.title = it }
            }
            for ((index, m) in style.messages.withIndex()) {
                val text = m.text?.toString()?.takeIf { it.isNotEmpty() } ?: m.dataMimeType?.let { mime -> when {
                    mime.startsWith("image/") -> getString(R.string.photo)
                    mime.startsWith("audio/") -> getString(R.string.voice_message)
                    mime.startsWith("video/") -> getString(R.string.video)
                    else -> getString(R.string.attachment)
                } } ?: continue
                val name = m.person?.takeUnless { isMe(it, style.user) }?.name?.toString()
                val decodeAvatar = name != null && (index == style.messages.lastIndex || synchronized(Bridge.lock) { name !in c.avatars })
                val avatar = if (decodeAvatar) m.person?.icon?.toIcon(this).toBitmapOrNull() else null
                if (name != null && avatar != null) synchronized(Bridge.lock) { c.avatars[name] = avatar }
                add(Msg(name, text, m.timestamp))
            }
        } else {
            val e = n.extras
            val text = e.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: return false
            val title = e.getCharSequence(Notification.EXTRA_CONVERSATION_TITLE)?.toString()?.takeIf { it.isNotBlank() }
            val group = e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)
            val sender = e.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: "Instagram"
            synchronized(Bridge.lock) {
                title?.let { c.title = it }
                c.isGroup = group
                if (!group) c.picture?.let { c.avatars[sender] = it }
            }
            add(Msg(sender, text, sbn.postTime), fallback = true)
        }
        if (changed) Bridge.notifyChanged()
        if (!checkCar() || !alert || !changed) return false
        val now = SystemClock.elapsedRealtime()
        val silent = synchronized(Bridge.lock) {
            val ring = newMessage && shouldAlert(c.lastAlertAt, now)
            if (ring) c.lastAlertAt = now
            else if (newMessage) c.alertDue = true
            !ring
        }
        Bridge.post(this, c, silent)
        return true
    }
}
