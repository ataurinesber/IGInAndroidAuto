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
import androidx.core.graphics.drawable.toBitmap

/** sender == null : c'est moi. */
data class Msg(val sender: String?, val text: String, val time: Long)
data class ConvSnapshot(val key: String, val id: Int, val title: String, val isGroup: Boolean, val msgs: List<Msg>, val read: Set<Msg>, val picture: Bitmap?, val avatars: Map<String, Bitmap>, val hasReplyAction: Boolean) {
    /** Empreintes des messages affichés, pour ne marquer lus que ceux-là. */
    fun shown(): List<Int> = msgs.map { it.hashCode() }
}

/** Phrase entière écrite par Instagram : « [Léa] a réagi ❤️ à votre message ». « Ma mère a aimé ta photo » est un vrai message. */
private val REACTION_REGEX = Regex(
    "(?:\\p{Lu}\\S*\\s+){0,3}(?::\\s*)?" +
        "(?i:(?:a\\s+réagi|a\\s+aimé|reacted|liked)(?:\\s+(?:avec\\s+|with\\s+)?[^\\p{L}\\p{N}\\s]+)?" +
        "\\s+(?:(?:à|to)\\s+)?(?:votre|your|une?|a)\\s+(?:photo|vidéo|video|story|reel|publication|post|message))" +
        "\\s*(?:[:«\"“].*)?", RegexOption.DOT_MATCHES_ALL
)
private val URLS_REGEX = Regex("(?i)(?:https?://)?(?:www\\.)?instagram\\.com/reel/[^\\s]+|https?://[^\\s]+|www\\.[^\\s]+|\\b(?:[\\p{L}\\p{N}-]+\\.)+[a-z]{2,}(?:/[^\\s]*)")
private val REEL_REGEX = Regex("(?i)(?:https?://)?(?:www\\.)?instagram\\.com/reel/.*")
private val REPEATED_EMOJI_REGEX = Regex("(\\p{So}(?:\\uFE0F)?)(?:\\s*\\1)+")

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
    var alertDue = false                        // un message est arrivé sans sonner (moins de 15 s après le précédent)
    var lastReplyAt = 0L
    var heardAt = 0L                            // dernier « marquer comme lu », envoyé au début de la lecture ; 0 = répondu depuis
    var open: PendingIntent? = null

    fun displayTitle(): String = title?.takeIf { it.isNotBlank() }
        ?: msgs.lastOrNull { it.sender != null }?.sender ?: "Conversation"
}

/** Messages gardés par conversation : autant qu'une notification Android peut en montrer. */
const val KEPT = NotificationCompat.MessagingStyle.MAXIMUM_RETAINED_MESSAGES

/** Ajoute m sauf doublon (déjà présent, ou même expéditeur + texte que le dernier). */
fun appendIfNew(history: MutableList<Msg>, m: Msg, max: Int = KEPT, seen: MutableSet<Msg>? = null, fallback: Boolean = false): Boolean {
    val last = history.lastOrNull()
    val identities = seen ?: history.toMutableSet()
    if (m in identities || (fallback && last != null && last.sender == m.sender && last.text == m.text && kotlin.math.abs(m.time - last.time) <= 120_000L)) return false
    identities.add(m)
    while (identities.size > 200) identities.remove(identities.first())
    history.add(m)
    if (last != null && m.time < last.time) history.sortBy { it.time }
    while (history.size > max) history.removeAt(0)
    return true
}

fun isEchoOfMine(history: List<Msg>, m: Msg): Boolean = m.sender == null && history.any {
    it.sender == null && it.text == m.text && kotlin.math.abs(it.time - m.time) <= 5 * 60 * 1000L
}

fun isReaction(text: String, sender: String? = null): Boolean =
    listOf(text, text.trim().removePrefix(sender.orEmpty())).any { REACTION_REGEX.matches(it.trim()) }

/** Instagram signe mes propres messages du nom de mon compte, ou ne les signe pas. La clé prime : un contact peut porter le même nom que moi. */
fun isMe(p: Person?, me: Person): Boolean = p == null ||
    if (p.key != null && me.key != null) p.key == me.key else p.name?.toString() == me.name?.toString()

fun unreadForCar(msgs: List<Msg>, read: Set<Msg>): List<Msg> = msgs.filter { it !in read && it.sender != null }
fun canReplyTo(msgs: List<Msg>): Boolean = msgs.any { it.sender != null && !isReaction(it.text, it.sender) }
fun isReplyableConv(msgs: List<Msg>, read: Set<Msg>): Boolean {
    val last = msgs.lastOrNull() ?: return false
    return canReplyTo(unreadForCar(msgs, read)) || canReplyTo(listOf(last))
}
fun shouldAlert(lastAlertAt: Long, now: Long): Boolean = now - lastAlertAt >= 15_000L

/** link, reel : mots lus à la place des adresses. */
fun cleanForSpeech(text: String, link: String, reel: String): String {
    val linked = URLS_REGEX.replace(text) { if (it.value.matches(REEL_REGEX)) reel else link }
    return REPEATED_EMOJI_REGEX.replace(linked) { it.groupValues[1] }
}

// shortcut: les conversations sont en mémoire et repartent des notifications Instagram encore affichées si Android tue l'appli.
object Bridge {
    val lock = Any()
    private val listeners = java.util.concurrent.CopyOnWriteArraySet<() -> Unit>()
    fun addListener(l: () -> Unit) { listeners.add(l) }
    fun removeListener(l: () -> Unit) { listeners.remove(l) }
    private val mainHandler by lazy { android.os.Handler(android.os.Looper.getMainLooper()) }
    fun notifyChanged() { mainHandler.post { listeners.forEach { it() } } }

    const val IG = INSTAGRAM
    const val CHANNEL = "ig_auto"
    const val KEY_TEXT = "reply_text"
    const val EXTRA_KEY = "conv_key"
    const val EXTRA_SHOWN = "shown"
    private const val TEST = "test"
    const val ACTION_REPLY = "fr.igauto.REPLY"
    const val ACTION_READ = "fr.igauto.READ"

    val convs = HashMap<String, Conv>()
    fun idFor(key: String) = key.hashCode() and 0x1fffffff
    fun conv(key: String): Conv = synchronized(lock) {
        val c = convs.getOrPut(key) { Conv(key, idFor(key)) }
        while (convs.size > 30) {
            val oldest = convs.values.filter { it.key != key }.minByOrNull { it.msgs.lastOrNull()?.time ?: 0L } ?: break
            convs.remove(oldest.key)
        }
        c
    }

    fun snapshots(): List<ConvSnapshot> = synchronized(lock) {
        convs.values.filter { it.msgs.isNotEmpty() }.sortedByDescending { it.msgs.last().time }
            .map { c -> ConvSnapshot(c.key, c.id, c.displayTitle(), c.isGroup, c.msgs.toList(), c.read.toSet(), c.picture, HashMap(c.avatars), c.igReply != null || c.key == TEST) }
    }

    /** null = pas encore vu de message Instagram. */
    var lastIgHadReply: Boolean? = null

    const val CAR_UPDATED = "androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"

    /** Relu à chaque fois : avec une valeur gardée, une seule annonce ratée faisait perdre tous les messages du trajet. */
    fun inCar(ctx: Context): Boolean = try {
        ctx.contentResolver.query(Uri.parse("content://androidx.car.app.connection"), arrayOf("CarConnectionState"), null, null, null)
            ?.use { it.moveToFirst() && it.getInt(0) != 0 } ?: false
    } catch (e: Exception) {
        Log.w("IgAuto", "état Android Auto illisible", e)
        false
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("igauto", Context.MODE_PRIVATE)

    /** Empreintes des derniers messages lus (jamais leur texte) : sans elles, tout redevient « non lu » quand Android relance l'appli. */
    private var readHashes: LinkedHashSet<Int>? = null
    private fun readHashes(ctx: Context) = readHashes
        ?: prefs(ctx).getString("read", "")!!.split(",").mapNotNullTo(LinkedHashSet()) { it.toIntOrNull() }.also { readHashes = it }

    fun wasRead(ctx: Context, m: Msg): Boolean = synchronized(lock) { m.hashCode() in readHashes(ctx) }

    /** shown : empreintes des messages réellement lus ou affichés. Ceux arrivés depuis restent à lire. */
    fun setRead(ctx: Context, key: String, shown: Collection<Int>) = synchronized(lock) {
        convs[key]?.run {
            read.addAll(msgs.filter { it.hashCode() in shown })
            read.retainAll(msgs.toSet())
        }
        val all = readHashes(ctx)
        all.removeAll(shown.toSet())
        all.addAll(shown)
        while (all.size > 300) all.remove(all.first())
        prefs(ctx).edit().putString("read", all.joinToString(",")).apply()
    }

    fun quickReplies(ctx: Context): List<String> {
        fun lines(s: String?) = s.orEmpty().lines().map { it.trim() }.filter { it.isNotEmpty() }.take(6)
        return lines(prefs(ctx).getString("quick_replies", null)).ifEmpty { lines(ctx.getString(R.string.quick_replies)) }
    }
    fun setQuickReplies(ctx: Context, text: String) = prefs(ctx).edit().putString("quick_replies", text).apply()

    fun allMuted(ctx: Context): Boolean = prefs(ctx).getBoolean("mute_groups", false)
    fun muteAll(ctx: Context, muted: Boolean) {
        prefs(ctx).edit().putBoolean("mute_groups", muted).apply()
        notifyChanged()
    }
    private fun mutedGroups(ctx: Context): Set<String> = prefs(ctx).getStringSet("muted", null).orEmpty()
    fun isMuted(ctx: Context, key: String): Boolean = allMuted(ctx) || key in mutedGroups(ctx)
    fun setMuted(ctx: Context, key: String, muted: Boolean) =
        prefs(ctx).edit().putStringSet("muted", if (muted) mutedGroups(ctx) + key else mutedGroups(ctx) - key).apply()

    /** Pour vérifier l'installation dans la voiture sans attendre un vrai message. */
    fun sendTest(ctx: Context) {
        val c = conv(TEST)
        c.picture = ctx.packageManager.getApplicationIcon(ctx.packageName).toBitmap(96, 96)
        synchronized(lock) { appendIfNew(c.msgs, Msg("IGInAndroidAuto", ctx.getString(R.string.test_message), System.currentTimeMillis())) }
        post(ctx, c, silent = false)
        notifyChanged()
    }

    @Volatile private var channelCreated = false
    @Volatile private var hasPostedNotifs = true

    /** Hors voiture : on retire nos copies pour ne pas doubler les notifs Instagram. */
    fun hideAll(ctx: Context) {
        synchronized(lock) { convs.remove(TEST) }
        if (!hasPostedNotifs) return
        hasPostedNotifs = false
        NotificationManagerCompat.from(ctx).cancelAll()
        // Sinon un appui long sur l'icône de l'appli montre le nom des dernières conversations.
        runCatching { androidx.core.content.pm.ShortcutManagerCompat.removeAllDynamicShortcuts(ctx) }
    }

    fun markRead(ctx: Context, key: String, shown: Collection<Int>) {
        Log.i("IgAuto", "marqué lu : ${shown.size} messages")
        setRead(ctx, key, shown)
        val c = synchronized(lock) { convs[key] }
        if (c == null) NotificationManagerCompat.from(ctx).cancel(idFor(key))
        else {
            val silent = synchronized(lock) {
                c.lastAlertAt = 0L
                c.heardAt = SystemClock.elapsedRealtime()
                !c.alertDue
            }
            post(ctx, c, silent)
        }
        notifyChanged()
    }

    /** Renvoie le texte dicté dans l'action « Répondre » de la notif Instagram d'origine. shown : messages affichés au moment de répondre. */
    fun reply(ctx: Context, key: String, text: String, shown: Collection<Int>, fromCar: Boolean): Boolean {
        val active = IgListener.instance?.active()?.firstOrNull { IgListener.convKey(it) == key }
        if (active != null && synchronized(lock) { convs[key] == null }) IgListener.instance?.handle(active, false)
        val c = conv(key)
        val fresh = active?.notification?.actions?.firstOrNull { !it.remoteInputs.isNullOrEmpty() }
        val a = fresh ?: synchronized(lock) { c.igReply }
        Log.i("IgAuto", "réponse de ${text.length} caractères, action ${if (fresh != null) "fraîche" else if (a != null) "en mémoire" else "absente"}")
        val ok = key == TEST || a != null && try {
            val results = Bundle().apply { a.remoteInputs.forEach { putCharSequence(it.resultKey, text) } }
            val fill = Intent()
            android.app.RemoteInput.addResultsToIntent(a.remoteInputs, fill, results)
            a.actionIntent.send(ctx, 0, fill)
            true
        } catch (e: Exception) {
            Log.i("IgAuto", "échec envoi", e)
            false
        }
        if (ok) synchronized(lock) {
            // Dictée qui suit une écoute : un message encore non lu est arrivé entre-temps, le conducteur ne l'a pas entendu.
            val listened = fromCar && c.heardAt > 0L && SystemClock.elapsedRealtime() - c.heardAt < 120_000L
            val mine = Msg(null, text, System.currentTimeMillis())
            c.msgs += mine
            while (c.msgs.size > KEPT) c.msgs.removeAt(0)
            setRead(ctx, key, if (listened) listOf(mine.hashCode()) else shown + mine.hashCode())
            c.lastAlertAt = 0L
            c.lastReplyAt = SystemClock.elapsedRealtime()
            c.heardAt = 0L
        }
        if (ok) post(ctx, c, silent = false)
        else if (fromCar || inCar(ctx)) post(ctx, c, silent = false, error = ctx.getString(R.string.not_sent, synchronized(lock) { c.displayTitle() }, text))
        notifyChanged()
        return ok
    }

    /** Met la carte de la voiture à jour : affichée s'il reste un message auquel répondre (ou une erreur à dire), retirée sinon. */
    @SuppressLint("MissingPermission") // vérifiée juste en dessous
    fun post(ctx: Context, c: Conv, silent: Boolean, error: String? = null) {
        data class PostData(val id: Int, val key: String, val rawTitle: String?, val displayTitle: String, val isGroup: Boolean, val msgs: List<Msg>, val readSet: Set<Msg>, val picture: Bitmap?, val avatars: Map<String, Bitmap>, val savedOpen: PendingIntent?)
        val (id, key, rawTitle, displayTitle, isGroup, msgs, readSet, picture, avatars, savedOpen) = synchronized(lock) {
            PostData(c.id, c.key, c.title, c.displayTitle(), c.isGroup, c.msgs.toList(), c.read.toSet(), c.picture, HashMap(c.avatars), c.open)
        }
        val visible = unreadForCar(msgs, readSet)
        val nm = NotificationManagerCompat.from(ctx)
        if (error == null && (!canReplyTo(visible) || !inCar(ctx))) return nm.cancel(id)
        synchronized(lock) { c.alertDue = c.alertDue && silent }
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return

        if (!channelCreated) { nm.createNotificationChannel(
            NotificationChannelCompat.Builder(CHANNEL, NotificationManagerCompat.IMPORTANCE_HIGH)
                .setName(ctx.getString(R.string.channel)).build()
        ); channelCreated = true }

        runCatching {
            val shortcut = androidx.core.content.pm.ShortcutInfoCompat.Builder(ctx, key).setShortLabel(displayTitle).setLongLived(true)
                .setPerson(Person.Builder().setName(displayTitle).setKey(key).setIcon(picture?.let(IconCompat::createWithBitmap)).build())
                .apply { picture?.let { setIcon(IconCompat.createWithBitmap(it)) } }
                .setIntent(Intent(ctx, MainActivity::class.java).setAction(Intent.ACTION_VIEW)).build()
            androidx.core.content.pm.ShortcutManagerCompat.pushDynamicShortcut(ctx, shortcut)
        }

        val style = NotificationCompat.MessagingStyle(Person.Builder().setName(ctx.getString(R.string.me)).setKey("self").build())
            .setConversationTitle(if (isGroup) rawTitle else null)
            .setGroupConversation(isGroup)
        val people = HashMap<String, Person>()
        visible.forEach { m ->
            val person = m.sender?.let { name -> people.getOrPut(name) { Person.Builder().setName(name).setKey(name).setIcon(avatars[name]?.let(IconCompat::createWithBitmap)).build() } }
            style.addMessage(cleanForSpeech(m.text, ctx.getString(R.string.link), ctx.getString(R.string.reel)), m.time, person)
        }
        error?.let { style.addMessage(it, System.currentTimeMillis(), Person.Builder().setName("IGInAndroidAuto").build()) }

        // Un PendingIntent par version de la carte : la voiture qui lit une ancienne version ne marque pas lus les messages suivants.
        val shown = visible.map { it.hashCode() }.toIntArray()
        fun pi(action: String, code: Int, mutable: Boolean) = PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, ReplyReceiver::class.java).setAction(action).setData(Uri.fromParts("igauto", key, "${shown.contentHashCode()}")).putExtra(EXTRA_KEY, key).putExtra(EXTRA_SHOWN, shown),
            PendingIntent.FLAG_UPDATE_CURRENT or
                (if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE)
        )

        val reply = NotificationCompat.Action.Builder(0, ctx.getString(R.string.reply), pi(ACTION_REPLY, id * 2, true))
            .addRemoteInput(RemoteInput.Builder(KEY_TEXT).setLabel(ctx.getString(R.string.reply)).setChoices(quickReplies(ctx).toTypedArray()).build())
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
            .setShowsUserInterface(false)
            .build()
        val read = NotificationCompat.Action.Builder(0, ctx.getString(R.string.mark_as_read), pi(ACTION_READ, id * 2 + 1, false))
            .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ)
            .setShowsUserInterface(false)
            .build()

        val open = savedOpen ?: ctx.packageManager.getLaunchIntentForPackage(IG)?.let {
            PendingIntent.getActivity(ctx, id, it, PendingIntent.FLAG_IMMUTABLE)
        }

        val builder = NotificationCompat.Builder(ctx, CHANNEL).setShortcutId(key)
                .setSmallIcon(android.R.drawable.sym_action_chat)
                .setStyle(style)
                .setLargeIcon(picture)
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setSilent(silent || error == null && isGroup && isMuted(ctx, key))
                .addInvisibleAction(read)
                .addAction(reply)
        hasPostedNotifs = true
        nm.notify(id, builder.build())
    }
}
