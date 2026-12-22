#!/usr/bin/env python3
"""Joue des scénarios en français sur l'appli, face à un faux Instagram et une fausse voiture.

Une action par ligne, lignes vides et « # commentaire » ignorées.

voiture branchée                        voiture débranchée
voiture branchée sans signal            la voiture est là mais l'appli n'a pas reçu l'annonce
insta Léa: Salut !                      Léa m'écrit
insta Tom dans Vacances: On part ?      Tom écrit dans le groupe Vacances
insta Léa envoie photo                  aussi : vocal, vidéo, et « dans <Groupe> »
insta Léa réagit ❤️                     réaction à un de mes messages (et « dans <Groupe> »)
insta moi à Léa: J'arrive               message que j'envoie depuis le téléphone ou le PC
insta Léa lu ailleurs                   j'ouvre la conversation sur le téléphone
insta Léa reposte                       Instagram retire puis remet la même notification
insta Léa bouton mort                   le bouton Répondre d'Instagram ne marche plus
insta appel de Léa                      insta j'aime de Léa
insta écho compte|nul|annule|rien       ce que fait Instagram après ma réponse (compte par défaut)
insta sans style                        les messages suivants arrivent dans un format appauvri
écouter Léa                             je touche la carte : « marquer comme lu », puis lecture
écouter longuement Léa                  la lecture dure 3 secondes, et « lu » n'arrive qu'à la fin
répondre Léa: Oui                       je dicte une réponse
écran ouvre | écran retour | écran ferme
écran strict                            la voiture compte les étapes (5 au plus) et coupe la liste à 6 lignes
écran appuie Léa                        bouton de la ligne
écran écoute Léa                        écran répond Léa: Oui
tuer l'appli                            Android tue l'appli
attendre 2                              secondes
vérifier entendu [N fois] "Salut"       vérifier jamais entendu "Salut"
vérifier envoyé [N fois] Léa: "Oui"     vérifier rien envoyé
vérifier carte Léa                      vérifier pas de carte Léa        vérifier aucune carte
vérifier N alertes                      nombre de fois où la voiture a sonné
vérifier écran "Léa"                    vérifier pas écran "Léa"         dernier écran affiché
vérifier vu "…"                         vérifier jamais vu "…"           n'importe où dans le journal
"""
import argparse
import base64
import json
import os
import re
import subprocess
import sys
import threading
import time

ADB = os.path.join(os.environ.get('ANDROID_HOME') or os.path.expanduser('~/Android/Sdk'), 'platform-tools/adb')
RACINE = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
ECOUTEUR = 'fr.igauto.IgListener'
# Secondes : Instagram republie ma réponse après 0,3 s, l'appli republie ses cartes quand la voiture se branche.
MINIMUM = {'repondre': 1.5, 'ecran_repond': 1.5, 'voiture': 1.2}
# Simples réglages du faux Instagram : aucune réaction à attendre.
REGLAGES = {'echo', 'sans_style', 'ecran_regles'}
MIMES = {'photo': 'image/jpeg', 'vocal': 'audio/mp4', 'vidéo': 'video/mp4'}


# --- Grammaire : (expression régulière, ordre JSON). Les formes particulières avant « insta <Personne>: … ».

def sans_vide(**champs):
    return {cle: valeur for cle, valeur in champs.items() if valeur is not None}


NOM = r'([^:]+?)'
ORDRES = [
    (r'voiture (dé)?branchée( sans signal)?', lambda d, s: {'o': 'voiture', 'branchee': not d, 'signal': not s}),
    (rf'insta moi à {NOM}\s*: (.+)', lambda c, t: {'o': 'msg', 'moi': True, 'conv': c, 'texte': t}),
    (rf'insta appel de {NOM}', lambda p: {'o': 'appel', 'de': p}),
    (rf"insta j['’]aime de {NOM}", lambda p: {'o': 'jaime', 'de': p}),
    (r'insta écho (compte|nul|annule|rien)', lambda m: {'o': 'echo', 'mode': m.lower()}),
    (r'insta sans style', lambda: {'o': 'sans_style'}),
    (rf'insta {NOM} lu ailleurs', lambda c: {'o': 'lu_ailleurs', 'conv': c}),
    (rf'insta {NOM} reposte', lambda c: {'o': 'reposte', 'conv': c}),
    (rf'insta {NOM} bouton mort', lambda c: {'o': 'bouton_mort', 'conv': c}),
    (rf'insta {NOM} envoie (photo|vocal|vidéo)(?: dans {NOM})?',
     lambda p, m, g: sans_vide(o='msg', de=p, mime=MIMES[m.lower()], groupe=g)),
    (rf'insta {NOM} réagit (\S+)(?: dans {NOM})?', lambda p, e, g: sans_vide(o='reaction', de=p, emoji=e, groupe=g)),
    (rf'insta {NOM} dans {NOM}\s*: (.+)', lambda p, g, t: {'o': 'msg', 'de': p, 'groupe': g, 'texte': t}),
    (rf'insta {NOM}\s*: (.+)', lambda p, t: {'o': 'msg', 'de': p, 'texte': t}),
    (rf'écouter longuement {NOM}', lambda c: {'o': 'ecouter', 'conv': c, 'longuement': True}),
    (rf'écouter {NOM}', lambda c: {'o': 'ecouter', 'conv': c}),
    (rf'répondre {NOM}\s*: (.+)', lambda c, t: {'o': 'repondre', 'conv': c, 'texte': t}),
    (r'écran (ouvre|retour|ferme)', lambda a: {'o': 'ecran_' + a.lower()}),
    (r'écran strict', lambda: {'o': 'ecran_regles', 'compte': True}),
    (r'écran appuie (.+)', lambda t: {'o': 'ecran_appuie', 'titre': t}),
    (rf'écran écoute {NOM}', lambda c: {'o': 'ecran_ecoute', 'conv': c}),
    (rf'écran répond {NOM}\s*: (.+)', lambda c, t: {'o': 'ecran_repond', 'conv': c, 'texte': t}),
]


def chercher(regles, ligne):
    """Première règle qui correspond à toute la ligne : (fonction, groupes), sinon None."""
    for motif, fonction in regles:
        trouve = re.fullmatch(motif, ligne, re.IGNORECASE)
        if trouve:
            return fonction, trouve.groups()
    return None


def ordre(ligne):
    trouve = chercher(ORDRES, ligne)
    return trouve and trouve[0](*trouve[1])


# --- Ce que dit le journal du simulateur

def entendus(sim, texte):
    return sum(1 for ligne in sim if ligne.startswith('🔊') and texte in ligne)


def envoyes(sim):
    return [trouve.groups() for ligne in sim if (trouve := re.fullmatch(r'📤 INSTAGRAM ENVOIE \[(.*?)\] « (.*) »', ligne))]


def alertes(sim):
    return sum(1 for ligne in sim if ligne.startswith('🔔'))


def cartes(sim):
    actives = set()
    for ligne in sim:
        titre = re.search(r'\[(.*?)\]', ligne)
        if ligne.startswith(('🔔', '🔕')):
            actives.add(titre[1])
        elif ligne.startswith('🗑️'):
            actives.discard(titre[1])
        elif ligne == '🚗 voiture débranchée':
            actives.clear()
    return actives


def ecran(sim):
    lignes = [ligne for ligne in sim if ligne.startswith('🖥️')]
    debuts = [i for i, ligne in enumerate(lignes) if not ligne.startswith('🖥️   ')]
    return '\n'.join(lignes[debuts[-1]:]) if debuts else ''


def compte(voulu, reel):
    return (reel >= 1 if voulu is None else reel == int(voulu)), reel


# (expression régulière, fonction(sim, groupes…) → (réussi, ce qui a été constaté))
VERIFICATIONS = [
    (r'entendu(?: (\d+) fois)? "(.+)"', lambda sim, n, t: compte(n, entendus(sim, t))),
    (r'jamais entendu "(.+)"', lambda sim, t: compte(0, entendus(sim, t))),
    (r'rien envoyé', lambda sim: (not envoyes(sim), envoyes(sim))),
    (rf'envoyé(?: (\d+) fois)? {NOM}\s*: "(.+)"', lambda sim, n, c, t: compte(n, envoyes(sim).count((c, t)))),
    (r'pas de carte (.+)', lambda sim, c: (c not in cartes(sim), sorted(cartes(sim)))),
    (r'aucune carte', lambda sim: (not cartes(sim), sorted(cartes(sim)))),
    (r'carte (.+)', lambda sim, c: (c in cartes(sim), sorted(cartes(sim)))),
    (r'(\d+) alertes?', lambda sim, n: compte(n, alertes(sim))),
    (r'pas écran "(.+)"', lambda sim, t: (t not in ecran(sim), 'présent')),
    (r'écran "(.+)"', lambda sim, t: (t in ecran(sim), 'absent')),
    (r'jamais vu "(.+)"', lambda sim, t: compte(0, sum(t in ligne for ligne in sim))),
    (r'vu "(.+)"', lambda sim, t: compte(None, sum(t in ligne for ligne in sim))),
]


def verifier(sim, ligne):
    """(réussi, constaté), ou None si la vérification n'existe pas."""
    trouve = chercher(VERIFICATIONS, ligne)
    return trouve and trouve[0](sim, *trouve[1])


# --- Téléphone

class Telephone:
    def __init__(self, serie, reel):
        self.serie, self.reel = serie, reel
        self.sim = 'fr.igauto.sim' if reel else 'com.instagram.android'
        self.appli = 'fr.igauto.essai' if reel else 'fr.igauto'
        self.journal = []        # (étiquette, message)
        self.derniere = 0.0
        self.fin_de_lecture = 0.0

    def adb(self, *arguments):
        return subprocess.run([ADB, '-s', self.serie, *arguments], text=True, stdout=subprocess.PIPE, stderr=subprocess.STDOUT).stdout

    def shell(self, commande):
        return self.adb('shell', commande)

    def ordre(self, contenu):
        code = base64.b64encode(json.dumps(contenu).encode()).decode()
        self.shell(f'am broadcast --include-stopped-packages -n {self.sim}/fr.igauto.sim.Ordre --es j {code}')

    def ecouter_le_journal(self):
        self.logcat = subprocess.Popen(
            [ADB, '-s', self.serie, 'logcat', '-v', 'epoch', '-T', '1', 'SIM:I', 'IgAuto:D', 'AndroidRuntime:E', '*:S'],
            text=True, errors='replace', stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)

        def lire():
            for ligne in self.logcat.stdout:
                trouve = re.match(r'\s*\d+\.\d+\s+\d+\s+\d+ \w (\S+)\s*: (.*)', ligne)
                if trouve:
                    self.journal.append(trouve.groups())
                    self.derniere = time.monotonic()

        threading.Thread(target=lire, daemon=True).start()

    def attendre_la_reaction(self, minimum=0.0):
        """Jusqu'à 0,4 s sans rien de neuf dans le journal, ou 1,5 s si rien ne se passe (une notification met jusqu'à 1 s à arriver)."""
        debut, vu = time.monotonic(), len(self.journal)
        while time.monotonic() - debut < 6:
            time.sleep(0.05)
            ecoule = time.monotonic() - debut
            if ecoule > minimum and time.monotonic() - self.derniere > 0.4 and (len(self.journal) > vu or ecoule > 1.5):
                return

    def installer(self):
        if not self.reel:
            self.adb('root')
            self.adb('wait-for-device')
        flavor, version = ('telephone', 'essai') if self.reel else ('emulateur', 'release')
        for apk in (f'sim/build/outputs/apk/{flavor}/debug/sim-{flavor}-debug.apk', f'app/build/outputs/apk/{version}/app-{version}.apk'):
            resultat = self.adb('install', '-r', '-g', os.path.join(RACINE, apk))
            if 'Success' not in resultat:
                sys.exit(f'installation ratée : {apk}\n{resultat}')
        self.shell(f'cmd notification allow_listener {self.appli}/{ECOUTEUR}')
        if not self.reel:
            self.shell(f'cmd locale set-app-locales {self.appli} --locales fr-FR')
            self.shell('cmd notification allow_listener com.instagram.android/fr.igauto.sim.Oreille')
            # La vraie voiture est une appli système : elle voit les notifications qu'Android 15+ masque aux autres.
            self.shell('appops set com.instagram.android RECEIVE_SENSITIVE_NOTIFICATIONS allow')

    def preparer(self):
        self.ordre({'o': 'raz'})
        if self.reel:
            return
        self.shell(f'cmd notification disallow_listener {self.appli}/{ECOUTEUR}; am force-stop {self.appli}; '
                   f'rm -f /data/data/{self.appli}/shared_prefs/igauto.xml; '  # réglages et messages déjà lus de la situation précédente
                   f'cmd notification allow_listener {self.appli}/{ECOUTEUR}; '
                   f'for i in $(seq 50); do dumpsys notification | grep -qF "{ECOUTEUR}}} (user 0): android.service" && break; sleep 0.1; done')
        time.sleep(0.4)


def plantages(journal, appli):
    """« exception à fichier:ligne » pour chaque arrêt brutal de l'appli."""
    blocs = '\n'.join(message for etiquette, message in journal if etiquette == 'AndroidRuntime').split('FATAL EXCEPTION')[1:]
    for bloc in blocs:
        if f'Process: {appli},' in bloc:
            lignes = bloc.split('\n')
            endroit = next((ligne.strip() for ligne in lignes if 'at fr.igauto' in ligne), '')
            yield f'💥 L\'APPLI PLANTE : {lignes[2]} {endroit}'


# --- Scénario

def jouer(tel, chemin, bavard):
    """Joue un scénario : (transcription, nombre de problèmes)."""
    transcription, problemes = [], 0

    def ecrire(ligne):
        transcription.append(ligne)
        print(ligne, flush=True)

    tel.preparer()
    debut = vu = len(tel.journal)
    ecrire(f'═══ {os.path.basename(chemin)}')
    with open(chemin, encoding='utf8') as fichier:
        lignes = fichier.read().splitlines()
    for numero, ligne in enumerate(lignes, 1):
        ligne = ligne.strip()
        if not ligne or ligne.startswith('#'):
            if ligne:
                ecrire(ligne)
            continue
        if ligne.lower().startswith('vérifier '):
            sim = [message for etiquette, message in tel.journal[debut:] if etiquette == 'SIM']
            resultat = verifier(sim, ligne[len('vérifier '):])
            if resultat:
                ecrire(f'    ✔ {ligne}' if resultat[0] else f'    ✘ {ligne} (constaté : {resultat[1]})')
                problemes += not resultat[0]
                continue
        contenu = ordre(ligne)
        pause = re.fullmatch(r'attendre (\d+(?:[.,]\d+)?)', ligne, re.IGNORECASE)
        mort = re.fullmatch(r"tuer l['’]appli", ligne, re.IGNORECASE)
        permis = pause or (contenu and ligne.lower().startswith('insta ')) if tel.reel else pause or contenu or mort
        if not permis:
            ecrire(f'✘ ligne {numero} incomprise : {ligne}')
            problemes += 1
            break
        ecrire(f'▶ {ligne}')
        if pause:
            time.sleep(float(pause[1].replace(',', '.')))
        elif mort:
            tel.shell(f'kill -9 $(pidof {tel.appli})')
            ecrire('    💀 appli tuée')
        else:
            if contenu['o'] == 'repondre':       # la voiture finit de lire avant d'écouter le conducteur
                time.sleep(max(0, tel.fin_de_lecture - time.monotonic()))
            tel.ordre(contenu)
            if contenu.get('longuement'):
                tel.fin_de_lecture = time.monotonic() + 3.5
            if contenu['o'] not in REGLAGES:
                tel.attendre_la_reaction(MINIMUM.get(contenu['o'], 0))
        nouveau, vu = tel.journal[vu:], len(tel.journal)
        for etiquette, message in nouveau:
            if etiquette == 'SIM' or bavard and etiquette == 'IgAuto':
                ecrire(f'    {message}' if etiquette == 'SIM' else f'    · {message}')
                problemes += message.startswith(('💥', '📱'))
        for plantage in plantages(nouveau, tel.appli):
            ecrire(f'    {plantage}')
            problemes += 1
    ecrire(f'ÉCHEC ({problemes} problèmes)' if problemes else 'RÉUSSI')
    ecrire('')
    return transcription, problemes


def auto_test():
    attendus = {
        'voiture branchée': {'o': 'voiture', 'branchee': True, 'signal': True},
        'Voiture débranchée': {'o': 'voiture', 'branchee': False, 'signal': True},
        'voiture branchée sans signal': {'o': 'voiture', 'branchee': True, 'signal': False},
        'insta Léa: à 18 h : dans le parc ?': {'o': 'msg', 'de': 'Léa', 'texte': 'à 18 h : dans le parc ?'},
        'insta Léa: on va dans Paris: ok': {'o': 'msg', 'de': 'Léa', 'texte': 'on va dans Paris: ok'},
        'insta Tom dans Les Potes: "Salut"': {'o': 'msg', 'de': 'Tom', 'groupe': 'Les Potes', 'texte': '"Salut"'},
        'insta Léa envoie photo': {'o': 'msg', 'de': 'Léa', 'mime': 'image/jpeg'},
        'insta Léa envoie vocal dans Les Potes': {'o': 'msg', 'de': 'Léa', 'mime': 'audio/mp4', 'groupe': 'Les Potes'},
        'insta Léa réagit ❤️': {'o': 'reaction', 'de': 'Léa', 'emoji': '❤️'},
        'insta Léa réagit 😂 dans Les Potes': {'o': 'reaction', 'de': 'Léa', 'emoji': '😂', 'groupe': 'Les Potes'},
        'insta moi à Léa: J’arrive': {'o': 'msg', 'moi': True, 'conv': 'Léa', 'texte': 'J’arrive'},
        'insta Léa lu ailleurs': {'o': 'lu_ailleurs', 'conv': 'Léa'},
        'insta Léa reposte': {'o': 'reposte', 'conv': 'Léa'},
        'insta Léa bouton mort': {'o': 'bouton_mort', 'conv': 'Léa'},
        'insta appel de Léa': {'o': 'appel', 'de': 'Léa'},
        'insta j’aime de Léa': {'o': 'jaime', 'de': 'Léa'},
        'insta écho annule': {'o': 'echo', 'mode': 'annule'},
        'insta sans style': {'o': 'sans_style'},
        'écouter Les Potes': {'o': 'ecouter', 'conv': 'Les Potes'},
        'écouter longuement Léa': {'o': 'ecouter', 'conv': 'Léa', 'longuement': True},
        'répondre Léa: Oui: 20 h': {'o': 'repondre', 'conv': 'Léa', 'texte': 'Oui: 20 h'},
        'écran ouvre': {'o': 'ecran_ouvre'},
        'écran retour': {'o': 'ecran_retour'},
        'écran ferme': {'o': 'ecran_ferme'},
        'écran strict': {'o': 'ecran_regles', 'compte': True},
        "écran appuie J'arrive !": {'o': 'ecran_appuie', 'titre': "J'arrive !"},
        'écran écoute Léa': {'o': 'ecran_ecoute', 'conv': 'Léa'},
        'écran répond Léa: Oui': {'o': 'ecran_repond', 'conv': 'Léa', 'texte': 'Oui'},
        'insta': None, 'écran danse': None, 'répondre Léa': None,
    }
    for ligne, attendu in attendus.items():
        assert ordre(ligne) == attendu, (ligne, ordre(ligne))
    sim = ['🚗 voiture branchée', '🔔 VOITURE ALERTE [Léa] « Léa : Salut »', '🔕 VOITURE silencieux [Tom] « Tom : Yo »',
           '🔊 VOITURE LIT [Léa] « Léa : Salut »', '✅ VOITURE marque lu [Léa]', '🗑️ carte retirée [Léa]',
           '📤 INSTAGRAM ENVOIE [Léa] « Oui »', '🖥️ ÉCRAN « Ancien » (étape 1/5)', '🖥️   • Zoé', '🖥️ ÉCRAN « Liste » (étape 2/5)', '🖥️   • Tom']
    vrais = ['entendu "Salut"', 'entendu 1 fois "Salut"', 'jamais entendu "Oui"', 'envoyé Léa: "Oui"', 'envoyé 1 fois Léa: "Oui"',
             'carte Tom', 'pas de carte Léa', '1 alertes', 'écran "Tom"', 'pas écran "Zoé"', 'vu "Yo"', 'jamais vu "Max"']
    faux = ['entendu "Oui"', 'entendu 2 fois "Salut"', 'jamais entendu "Salut"', 'envoyé Tom: "Oui"', 'envoyé 2 fois Léa: "Oui"', 'rien envoyé',
            'carte Léa', 'pas de carte Tom', 'aucune carte', '2 alertes', 'écran "Zoé"', 'pas écran "Tom"', 'vu "Max"', 'jamais vu "Yo"']
    for v in vrais:
        assert verifier(sim, v)[0], v
    for v in faux:
        assert not verifier(sim, v)[0], v
    assert verifier([], 'rien envoyé')[0] and verifier([], 'aucune carte')[0] and verifier(sim, 'la météo') is None
    assert verifier(sim + ['🚗 voiture débranchée'], 'aucune carte')[0]
    trace = [('AndroidRuntime', m) for m in ('FATAL EXCEPTION: main', 'Process: fr.igauto, PID: 42', 'java.lang.Boum: x', '\tat a.b(C.java:1)', '\tat fr.igauto.X.y(X.kt:7)')]
    assert list(plantages(trace, 'fr.igauto')) == ["💥 L'APPLI PLANTE : java.lang.Boum: x at fr.igauto.X.y(X.kt:7)"]
    assert not list(plantages(trace, 'fr.igauto.essai'))
    print(f'auto-test réussi : {len(attendus)} lignes de scénario, {len(vrais) + len(faux) + 4} vérifications')


def main():
    options = argparse.ArgumentParser(description='Joue des scénarios sur l\'appli, face à un faux Instagram et une fausse voiture.')
    options.add_argument('fichiers', nargs='*')
    options.add_argument('--serie', default='emulator-5554')
    options.add_argument('--installer', action='store_true', help='installe les deux applis avant de jouer')
    options.add_argument('--telephone', action='store_true', help='vrai téléphone : seulement les lignes « insta … » et « attendre … »')
    options.add_argument('--sortie', help='dossier où ranger les transcriptions')
    options.add_argument('-v', action='store_true', help='montre aussi le journal de l\'appli')
    options.add_argument('--aide-scenarios', action='store_true', help='liste des actions et vérifications')
    options.add_argument('--auto-test', action='store_true', help='vérifie ce script, sans téléphone')
    choix = options.parse_args()
    if choix.aide_scenarios:
        return print(__doc__)
    if choix.auto_test:
        return auto_test()
    tel = Telephone(choix.serie, choix.telephone)
    if choix.installer:
        tel.installer()
    if not choix.fichiers:
        return None
    tel.ecouter_le_journal()
    bilan = []
    try:
        for chemin in choix.fichiers:
            transcription, problemes = jouer(tel, chemin, choix.v)
            bilan.append((problemes, os.path.basename(chemin)))
            if choix.sortie:
                os.makedirs(choix.sortie, exist_ok=True)
                with open(os.path.join(choix.sortie, os.path.basename(chemin)), 'w', encoding='utf8') as fichier:
                    fichier.write('\n'.join(transcription) + '\n')
    finally:
        tel.logcat.terminate()
    for problemes, nom in bilan:
        print(f'{"✘" if problemes else "✔"} {nom}' + (f' ({problemes})' if problemes else ''))
    return 1 if any(problemes for problemes, _ in bilan) else 0


if __name__ == '__main__':
    sys.exit(main())
