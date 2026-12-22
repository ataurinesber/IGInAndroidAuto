package fr.igauto

import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.car.app.CarAppService
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.constraints.ConstraintManager
import androidx.car.app.messaging.model.CarMessage
import androidx.car.app.messaging.model.ConversationCallback
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.CarIcon
import androidx.car.app.model.CarText
import androidx.car.app.messaging.model.ConversationItem
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.core.app.Person
import androidx.car.app.model.Template
import androidx.car.app.validation.HostValidator
import androidx.core.graphics.drawable.IconCompat
import androidx.car.app.CarToast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner

class IgCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator = if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
        HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
    } else {
        HostValidator.Builder(applicationContext)
            .addAllowedHosts(androidx.car.app.R.array.hosts_allowlist_sample)
            .build()
    }

    override fun onCreateSession(): Session = IgCarSession()
}

class IgCarSession : Session() {
    private lateinit var screen: ConversationsScreen
    override fun onCreateScreen(intent: Intent): Screen = ConversationsScreen(carContext).also { screen = it }

    /** Rouverte depuis le lanceur : Android Auto recommence à compter les étapes. */
    override fun onNewIntent(intent: Intent) = screen.restart()
}

/**
 * Android Auto ferme l'appli à la 5e étape. Un affichage qui garde les mêmes lignes dans le même ordre n'en est pas une :
 * tant que l'écran est ouvert, chaque conversation reste donc à sa place, et une nouvelle n'est ajoutée que s'il reste de la marge
 * (sa notification sonne de toute façon).
 */
fun keepRows(shown: List<String>, all: List<ConvSnapshot>, room: Boolean): List<ConvSnapshot> {
    val kept = shown.mapNotNull { key -> all.firstOrNull { it.key == key } }
    return if (room) all.filter { it.key !in shown } + kept else kept
}

class ConversationsScreen(carContext: CarContext) : Screen(carContext) {
    private val app = carContext.applicationContext // carContext parle la langue de la voiture, pas celle choisie pour l'appli
    private var rows = emptyList<String>()
    private var steps = 0
    private var fresh = true                    // premier affichage, ou retour d'un autre écran : la liste peut changer sans compter
    private val listener: () -> Unit = { invalidate() }

    init {
        lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                Bridge.addListener(listener)
            }

            override fun onStop(owner: LifecycleOwner) {
                Bridge.removeListener(listener)
            }
        })
    }

    fun restart() {
        steps = 0
        fresh = true
        invalidate()
    }

    override fun onGetTemplate(): Template {
        // Celles à qui répondre d'abord, puis les réactions et les messages envoyés.
        val all = Bridge.snapshots().sortedByDescending { isReplyableConv(it.msgs, it.read) }
        val free = fresh || carContext.getCarService(ConstraintManager::class.java).isAppDrivenRefreshEnabled
        // 1 étape pour l'ouverture, 2 pour de nouvelles conversations, 1 pour les réponses rapides.
        val list = (if (free) all else keepRows(rows, all, steps < 2)).take(10)
        val keys = list.map { it.key }
        if (!free && keys != rows) steps++
        rows = keys
        fresh = false
        return buildConversationsTemplate(list, app::getString,
            { c ->
                fresh = true
                screenManager.push(QuickReplyScreen(carContext, c))
            },
            { c -> Bridge.markRead(app, c.key, c.shown()) },
            { c, text -> Bridge.reply(app, c.key, text, c.shown(), fromCar = true) })
    }
}

fun buildConversationsTemplate(snapshots: List<ConvSnapshot>, string: (Int) -> String, onOpenQuickReply: (ConvSnapshot) -> Unit, onMarkRead: (ConvSnapshot) -> Unit, onReply: (ConvSnapshot, String) -> Unit): ListTemplate {
    val items = ItemList.Builder().setNoItemsMessage(string(R.string.car_empty))
    val self = Person.Builder().setName(string(R.string.me)).setKey("self").build()
    fun spoken(m: Msg) = cleanForSpeech(m.text, string(R.string.link), string(R.string.reel)).ifBlank { m.text }
    snapshots.forEach { c ->
        if (isReplyableConv(c.msgs, c.read)) {
            // 5 messages (conseil de Google), ou plus s'il y a davantage de non lus : la voiture les marque tous lus d'un coup.
            val firstUnread = c.msgs.indexOfFirst { it.sender != null && it !in c.read }
            val messages = c.msgs.takeLast(if (firstUnread < 0) 5 else maxOf(5, c.msgs.size - firstUnread)).map { m ->
                CarMessage.Builder()
                    .setSender(m.sender?.let { name ->
                        Person.Builder().setName(name).setKey(name).apply {
                            c.avatars[name]?.let { setIcon(IconCompat.createWithBitmap(it)) }
                        }.build()
                    } ?: self)
                    .setBody(CarText.create(spoken(m)))
                    .setReceivedTimeEpochMillis(m.time)
                    .setRead(m in c.read)
                    .build()
            }
            val item = ConversationItem.Builder(c.key, CarText.create(c.title), self, messages, object : ConversationCallback {
                override fun onMarkAsRead() = onMarkRead(c)
                override fun onTextReply(replyText: String) = onReply(c, replyText)
            }).setGroupConversation(c.isGroup)
                .addAction(Action.Builder().setIcon(CarIcon.COMPOSE_MESSAGE).setOnClickListener { onOpenQuickReply(c) }.build())
            c.picture?.let { item.setIcon(CarIcon.Builder(IconCompat.createWithBitmap(it)).build()) }
            items.addItem(item.build())
        } else {
            val last = c.msgs.last()
            val bmp = c.picture ?: last.sender?.let { c.avatars[it] }
            val unread = unreadForCar(c.msgs, c.read).isNotEmpty()
            val text = if (last.sender == null) string(R.string.says).format(string(R.string.me), spoken(last)) else spoken(last)
            val row = Row.Builder().setTitle(c.title).addText(if (unread) "● $text" else text)
                .setOnClickListener { onMarkRead(c) }
            bmp?.let { row.setImage(CarIcon.Builder(IconCompat.createWithBitmap(it)).build(), Row.IMAGE_TYPE_ICON) }
            items.addItem(row.build())
        }
    }
    return ListTemplate.Builder()
        .setHeader(Header.Builder().setTitle("IGInAndroidAuto").setStartHeaderAction(Action.APP_ICON).build())
        .setSingleList(items.build()).build()
}

class QuickReplyScreen(carContext: CarContext, private val c: ConvSnapshot) : Screen(carContext) {
    private val app = carContext.applicationContext
    override fun onGetTemplate(): Template {
        val items = ItemList.Builder()
        Bridge.quickReplies(app).forEach { choice -> items.addItem(Row.Builder().setTitle(choice).setOnClickListener {
            val ok = Bridge.reply(app, c.key, choice, c.shown(), fromCar = true)
            CarToast.makeText(carContext, if (ok) app.getString(R.string.car_sent, choice) else app.getString(R.string.send_failed), CarToast.LENGTH_SHORT).show()
            if (ok) screenManager.pop()
        }.build()) }
        return ListTemplate.Builder().setHeader(Header.Builder().setTitle(c.title).setStartHeaderAction(Action.BACK).build()).setSingleList(items.build()).build()
    }
}
