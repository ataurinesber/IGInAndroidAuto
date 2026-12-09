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
}

/** Ajoute m sauf doublon (déjà présent, ou même expéditeur + texte que le dernier). */
fun appendIfNew(history: MutableList<Msg>, m: Msg, max: Int = 15): Boolean {
    val last = history.lastOrNull()
    if (m in history || (last != null && last.sender == m.sender && last.text == m.text)) return false
    history += m
    while (history.size > max) history.removeAt(0)
    return true
}

fun isReaction(text: String): Boolean = listOf(
    "a réagi", "reacted", "a aimé un message", "a aimé votre message", "liked a message", "liked your message"
).any { text.trim().startsWith(it, ignoreCase = true) }

// shortcut: état en mémoire, perdu si Android tue l'app ; persister si ça gêne en pratique.
object Bridge {
    const val IG = "com.instagram.android"
    const val CHANNEL = "ig_auto"
    const val KEY_TEXT = "reply_text"
    const val EXTRA_KEY = "conv_key"
    const val ACTION_REPLY = "fr.igauto.REPLY"
    const val ACTION_READ = "fr.igauto.READ"

    val convs = HashMap<String, Conv>()
    private var nextId = 1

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

    fun conv(key: String) = convs.getOrPut(key) { Conv(key, nextId++) }

    fun markRead(ctx: Context, key: String) {
        convs.remove(key)?.let { NotificationManagerCompat.from(ctx).cancel(it.id) }
    }

    /** Renvoie le texte dicté dans l'action « Répondre » de la notif Instagram d'origine. */
    fun reply(ctx: Context, key: String, text: String): Boolean {
        val c = convs[key] ?: return false
        val a = c.igReply
        val ok = a != null && try {
            val results = Bundle().apply { a.remoteInputs.forEach { putCharSequence(it.resultKey, text) } }
            val fill = Intent()
            android.app.RemoteInput.addResultsToIntent(a.remoteInputs, fill, results)
            a.actionIntent.send(ctx, 0, fill)
            true
        } catch (e: PendingIntent.CanceledException) {
            false
        }
        c.msgs += Msg(null, if (ok) text else "⚠️ Non envoyé : $text", System.currentTimeMillis())
        while (c.msgs.size > 15) c.msgs.removeAt(0)
        if (inCar(ctx)) post(ctx, c, silent = true)
        return ok
    }

    @SuppressLint("MissingPermission") // vérifiée juste en dessous
    fun post(ctx: Context, c: Conv, silent: Boolean) {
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
        c.msgs.forEach { m ->
            style.addMessage(m.text, m.time, m.sender?.let { name ->
                Person.Builder().setName(name).setIcon(c.avatars[name]?.let(IconCompat::createWithBitmap)).build()
            })
        }

        fun pi(action: String, code: Int, mutable: Boolean) = PendingIntent.getBroadcast(
            ctx, code,
            Intent(ctx, ReplyReceiver::class.java).setAction(action).putExtra(EXTRA_KEY, c.key),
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

        val open = ctx.packageManager.getLaunchIntentForPackage(IG)?.let {
            PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE)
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
