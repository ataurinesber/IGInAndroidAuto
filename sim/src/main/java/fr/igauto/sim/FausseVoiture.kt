package fr.igauto.sim

import android.app.Notification
import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput

const val APPLI = "fr.igauto"

/** Notification.FLAG_SILENT : posé par setSilent() sur les Android récents (avant, c'était le groupe « silent »). */
private const val FLAG_SILENT = 1 shl 17

/** Joue Android Auto : mêmes règles que la doc officielle pour accepter une notification, la lire et y répondre. */
object FausseVoiture {
    private class Carte(val titre: String) {
        var moi: String? = null
        var messages = emptyList<NotificationCompat.MessagingStyle.Message>()
        lateinit var repondre: NotificationCompat.Action
        lateinit var lu: NotificationCompat.Action
        var active = false
        var attendReponse = false
    }

    private val cartes = LinkedHashMap<String, Carte>()
    private val main = Handler(Looper.getMainLooper())

    private fun prefs(c: Context) = c.getSharedPreferences("voiture", Context.MODE_PRIVATE)
    fun branchee(c: Context) = prefs(c).getBoolean("branchee", false)

    fun raz(c: Context) {
        prefs(c).edit().clear().commit()
        cartes.clear()
        FauxEcran.compte = false
    }

    fun brancher(c: Context, branchee: Boolean, signal: Boolean) {
        prefs(c).edit().putBoolean("branchee", branchee).commit()
        if (!branchee) {
            FauxEcran.fermer(c)
            cartes.clear()
        }
        dire(if (branchee) "🚗 voiture branchée" else "🚗 voiture débranchée")
        if (signal) c.sendBroadcast(Intent("androidx.car.app.connection.action.CAR_CONNECTION_UPDATED"))
    }

    private fun nom(m: NotificationCompat.MessagingStyle.Message) = m.person?.name?.toString()
    private fun ecrire(l: List<NotificationCompat.MessagingStyle.Message>) = l.joinToString(" ") { "« ${nom(it) ?: "Moi"} : ${it.text} »" }

    fun recue(c: Context, sbn: StatusBarNotification) {
        val n = sbn.notification
        if (sbn.packageName != APPLI || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return
        val style = NotificationCompat.MessagingStyle.extractMessagingStyleFromNotification(n)
        val moi = style?.user?.name?.toString()
        val messages = style?.messages.orEmpty()
        val titre = cartes[sbn.key]?.titre ?: style?.conversationTitle?.toString()
            ?: messages.mapNotNull(::nom).lastOrNull { it != moi } ?: n.extras.getCharSequence(Notification.EXTRA_TITLE).toString()
        if (!branchee(c)) return dire("📱 DOUBLON hors voiture [$titre] ${ecrire(messages)}")

        val actions = (0 until NotificationCompat.getActionCount(n)).mapNotNull { NotificationCompat.getAction(n, it) } + NotificationCompat.getInvisibleActions(n)
        val repondre = actions.firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_REPLY && !it.showsUserInterface && it.remoteInputs?.size == 1 }
        val lu = actions.firstOrNull { it.semanticAction == NotificationCompat.Action.SEMANTIC_ACTION_MARK_AS_READ && !it.showsUserInterface }
        if (style == null || repondre == null || lu == null) {
            dire("🚫 VOITURE IGNORE [$titre] ${ecrire(messages)} : il manque ${if (style == null) "MessagingStyle" else if (repondre == null) "Répondre" else "Marquer comme lu"}")
            return retirer(sbn.key)
        }

        val carte = cartes.getOrPut(sbn.key) { Carte(titre) }
        val connus = if (carte.active) carte.messages.map { it.timestamp to it.text.toString() } else emptyList()
        val nouveaux = messages.filter { it.timestamp to it.text.toString() !in connus }
        carte.moi = moi
        carte.messages = messages
        carte.repondre = repondre
        carte.lu = lu
        carte.active = true
        val silencieux = n.flags and FLAG_SILENT != 0 || n.groupAlertBehavior == Notification.GROUP_ALERT_SUMMARY && n.group == "silent"
        dire("${if (silencieux) "🔕 VOITURE silencieux" else "🔔 VOITURE ALERTE"} [$titre] ${ecrire(nouveaux.ifEmpty { messages })}")
    }

    fun retirer(cle: String) {
        val carte = cartes[cle]?.takeIf { it.active } ?: return
        carte.active = false
        dire("🗑️ carte retirée [${carte.titre}]")
    }

    private fun trouver(titre: String): Carte? = cartes.values.filter { it.titre == titre }.let { l -> l.firstOrNull { it.active } ?: l.lastOrNull() }

    /** Le conducteur touche la carte. Android Auto 18.2 marque lu dès le début de la lecture ; [longuement] joue une voiture qui attend la fin, 3 s plus tard. */
    fun ecouter(titre: String, longuement: Boolean) {
        val carte = trouver(titre)?.takeIf { it.active } ?: return dire("🔇 rien à lire [$titre]")
        val aLire = carte.messages.filter { nom(it) != null && nom(it) != carte.moi }
        if (aLire.isEmpty()) dire("🔇 rien à lire [$titre]")
        aLire.forEach { dire("🔊 VOITURE LIT [$titre] « ${nom(it)} : ${it.text} »") }
        carte.attendReponse = true
        // La voiture garde l'action de la version qu'elle lit, même si une autre arrive pendant la lecture.
        val lu = carte.lu.actionIntent!!
        main.postDelayed({
            dire("✅ VOITURE marque lu [$titre]")
            lu.send()
        }, if (longuement) 3_000 else 0)
    }

    /** Réponse dictée : possible sur une carte affichée, ou juste après l'avoir écoutée même si l'appli l'a retirée. */
    fun repondre(c: Context, titre: String, texte: String) {
        val carte = trouver(titre)?.takeIf { it.active || it.attendReponse } ?: return dire("🚫 la voiture ne propose pas de répondre [$titre]")
        carte.attendReponse = false
        dire("🎤 CONDUCTEUR dicte [$titre] « $texte »")
        val entrees = carte.repondre.remoteInputs!!
        val resultat = Intent()
        RemoteInput.addResultsToIntent(entrees, resultat, Bundle().apply { putCharSequence(entrees[0].resultKey, texte) })
        try {
            carte.repondre.actionIntent!!.send(c, 0, resultat)
        } catch (e: PendingIntent.CanceledException) {
            dire("💥 le bouton Répondre de la notification ne marche plus [$titre]")
        }
    }
}

class Oreille : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification) = FausseVoiture.recue(this, sbn)
    override fun onNotificationRemoved(sbn: StatusBarNotification) = FausseVoiture.retirer(sbn.key)
}

/** « Le téléphone est-il branché à Android Auto ? », à la même adresse que la vraie voiture. */
class Connexion : ContentProvider() {
    override fun onCreate() = true
    override fun query(uri: Uri, colonnes: Array<String>?, filtre: String?, valeurs: Array<String>?, tri: String?): Cursor =
        MatrixCursor(arrayOf("CarConnectionState")).apply { addRow(arrayOf(if (FausseVoiture.branchee(context!!)) 2 else 0)) }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, valeurs: ContentValues?): Uri? = null
    override fun delete(uri: Uri, filtre: String?, valeurs: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, filtre: String?, valeurs: Array<String>?) = 0
}
