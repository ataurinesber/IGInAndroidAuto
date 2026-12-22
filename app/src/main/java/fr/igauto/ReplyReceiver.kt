package fr.igauto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.RemoteInput

/** Reçoit « Répondre » (texte dicté) et « Marquer comme lu » depuis Android Auto. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val key = intent.getStringExtra(Bridge.EXTRA_KEY) ?: return
        val shown = intent.getIntArrayExtra(Bridge.EXTRA_SHOWN)?.toList().orEmpty()
        if (intent.action == Bridge.ACTION_READ) return Bridge.markRead(ctx, key, shown)
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Bridge.KEY_TEXT)?.toString()
        if (text == null) {
            Log.i("IgAuto", "texte RemoteInput absent")
            return
        }
        // Android avait tué l'appli : le service de notifications revient en une ou deux secondes, et lui seul retrouve le bouton « Répondre » d'Instagram.
        val pending = goAsync()
        val handler = Handler(Looper.getMainLooper())
        val end = SystemClock.elapsedRealtime() + 8_000
        handler.post(object : Runnable {
            override fun run() {
                if (IgListener.instance == null && SystemClock.elapsedRealtime() < end) {
                    handler.postDelayed(this, 200)
                    return
                }
                Bridge.reply(ctx, key, text, shown, fromCar = true)
                pending.finish()
            }
        })
    }
}
