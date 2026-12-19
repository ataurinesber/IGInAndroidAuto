package fr.igauto

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat

/** sender == null : c'est moi. */
data class Msg(val sender: String?, val text: String, val time: Long)

class Conv(val key: String, val id: Int) {
    var title: String? = null
    var isGroup = false
    val msgs = mutableListOf<Msg>()
    var igReply: Notification.Action? = null
    var picture: Bitmap? = null                 // photo du groupe ou de la personne
    val avatars = HashMap<String, Bitmap>()     // photo de chaque expéditeur
    val seen = LinkedHashSet<Msg>()
    val read = HashSet<Msg>()
    var lastAlertAt = 0L
    var lastReplyAt = 0L
    var open: PendingIntent? = null

    fun displayTitle(): String = title?.takeIf { it.isNotBlank() }
        ?: msgs.lastOrNull { it.sender != null }?.sender ?: "Conversation"
}

/** Ajoute m sauf doublon (déjà présent, ou même expéditeur + texte que le dernier). */
fun appendIfNew(history: MutableList<Msg>, m: Msg, max: Int = 15, seen: MutableSet<Msg>? = null, fallback: Boolean = false): Boolean {
    val last = history.lastOrNull()
    val identities = seen ?: history.toMutableSet()
    if (m in identities || (fallback && last != null && last.sender == m.sender && last.text == m.text && kotlin.math.abs(m.time - last.time) <= 120_000L)) return false
    identities.add(m)
    while (identities.size > 200) identities.remove(identities.first())
    history.add(m)
    history.sortBy { it.time }
    while (history.size > max) history.removeAt(0)
    return true
}

fun isEchoOfMine(history: List<Msg>, m: Msg): Boolean = m.sender == null && history.any {
    it.sender == null && it.text == m.text && kotlin.math.abs(it.time - m.time) <= 5 * 60 * 1000L
}

fun isReaction(text: String): Boolean {
    val before = "(?<![\\p{L}\\p{N}_])"
    val after = "(?![\\p{L}\\p{N}_])"
    val verbs = Regex("(?<![\\p{L}'])$before(?:a\\s+réagi|reacted|a\\s+aimé|liked)$after", RegexOption.IGNORE_CASE)
    val targets = Regex("$before(?:(?:à|to)\\s+)?(?:votre|ta|ton|un|une|your|a)\\s+(?:photo|vidéo|video|story|reel|publication|post|message)$after", RegexOption.IGNORE_CASE)
    return verbs.findAll(text).any { v -> targets.findAll(text).any { t -> t.range.first >= v.range.last && t.range.first - v.range.last <= 40 } }
}

fun unreadForCar(msgs: List<Msg>, read: Set<Msg>): List<Msg> = msgs.filter { it !in read }
fun shouldAlert(lastAlertAt: Long, now: Long): Boolean = now - lastAlertAt >= 15_000L

fun cleanForSpeech(text: String): String {
    val urls = Regex("(?i)(?:https?://)?(?:www\\.)?instagram\\.com/reel/[^\\s]+|https?://[^\\s]+|www\\.[^\\s]+|\\b(?:[\\p{L}\\p{N}-]+\\.)+[a-z]{2,}(?:/[^\\s]*)")
    val linked = urls.replace(text) { if (it.value.matches(Regex("(?i)(?:https?://)?(?:www\\.)?instagram\\.com/reel/.*"))) "un reel" else "lien" }
    return Regex("(\\p{So}(?:\\uFE0F)?)(?:\\s*\\1)+").replace(linked) { it.groupValues[1] }
}

// shortcut: état en mémoire, perdu si Android tue l'app ; persister si ça gêne en pratique.
object Bridge {
    const val IG = "com.instagram.android"
    const val CHANNEL = "ig_auto"
    const val KEY_TEXT = "reply_text"
    const val EXTRA_KEY = "conv_key"
    const val ACTION_REPLY = "fr.igauto.REPLY"
    const val ACTION_READ = "fr.igauto.READ"

    val convs = HashMap<String, Conv>()
    fun idFor(key: String) = key.hashCode() and 0x1fffffff
    fun conv(key: String): Conv {
        val c = convs.getOrPut(key) { Conv(key, idFor(key)) }
        while (convs.size > 30) {
            val oldest = convs.values.filter { it.key != key }.minByOrNull { it.msgs.lastOrNull()?.time ?: 0L } ?: break
            convs.remove(oldest.key)
        }
        return c
    }

    /** null = pas encore vu de message Instagram. */
    var lastIgHadReply: Boolean? = null

    const val CAR_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"

    /** Même source que CarConnection d'androidx.car.app, sans la dépendance. */
    fun inCar(ctx: Context): Boolean = try {
        ctx.contentResolver.query(
            Uri.parse("content://androidx.car.app.connection"), arrayOf("CarConnectionState"), null, null, null
        )?.use { it.moveToFirst() && it.getInt(0) != 0 }.also { Log.d("IgAuto", "inCar=$it") } ?: false
    } catch (e: Exception) {
        Log.w("IgAuto", "état Android Auto illisible", e)
        false
    }

    /** Hors voiture : on retire nos copies pour ne pas doubler les notifs Instagram. */
    fun hideAll(ctx: Context) {
        NotificationManagerCompat.from(ctx).cancelAll()
    }

    fun markRead(ctx: Context, key: String) {
        NotificationManagerCompat.from(ctx).cancel(idFor(key))
        convs[key]?.let { c ->
            c.read.addAll(c.msgs)
            c.read.retainAll(c.msgs.toSet())
            c.lastAlertAt = 0L
        }
    }

    /** Renvoie le texte dicté dans l'action « Répondre » de la notif Instagram d'origine. */
    fun reply(ctx: Context, key: String, text: String, fromCar: Boolean): Boolean {
        Log.i("IgAuto", "réponse reçue longueur=${text.length} clé=$key")
        val active = runCatching {
            IgListener.instance?.activeNotifications?.firstOrNull { it.packageName == IG && IgListener.convKey(it) == key }
        }.getOrNull()
        if (convs[key] == null && active != null) IgListener.consume(active)
        val c = conv(key)
        val fresh = active?.notification?.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        val a = fresh ?: c.igReply
        Log.i("IgAuto", "action de réponse=${if (fresh != null) "fraîche" else if (a != null) "mémoire" else "aucune"}")
        val ok = a != null && try {
            val results = Bundle().apply { a.remoteInputs.forEach { putCharSequence(it.resultKey, text) } }
            val fill = Intent()
            android.app.RemoteInput.addResultsToIntent(a.remoteInputs, fill, results)
            a.actionIntent.send(ctx, 0, fill)
            true
        } catch (e: Exception) {
            Log.i("IgAuto", "échec envoi", e)
            false
        }
        if (ok) Log.i("IgAuto", "envoi réussi")
        else if (a == null) Log.i("IgAuto", "échec envoi : aucune action de réponse disponible")
        if (ok) {
            val reply = Msg(null, text, System.currentTimeMillis())
            c.msgs += reply
            c.read.addAll(c.msgs.filter { it != reply })
            c.read.retainAll(c.msgs.toSet())
            c.lastAlertAt = 0L
        }
        c.lastReplyAt = SystemClock.elapsedRealtime()
        while (c.msgs.size > 15) c.msgs.removeAt(0)
        if (fromCar || inCar(ctx)) post(ctx, c, silent = ok, error = if (ok) null else "Message non envoyé : « $text ». Réessaie.")
        return ok
    }

    @SuppressLint("MissingPermission") // vérifiée juste en dessous
    fun post(ctx: Context, c: Conv, silent: Boolean, error: String? = null) {
        val visible = unreadForCar(c.msgs, c.read)
        if (visible.isEmpty() && error == null) return
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        val nm = NotificationManagerCompat.from(ctx)
        nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName("Messages Instagram (Android Auto)").build()
        )

        val style = NotificationCompat.MessagingStyle(Person.Builder().setName("Moi").build())
            .setConversationTitle(if (c.isGroup) c.title else null)
            .setGroupConversation(c.isGroup)
        val people = HashMap<String, Person>()
        visible.forEach { m ->
            val person = m.sender?.let { name -> people.getOrPut(name) { Person.Builder().setName(name).setIcon(c.avatars[name]?.let(IconCompat::createWithBitmap)).build() } }
            style.addMessage(cleanForSpeech(m.text), m.time, person)
        }
        error?.let { style.addMessage(it, System.currentTimeMillis(), Person.Builder().setName("IGInAndroidAuto").build()) }

        fun pi(action: String, code: Int, mutable: Boolean) = PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, ReplyReceiver::class.java).setAction(action).setData(Uri.fromParts("igauto", c.key, null)).putExtra(EXTRA_KEY, c.key),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        )

        val reply = NotificationCompat.Action.Builder(0, "Répondre", pi(ACTION_REPLY, c.id * 2, true))
            .addRemoteInput(RemoteInput.Builder(KEY_TEXT).setLabel("Répondre").build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val read = NotificationCompat.Action.Builder(0, "Marquer comme lu", pi(ACTION_READ, c.id * 2 + 1, false))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val open = c.open ?: ctx.packageManager.getLaunchIntentForPackage(IG)?.let {
            PendingIntent.getActivity(ctx, c.id, it, PendingIntent.FLAG_IMMUTABLE)
        }

        nm.notify(
            c.id,
            NotificationCompat.Builder(ctx, CHANNEL)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setStyle(style)
                .setLargeIcon(c.picture)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSilent(silent)
                .addAction(reply)
                .addInvisibleAction(read)
                .build()
        )
    }
}
