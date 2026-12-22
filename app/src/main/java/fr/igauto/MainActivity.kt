package fr.igauto

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationManagerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.text.DateFormat

/** Écran unique : les étapes à faire une fois, les conversations, l'état et les réglages. */
class MainActivity : Activity() {
    private lateinit var steps: LinearLayout
    private var pendingKey: String? = null
    private val requestSpeech = 41
    private val listener: () -> Unit = { render() }

    override fun onStart() { super.onStart(); Bridge.addListener(listener) }
    override fun onStop() { Bridge.removeListener(listener); super.onStop() }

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
            setPadding(dp(24), dp(24), dp(24), dp(24))
            addView(text("IGInAndroidAuto", 28f, bold = true))
            addView(text(getString(R.string.subtitle), 16f))
            addView(steps)
        }
        val scroll = ScrollView(this).apply { addView(root) }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        val listening = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        if (listening && IgListener.instance == null) runCatching { NotificationListenerService.requestRebind(ComponentName(this, IgListener::class.java)) }
        render()
    }

    override fun onRequestPermissionsResult(code: Int, perms: Array<String>, results: IntArray) {
        // Refusé deux fois : Android n'affiche plus la demande, il ne reste que les réglages.
        if (results.firstOrNull() == PackageManager.PERMISSION_DENIED && !shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS))
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        render()
    }

    private fun render() {
        steps.removeAllViews()
        val canNotify = canNotify()
        val listening = NotificationManagerCompat.getEnabledListenerPackages(this).contains(packageName)
        val awake = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        val ready = canNotify && listening && awake
        if (!ready) renderSetup(canNotify, listening, awake)
        renderConversations()
        renderStatus()
        renderSettings()
        if (ready) renderSetup(canNotify, listening, awake)
    }

    private fun canNotify() = NotificationManagerCompat.from(this).areNotificationsEnabled()

    private fun askToNotify() = requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)

    private fun renderSetup(canNotify: Boolean, listening: Boolean, awake: Boolean) {
        val me = Uri.fromParts("package", packageName, null)
        section(if (canNotify && listening && awake) R.string.setup_done else R.string.setup)
        step(canNotify, R.string.step_notify)
        if (!canNotify) button(R.string.allow, ::askToNotify)
        step(listening, R.string.step_listen)
        if (!listening) {
            button(R.string.open_settings, ::openListenerSettings)
            steps.addView(text(getString(R.string.step_listen_hint), 14f))
            button(R.string.open_app_info) { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, me)) }
        }
        step(awake, R.string.step_battery)
        if (!awake) button(R.string.allow) { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, me)) }
        info("ℹ️", R.string.step_unknown_sources)
        val carSettings = Intent("com.google.android.projection.gearhead.SETTINGS")
        if (carSettings.resolveActivity(packageManager) != null) button(R.string.open_car_settings) { startActivity(carSettings) }
    }

    /** Directement la page de l'appli quand Android le permet, sinon la liste de toutes les applis. */
    private fun openListenerSettings() {
        val list = Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        if (Build.VERSION.SDK_INT < 30) return startActivity(list)
        val page = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
            .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, IgListener::class.java).flattenToString())
        try { startActivity(page) } catch (e: ActivityNotFoundException) { startActivity(list) }
    }

    private fun renderConversations() {
        section(R.string.conversations)
        val conversations = Bridge.snapshots()
        val bells = !Bridge.allMuted(this) && conversations.any { it.isGroup }
        steps.addView(text(getString(if (conversations.isEmpty()) R.string.conversations_empty else R.string.conversations_hint), 14f))
        if (bells) steps.addView(text(getString(R.string.bell_hint), 14f))
        conversations.forEach { c ->
            val last = c.msgs.last()
            val preview = if (last.sender == c.title) last.text else getString(R.string.says, last.sender ?: getString(R.string.me), last.text)
            val time = DateUtils.formatSameDayTime(last.time, System.currentTimeMillis(), DateFormat.SHORT, DateFormat.SHORT)
            val unread = unreadForCar(c.msgs, c.read).isNotEmpty()
            val line = LinearLayout(this).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
                contentDescription = "${c.title}. ${if (unread) getString(R.string.unread, preview) else preview}. $time"
                clickable { startVoiceReply(c.key, c.title) }
            }
            c.picture?.let { bitmap ->
                line.addView(ImageView(this).apply {
                    setImageBitmap(bitmap)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    clipToOutline = true
                    background = GradientDrawable().apply { shape = GradientDrawable.OVAL }
                }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
            }
            val details = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            details.addView(text(c.title, 17f, bold = true).oneLine())
            details.addView(text(preview, 15f, bold = unread).oneLine())
            line.addView(details, LinearLayout.LayoutParams(0, -2, 1f))
            line.addView(text(if (unread) "● $time" else "$time", 13f).apply { setPadding(dp(8), 0, 0, 0) })
            if (c.isGroup && bells) line.addView(bell(c))
            steps.addView(line)
        }
    }

    /** Pour qu'un groupe bavard reste silencieux en voiture, sans toucher aux autres. */
    private fun bell(c: ConvSnapshot): View {
        val muted = Bridge.isMuted(this, c.key)
        return text(if (muted) "🔕" else "🔔", 20f).apply {
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            contentDescription = getString(if (muted) R.string.group_silent else R.string.group_rings, c.title)
            clickable {
                Bridge.setMuted(this@MainActivity, c.key, !muted)
                render()
            }
        }
    }

    private fun renderStatus() {
        section(R.string.status)
        val running = IgListener.instance != null
        info(if (running) "✅" else "⏳", if (running) R.string.service_on else R.string.service_off)
        val inCar = Bridge.inCar(this)
        info(if (inCar) "🚗" else "📱", if (inCar) R.string.in_car else R.string.not_in_car)
        when (Bridge.lastIgHadReply) {
            null -> info("⏳", R.string.reply_unknown)
            true -> info("✅", R.string.reply_yes)
            false -> info("❌", R.string.reply_no)
        }
        button(R.string.send_test) {
            if (!Bridge.inCar(this)) toast(getString(R.string.test_needs_car))
            else if (!canNotify()) askToNotify()
            else {
                Bridge.sendTest(this)
                toast(getString(R.string.test_sent))
            }
        }
    }

    private fun renderSettings() {
        section(R.string.settings)
        steps.addView(Switch(this).apply {
            text = getString(R.string.mute_groups)
            isChecked = Bridge.allMuted(context)
            minHeight = dp(48)
            setOnCheckedChangeListener { _, checked -> Bridge.muteAll(context, checked) }
        })
        button(R.string.edit_quick_replies, ::editQuickReplies)
    }

    private fun editQuickReplies() {
        val field = EditText(this).apply {
            setText(Bridge.quickReplies(context).joinToString("\n"))
            gravity = Gravity.TOP
            minLines = 6
        }
        AlertDialog.Builder(this).setTitle(R.string.edit_quick_replies).setMessage(R.string.edit_quick_replies_hint)
            .setView(FrameLayout(this).apply { setPadding(dp(20), 0, dp(20), 0); addView(field) })
            .setPositiveButton(R.string.save) { _, _ -> Bridge.setQuickReplies(this, field.text.toString()) }
            .setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun startVoiceReply(key: String, title: String) {
        val c = Bridge.snapshots().firstOrNull { it.key == key } ?: return
        if (!c.hasReplyAction) return toast(getString(R.string.cannot_reply))
        pendingKey = key
        val intent = Intent("android.speech.action.RECOGNIZE_SPEECH").apply {
            putExtra("android.speech.extra.LANGUAGE_MODEL", "free_form")
            putExtra("android.speech.extra.PROMPT", getString(R.string.dictate, title))
        }
        try { startActivityForResult(intent, requestSpeech) }
        catch (e: ActivityNotFoundException) {
            pendingKey = null
            toast(getString(R.string.no_dictation))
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
        val c = Bridge.snapshots().firstOrNull { it.key == key } ?: return
        AlertDialog.Builder(this).setTitle(getString(R.string.send_to, c.title)).setMessage(spoken)
            .setPositiveButton(R.string.send) { _, _ ->
                val sent = Bridge.reply(this, key, spoken, c.shown(), fromCar = false)
                toast(getString(if (sent) R.string.message_sent else R.string.send_failed))
            }.setNegativeButton(android.R.string.cancel, null).show()
    }

    private fun toast(message: String) = Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private fun step(done: Boolean, title: Int) {
        info(if (done) "✅" else "⬜", title).contentDescription = getString(if (done) R.string.done else R.string.todo, getString(title))
    }

    private fun button(label: Int, action: () -> Unit) =
        steps.addView(Button(this).apply { setText(label); setOnClickListener { action() } })

    private fun info(icon: String, message: Int) =
        text("$icon  ${getString(message)}", 17f).apply { setPadding(0, dp(12), 0, dp(4)) }.also(steps::addView)

    private fun section(title: Int) =
        steps.addView(text(getString(title), 20f, bold = true).apply {
            setPadding(0, dp(28), 0, dp(4))
            ViewCompat.setAccessibilityHeading(this, true)
        })

    private fun text(s: String, size: Float, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun TextView.oneLine() = apply { maxLines = 1; ellipsize = TextUtils.TruncateAt.END }

    private fun View.clickable(action: () -> Unit) {
        isFocusable = true
        foreground = obtainStyledAttributes(intArrayOf(android.R.attr.selectableItemBackground)).let { a -> a.getDrawable(0).also { a.recycle() } } // TypedArray.use exige l'API 31
        setOnClickListener { action() }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
}
