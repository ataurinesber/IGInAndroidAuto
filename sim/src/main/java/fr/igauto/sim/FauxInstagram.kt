package fr.igauto.sim

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import org.json.JSONObject

/** Nom du compte : la vraie appli le met comme « utilisateur » de ses notifications. */
const val MOI = "mon_compte_insta"

/** Joue Instagram : notifications de messages privés au même format que la vraie appli, et réponse par son bouton « Répondre ». */
object FauxInstagram {
    /** de == null : message sans expéditeur. */
    private class Message(val de: String?, val texte: String, val mime: String?, val heure: Long)
    private class Conversation(val titre: String, val groupe: Boolean) {
        val tag = "direct_$titre"
        val messages = mutableListOf<Message>()
        var reponse: PendingIntent? = null
    }

    private const val ID = 64278
    private val conversations = HashMap<String, Conversation>()
    private val main = Handler(Looper.getMainLooper())
    private var echo = "compte"
    private var avecStyle = true
    private var derniereHeure = 0L

    private fun notifications(c: Context) = c.getSystemService(NotificationManager::class.java)

    fun raz(c: Context) {
        conversations.clear()
        echo = "compte"
        avecStyle = true
        notifications(c).cancelAll()
    }

    fun ordre(c: Context, o: String, j: JSONObject) {
        fun champ(nom: String) = j.optString(nom).ifEmpty { null }
        val de = champ("de")
        val titre = champ("groupe") ?: champ("conv") ?: de ?: ""
        val conv = conversations.getOrPut(titre) { Conversation(titre, champ("groupe") != null) }
        val moi = j.optBoolean("moi")
        when (o) {
            "msg" -> ajouter(c, conv, if (moi) MOI else de, champ("texte") ?: "", champ("mime"), sonore = !moi)
            "reaction" -> ajouter(c, conv, de, "A réagi ${champ("emoji")} à votre message", null, sonore = true)
            "lu_ailleurs" -> oublier(c, conv)
            "reposte" -> {
                notifications(c).cancel(conv.tag, ID)
                main.postDelayed({ publier(c, conv, sonore = true) }, 50)
            }
            "bouton_mort" -> conv.reponse?.cancel()
            "appel" -> autre(c, "ig_direct_video_chat", titre, "Appel vidéo entrant")
            "jaime" -> autre(c, "ig_likes", titre, "$titre a aimé votre photo")
            "echo" -> echo = j.getString("mode")
            "sans_style" -> avecStyle = false
            else -> dire("💥 ordre inconnu : $o")
        }
    }

    /** Réponse reçue par le bouton « Répondre » de la notification. */
    fun envoyer(c: Context, titre: String, texte: String) {
        dire("📤 INSTAGRAM ENVOIE [$titre] « $texte »")
        val conv = conversations[titre] ?: return
        main.postDelayed({
            when (echo) {
                "compte" -> ajouter(c, conv, MOI, texte, null, sonore = false)
                "nul" -> ajouter(c, conv, null, texte, null, sonore = false)
                "annule" -> oublier(c, conv)
            }
        }, 300)
    }

    private fun oublier(c: Context, conv: Conversation) {
        conv.messages.clear()
        notifications(c).cancel(conv.tag, ID)
    }

    private fun ajouter(c: Context, conv: Conversation, de: String?, texte: String, mime: String?, sonore: Boolean) {
        derniereHeure = maxOf(System.currentTimeMillis(), derniereHeure + 1)
        conv.messages += Message(de, texte, mime, derniereHeure)
        if (conv.messages.size > 8) conv.messages.removeAt(0)
        publier(c, conv, sonore)
    }

    private fun canal(c: Context, id: String) =
        notifications(c).createNotificationChannel(NotificationChannel(id, id, NotificationManager.IMPORTANCE_HIGH))

    private fun autre(c: Context, canal: String, titre: String, texte: String) {
        canal(c, canal)
        val n = NotificationCompat.Builder(c, canal).setSmallIcon(android.R.drawable.sym_action_chat).setContentTitle(titre).setContentText(texte).build()
        notifications(c).notify(canal, 1, n)
    }

    private fun publier(c: Context, conv: Conversation, sonore: Boolean) {
        canal(c, "ig_direct")
        val reponse = PendingIntent.getBroadcast(
            c, 0, Intent(c, ReponseInsta::class.java).setData(Uri.fromParts("insta", conv.titre, null)),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        conv.reponse = reponse
        val builder = NotificationCompat.Builder(c, "ig_direct")
            .setSmallIcon(android.R.drawable.sym_action_chat)
            .setLargeIcon(photo(conv.titre))
            .setShortcutId(conv.tag)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setAutoCancel(true)
            .setSilent(!sonore)
            .setContentIntent(PendingIntent.getActivity(c, 0, Intent(c, Accueil::class.java), PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE))
            .addAction(NotificationCompat.Action.Builder(0, "Répondre", reponse).addRemoteInput(RemoteInput.Builder("texte").setLabel("Répondre").build()).build())
        if (avecStyle) builder.setStyle(style(conv))
        else conv.messages.last().let { builder.setContentTitle(it.de).setContentText(it.texte) }
        notifications(c).notify(conv.tag, ID, builder.build())
    }

    private fun style(conv: Conversation): NotificationCompat.MessagingStyle {
        val style = NotificationCompat.MessagingStyle(personne(MOI))
        if (conv.groupe) style.setGroupConversation(true).setConversationTitle(conv.titre)
        conv.messages.forEach { m ->
            val message = NotificationCompat.MessagingStyle.Message(m.texte, m.heure, m.de?.let(::personne))
            if (m.mime != null) message.setData(m.mime, Uri.parse("content://insta/${m.heure}"))
            style.addMessage(message)
        }
        return style
    }

    private fun personne(nom: String) = Person.Builder().setName(nom).setIcon(IconCompat.createWithBitmap(photo(nom))).build()

    /** Disque de couleur avec l'initiale. */
    private fun photo(nom: String): Bitmap {
        val image = Bitmap.createBitmap(192, 192, Bitmap.Config.ARGB_8888)
        val dessin = Canvas(image)
        val pinceau = Paint(Paint.ANTI_ALIAS_FLAG)
        pinceau.color = Color.HSVToColor(floatArrayOf((nom.hashCode() and 0xffff) % 360f, 0.6f, 0.7f))
        dessin.drawCircle(96f, 96f, 96f, pinceau)
        pinceau.color = Color.WHITE
        pinceau.textSize = 110f
        pinceau.textAlign = Paint.Align.CENTER
        dessin.drawText(nom.take(1).uppercase(), 96f, 134f, pinceau)
        return image
    }
}

class ReponseInsta : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val texte = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("texte") ?: return
        FauxInstagram.envoyer(context.applicationContext, intent.data!!.schemeSpecificPart, texte.toString())
    }
}
