package fr.igauto.sim

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.location.Location
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.car.app.CarContext
import androidx.car.app.FailureResponse
import androidx.car.app.HandshakeInfo
import androidx.car.app.IAppHost
import androidx.car.app.IAppManager
import androidx.car.app.ICarApp
import androidx.car.app.ICarHost
import androidx.car.app.IOnDoneCallback
import androidx.car.app.ISurfaceCallback
import androidx.car.app.OnDoneCallback
import androidx.car.app.constraints.IConstraintHost
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.Item
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.model.TemplateWrapper
import androidx.car.app.serialization.Bundleable

/**
 * Joue l'écran d'Android Auto : parle à l'appli par le protocole officiel et écrit ce qui est affiché.
 * Par défaut comme le vrai (18.2, mesuré sur téléphone) : rafraîchissements libres, liste non coupée.
 * [compte] joue une voiture stricte : 5 étapes au plus (doc officielle), 6 lignes.
 */
object FauxEcran {
    private class Etape(val numero: Int, val structure: Any)

    private val lignesMax get() = if (compte) 6 else 1000
    private val SERVICE = ComponentName(APPLI, "fr.igauto.IgCarAppService")
    private val main = Handler(Looper.getMainLooper())
    private var connexion: ServiceConnection? = null
    private var ecran: IAppManager? = null
    private lateinit var contexte: Context
    private val pile = ArrayList<Etape>()          // une case par écran empilé dans l'appli
    private var lignes = emptyList<Item>()
    @Volatile var compte = false                   // vrai : les rafraîchissements comptent (isAppDrivenRefreshEnabled = false)

    fun ouvrir(c: Context) {
        if (connexion != null) return dire("🚫 écran : déjà ouvert")
        contexte = c
        val co = object : ServiceConnection {
            override fun onServiceConnected(nom: ComponentName, service: IBinder) = demarrer(ICarApp.Stub.asInterface(service))
            override fun onServiceDisconnected(nom: ComponentName) = fermer(c)   // l'appli s'est arrêtée
        }
        connexion = co
        if (!c.bindService(Intent("androidx.car.app.CarAppService").setComponent(SERVICE), co, Context.BIND_AUTO_CREATE)) {
            dire("💥 l'écran de la voiture ne trouve pas l'appli")
            fermer(c)
        }
    }

    fun fermer(c: Context) {
        val co = connexion ?: return
        connexion = null
        ecran = null
        pile.clear()
        lignes = emptyList()
        c.unbindService(co)
        dire("🖥️ écran fermé")
    }

    /** Suite d'un appel à l'appli : toujours sur le fil principal, et seulement si l'écran est encore ouvert. */
    private fun suite(quoi: String, apres: (Any?) -> Unit = {}) = object : IOnDoneCallback.Stub() {
        override fun onSuccess(reponse: Bundleable?) {
            main.post { if (connexion != null) apres(reponse?.get()) }
        }
        override fun onFailure(erreur: Bundleable?) {
            main.post { plante(quoi, erreur) }
        }
    }

    private fun plante(quoi: String, erreur: Bundleable?) {
        if (connexion == null) return
        val trace = (erreur?.get() as? FailureResponse)?.stackTrace.orEmpty().lines()
        dire("💥 l'écran de la voiture plante ($quoi) : ${trace.firstOrNull()} ${trace.firstOrNull { "at fr.igauto" in it }.orEmpty().trim()}")
        fermer(contexte)
    }

    private fun demarrer(app: ICarApp) {
        val intent = Intent(Intent.ACTION_MAIN).setComponent(SERVICE)
        val invalider = Runnable { ecran?.getTemplate(suite("affichage") { montrer(it as TemplateWrapper) }) }
        val hoteAppli = object : IAppHost.Stub() {
            override fun invalidate() {
                main.removeCallbacks(invalider)
                main.postDelayed(invalider, 100)
            }
            override fun showToast(texte: CharSequence?, duree: Int) = dire("🍞 toast « $texte »")
            override fun setSurfaceCallback(rappel: ISurfaceCallback?) = Unit
            override fun sendLocation(position: Location?) = Unit
            override fun showAlert(alerte: Bundleable?) = Unit
            override fun dismissAlert(id: Int) = Unit
            override fun openMicrophone(demande: Bundleable?): Bundleable? = null
        }
        val contraintes = object : IConstraintHost.Stub() {
            override fun getContentLimit(type: Int) = lignesMax
            override fun isAppDrivenRefreshEnabled() = !compte
        }
        val hote = object : ICarHost.Stub() {
            override fun startCarApp(demande: Intent?) = Unit
            override fun getHost(type: String?): IBinder? = when (type) {
                CarContext.APP_SERVICE -> hoteAppli
                CarContext.CONSTRAINT_SERVICE -> contraintes
                else -> null
            }
            override fun finish() {
                main.post { fermer(contexte) }
            }
        }
        app.getAppInfo(suite("informations") {
            app.onHandshakeCompleted(Bundleable.create(HandshakeInfo(contexte.packageName, 7)), suite("poignée de main") {
                app.onAppCreate(hote, intent, contexte.resources.configuration, suite("création") {
                    app.onAppStart(suite("démarrage") {
                        app.onAppResume(suite("reprise") {
                            app.getManager(CarContext.APP_SERVICE, suite("accès à l'écran") {
                                ecran = it as IAppManager
                                invalider.run()
                            })
                        })
                    })
                })
            })
        })
    }

    private fun titre(t: ListTemplate) = (t.header?.title ?: t.title)?.toString().orEmpty()
    private fun titre(i: Item) = when (i) {
        is Row -> i.title.toString()
        is ConversationItem -> i.title.toString()
        else -> i.javaClass.simpleName
    }
    private fun sections(t: ListTemplate): List<Pair<String, ItemList>> =
        t.singleList?.let { listOf("" to it) } ?: t.sectionedLists.map { it.header.toString() to it.itemList }

    /** Ce qui ne doit pas changer pour qu'un nouvel affichage soit un simple rafraîchissement (doc de ListTemplate). */
    private fun structure(t: Template): Any =
        if (t !is ListTemplate || !compte) t.javaClass
        else listOf(titre(t), sections(t).map { (entete, liste) -> entete to liste.items.map(::titre) })

    private fun montrer(enveloppe: TemplateWrapper) {
        val t = enveloppe.template
        val structure = structure(t)
        val profondeur = maxOf(1, enveloppe.templateInfosForScreenStack.size)
        val avant = pile.lastOrNull()
        val numero = when {
            avant == null -> 1
            profondeur < pile.size -> pile[profondeur - 1].numero
            profondeur == pile.size && structure == avant.structure -> avant.numero
            else -> avant.numero + 1
        }
        while (pile.size >= profondeur) pile.removeAt(pile.lastIndex)
        while (pile.size < profondeur) pile += Etape(numero, structure)
        // Règle officielle : 5 étapes au plus, et la 5e ne peut pas être une liste.
        if (numero > 5 || numero == 5 && t is ListTemplate) {
            dire("💥 Android Auto fermerait l'appli : trop d'étapes ($numero)")
            return fermer(contexte)
        }
        if (t !is ListTemplate) {
            lignes = emptyList()
            return dire("🖥️ ÉCRAN « ${t.javaClass.simpleName} » (étape $numero/5)")
        }
        dire("🖥️ ÉCRAN « ${titre(t)} » (étape $numero/5)")
        val toutes = sections(t).flatMap { it.second.items }
        lignes = toutes.take(lignesMax)
        var place = lignesMax
        for ((entete, liste) in sections(t)) {
            if (entete.isNotEmpty() && place > 0) dire("🖥️   [$entete]")
            if (liste.items.isEmpty()) dire("🖥️   (liste vide) ${liste.noItemsMessage}")
            liste.items.take(place).forEach { dire("🖥️   • ${decrire(it)}") }
            place = maxOf(0, place - liste.items.size)
        }
        if (toutes.size > lignesMax) dire("🖥️   ✂️ la voiture coupe la suite : ${toutes.size - lignesMax} lignes de trop")
    }

    private fun aLire(i: ConversationItem) = i.messages.filter { !it.isRead && it.sender != null && it.sender?.key != i.self.key }

    private fun decrire(i: Item): String = when (i) {
        is Row -> (listOf(titre(i)) + i.texts).joinToString(" — ")
        is ConversationItem -> listOfNotNull(
            titre(i) + if (i.isGroupConversation) " (groupe)" else "",
            aLire(i).size.takeIf { it > 0 }?.let { "$it non lus" },
            i.messages.joinToString(" ") { "« ${it.sender?.name ?: "Moi"} : ${it.body} »" },
            "[écouter] [répondre]" + if (i.actions.isEmpty()) "" else " +${i.actions.size} bouton"
        ).joinToString(" — ")
        else -> titre(i)
    }

    private fun fait(quoi: String) = object : OnDoneCallback {
        override fun onFailure(reponse: Bundleable) {
            main.post { plante(quoi, reponse) }
        }
    }

    fun retour() {
        val e = ecran ?: return dire("🚫 écran : fermé")
        e.onBackPressed(suite("retour"))
    }

    fun appuyer(titre: String) {
        if (ecran == null) return dire("🚫 écran : fermé")
        val ligne = lignes.firstOrNull { titre(it) == titre } ?: return dire("🚫 écran : pas de ligne « $titre »")
        val bouton = if (ligne is ConversationItem) ligne.actions.firstOrNull()?.onClickDelegate else (ligne as? Row)?.onClickDelegate
        if (bouton == null) dire("🚫 écran : « $titre » n'a pas de bouton") else bouton.sendClick(fait("appui sur $titre"))
    }

    private fun conversation(titre: String): ConversationItem? {
        val c = lignes.firstOrNull { it is ConversationItem && titre(it) == titre } as? ConversationItem
        if (c == null) dire("🚫 écran : on ne peut ni écouter ni répondre à « $titre »")
        return c
    }

    fun ecouter(titre: String) {
        val conv = conversation(titre) ?: return
        val messages = aLire(conv)
        if (messages.isEmpty()) dire("🔇 rien à lire [$titre]")
        messages.forEach { dire("🔊 VOITURE LIT [$titre] « ${it.sender?.name} : ${it.body} »") }
        conv.conversationCallbackDelegate.sendMarkAsRead(fait("marquer comme lu"))
    }

    fun repondre(titre: String, texte: String) {
        val conv = conversation(titre) ?: return
        dire("🎤 CONDUCTEUR dicte [$titre] « $texte »")
        conv.conversationCallbackDelegate.sendTextReply(texte, fait("réponse"))
    }
}
