package fr.igauto

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput

/** Reçoit « Répondre » (texte dicté) et « Marquer comme lu » depuis Android Auto. */
class ReplyReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val key = intent.getStringExtra(Bridge.EXTRA_KEY) ?: return
        if (intent.action == Bridge.ACTION_READ) return Bridge.markRead(ctx, key)
        val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Bridge.KEY_TEXT)?.toString() ?: return
        Bridge.reply(ctx, key, text)
    }
}
