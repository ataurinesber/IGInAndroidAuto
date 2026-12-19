package fr.igauto

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/** Écran unique : une liste d'étapes à cocher une fois pour toutes. */
class MainActivity : Activity() {
    private lateinit var steps: LinearLayout
    private var pendingKey: String? = null
    private val requestSpeech = 41

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pending_key", pendingKey)
        super.onSaveInstanceState(outState)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingKey = savedInstanceState?.getString("pending_key")
        steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(text("IGInAndroidAuto", 28f, bold = true))
            addView(text("Tes messages privés Instagram dans Android Auto, avec réponse vocale.", 16f))
            addView(steps)
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(dp(24), bars.top + dp(24), dp(24), bars.bottom + dp(24))
            insets
        }
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        val listening = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        if (listening && IgListener.instance == null) runCatching { NotificationListenerService.requestRebind(ComponentName(this, IgListener::class.java)) }
        render()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) = render()

    private fun render() {
        steps.removeAllViews()
        section("Conversations")
        val conversations = Bridge.convs.values.filter { it.msgs.isNotEmpty() }.sortedByDescending { it.msgs.lastOrNull()?.time ?: 0L }
        if (conversations.isEmpty()) info("", "Aucune conversation pour l'instant. Elles s'affichent ici dès qu'un message Instagram arrive.")
        conversations.forEach { c ->
            val last = c.msgs.lastOrNull()
            val title = c.displayTitle()
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(8), 0, dp(8))
                isClickable = true
                isFocusable = true
                foreground = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a -> a.getDrawable(0).also { a.recycle() } } // TypedArray.use exige l'API 31
            }
            c.picture?.let { bitmap ->
                line.addView(ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    background = android.graphics.drawable.GradientDrawable().apply { shape = android.graphics.drawable.GradientDrawable.OVAL }
                    contentDescription = "Photo de $title"
                }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
            }
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(text(title, 17f, bold = true))
            details.addView(text(last?.let { "${it.sender ?: "Moi"} : ${it.text}" } ?: "", 15f).apply { maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
            line.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            line.contentDescription = "$title. ${last?.let { "${it.sender ?: "Moi"} : ${it.text}" } ?: "Aucun message"}"
            line.setOnClickListener { startVoiceReply(c.key, title) }
            steps.addView(line)
        }
        section("À faire une fois")

        val canNotify = Build.VERSION.SDK_INT < 33 ||
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        step(canNotify, "Afficher les messages dans Android Auto", "Autoriser") {
            if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }

        val listening = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        step(
            listening, "Lire les notifications Instagram", "Ouvrir les réglages",
            "Option grisée ? Paramètres → Applis → IGInAndroidAuto → ⋮ → « Autoriser les paramètres restreints »."
        ) { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }

        val awake = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        step(
            awake, "Rester actif en arrière-plan", "Ouvrir les réglages",
            "Choisis « Toutes les applis » → IGInAndroidAuto → « Ne pas optimiser »."
        ) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }

        info("ℹ️", "Dans Android Auto : Paramètres développeur → coche « Sources inconnues ».")

        section("État")
        info(if (IgListener.instance != null) "✅" else "⏳", if (IgListener.instance != null) "Service de notifications actif." else "Service de notifications inactif.")
        info(
            if (Bridge.inCar(this)) "🚗" else "📱",
            if (Bridge.inCar(this)) "Connecté à Android Auto : les messages y sont envoyés."
            else "Pas en voiture : IGInAndroidAuto reste discret (pas de notifications en double)."
        )
        when (Bridge.lastIgHadReply) {
            null -> info("⏳", "Réponse vocale : en attente d'un message Instagram pour vérifier.")
            true -> info("✅", "Réponse vocale : disponible.")
            false -> info("❌", "Réponse vocale : Instagram ne la propose pas sur ce téléphone.")
        }
        section("Réglages")
        steps.addView(android.widget.Switch(this).apply {
            text = "Groupes en silencieux en voiture"
            isChecked = getSharedPreferences("igauto", MODE_PRIVATE).getBoolean("mute_groups", false)
            setOnCheckedChangeListener { _, checked -> getSharedPreferences("igauto", MODE_PRIVATE).edit().putBoolean("mute_groups", checked).apply() }
        })
    }

    private fun startVoiceReply(key: String, title: String) {
        val c = Bridge.convs[key] ?: return
        if (c.igReply == null) {
            Toast.makeText(this, "Instagram ne permet pas de répondre à cette conversation.", Toast.LENGTH_SHORT).show()
            return
        }
        pendingKey = key
        val intent = Intent("android.speech.action.RECOGNIZE_SPEECH").apply {
            putExtra("android.speech.extra.LANGUAGE_MODEL", "free_form")
            putExtra("android.speech.extra.PROMPT", "Message pour $title")
        }
        try { startActivityForResult(intent, requestSpeech) }
        catch (e: ActivityNotFoundException) {
            pendingKey = null
            Toast.makeText(this, "Reconnaissance vocale indisponible", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("API de résultat requise par RecognizerIntent")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != requestSpeech) return
        val key = pendingKey ?: return
        pendingKey = null
        if (resultCode != RESULT_OK) return
        val spoken = data?.getStringArrayListExtra("android.speech.extra.RESULTS")?.firstOrNull() ?: return
        val c = Bridge.convs[key] ?: return
        val title = c.displayTitle()
        AlertDialog.Builder(this).setTitle("Envoyer à $title ?").setMessage(spoken)
            .setPositiveButton("Envoyer") { _, _ ->
                val sent = Bridge.reply(this, key, spoken, fromCar = false)
                Toast.makeText(this, if (sent) "Message envoyé" else "Échec de l'envoi", Toast.LENGTH_SHORT).show()
                render()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun step(done: Boolean, title: String, button: String, hint: String? = null, fix: () -> Unit) {
        info(if (done) "✅" else "⬜", title).contentDescription = (if (done) "Fait : " else "À faire : ") + title
        if (done) return
        if (hint != null) steps.addView(text(hint, 14f).apply { setPadding(dp(36), 0, 0, dp(4)) })
        steps.addView(Button(this).apply { text = button; setOnClickListener { fix() } })
    }

    private fun info(icon: String, msg: String) =
        text("$icon  $msg", 17f).apply { setPadding(0, dp(12), 0, dp(4)) }.also(steps::addView)

    private fun section(title: String) =
        steps.addView(text(title, 20f, bold = true).apply { setPadding(0, dp(28), 0, dp(4)) })

    private fun text(s: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
