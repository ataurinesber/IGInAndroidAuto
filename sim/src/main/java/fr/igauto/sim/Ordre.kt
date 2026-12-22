package fr.igauto.sim

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.Locale

/** Journal lu par jouer.py : une ligne par fait. */
fun dire(s: String) {
    Log.i("SIM", s.replace("\n", " ⏎ "))
}

/** Écran vide, ouvert quand on touche une notification du faux Instagram. */
class Accueil : Activity()

/** Écrit une phrase dite par le téléphone dans voix.wav : de quoi parler au micro de la voiture de Google. */
fun enregistrerLaVoix(c: Context, texte: String) {
    lateinit var voix: TextToSpeech
    voix = TextToSpeech(c) {
        voix.language = Locale.FRANCE
        voix.synthesizeToFile(texte, null, File(c.getExternalFilesDir(null), "voix.wav"), "voix")
    }
}

/** Reçoit un ordre de jouer.py (JSON en base64) et le confie au faux Instagram, à la fausse voiture ou à son écran. */
class Ordre : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val c = context.applicationContext
        val j = JSONObject(String(Base64.decode(intent.getStringExtra("j"), Base64.DEFAULT)))
        val conv = j.optString("conv")
        val texte = j.optString("texte")
        when (val o = j.getString("o")) {
            "raz" -> {
                FauxEcran.fermer(c)
                FausseVoiture.raz(c)
                FauxInstagram.raz(c)
                dire("🧹 remise à zéro")
            }
            "voix" -> enregistrerLaVoix(c, texte)
            "voiture" -> FausseVoiture.brancher(c, j.getBoolean("branchee"), j.getBoolean("signal"))
            "ecouter" -> FausseVoiture.ecouter(conv, j.optBoolean("longuement"))
            "repondre" -> FausseVoiture.repondre(c, conv, texte)
            "ecran_ouvre" -> FauxEcran.ouvrir(c)
            "ecran_retour" -> FauxEcran.retour()
            "ecran_ferme" -> FauxEcran.fermer(c)
            "ecran_regles" -> FauxEcran.compte = j.getBoolean("compte")
            "ecran_appuie" -> FauxEcran.appuyer(j.getString("titre"))
            "ecran_ecoute" -> FauxEcran.ecouter(conv)
            "ecran_repond" -> FauxEcran.repondre(conv, texte)
            else -> FauxInstagram.ordre(c, o, j)
        }
    }
}
