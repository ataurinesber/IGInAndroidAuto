package fr.igauto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import android.util.Log

/** Reçoit « Répondre » (texte dicté) et « Marquer comme lu » depuis Android Auto. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val key = intent.getStringExtra(Bridge.EXTRA_KEY) ?: return
        if (intent.action == Bridge.ACTION_READ) return Bridge.markRead(ctx, key)
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Bridge.KEY_TEXT)?.toString()
        if (text == null) {
            Log.i("IgAuto", "texte RemoteInput absent")
            return
        }
        Bridge.reply(ctx, key, text, fromCar = true)
    }
}
