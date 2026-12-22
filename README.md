# IGInAndroidAuto

🇬🇧 [English version](README.en.md)

Pour lire et répondre aux messages Instagram en voiture : IGInAndroidAuto fait apparaître tes messages privés Instagram dans Android Auto, comme ceux de WhatsApp. L'Assistant Google te les lit et tu réponds à la voix. Sur le téléphone, l'appli liste les conversations reçues et te laisse dicter un message.

<img src="docs/android-auto.png" width="420" alt="Les conversations Instagram dans Android Auto, avec pour chacune un bouton Lire tout haut, une réponse proposée et un bouton de réponses rapides">

Site : https://ataurinesber.github.io/IGInAndroidAuto/

> Projet personnel non officiel, sans lien avec Instagram ni Meta.

## Télécharger

Prends `IGInAndroidAuto.apk` dans la [dernière release](../../releases/latest).

## Installation

1. Installe l'APK : ouvre-le sur le téléphone, ou lance `adb install IGInAndroidAuto.apk` depuis un PC.
2. Ouvre IGInAndroidAuto et suis la liste « À faire une fois », chaque étape a son bouton :
   - autorise les notifications ;
   - active l'accès aux notifications pour IGInAndroidAuto. Si l'option est grisée (Android 13 et plus) : « Ouvrir les infos de l'appli » → ⋮ → « Autoriser les paramètres restreints » ;
   - autorise l'appli à rester active en arrière-plan, pour que le téléphone ne la ferme pas pendant le trajet. Sur un Samsung, ajoute-la aussi dans Paramètres → Batterie → Limites d'utilisation en arrière-plan → « Applications jamais en veille ».
3. Dans Android Auto : Paramètres développeur → coche « Sources inconnues ». (Pour afficher ces paramètres : touche 10 fois « Version » en bas des paramètres d'Android Auto.)
4. Pour vérifier, branche le téléphone à la voiture et touche « Envoyer un message de test à la voiture ». La voiture doit sonner et te proposer de le lire. Tu peux y répondre pour essayer la dictée.

## Utilisation

- **En voiture** : un nouveau message sonne et s'affiche dans Android Auto. L'Assistant le lit, et tu réponds à la voix.
- **L'icône IGInAndroidAuto dans la voiture** ouvre la liste des conversations : tu peux écouter, répondre ou envoyer une réponse rapide (« J'arrive ! », 👍…). Les réactions à tes messages s'y affichent aussi, sans sonner.
- **Sur le téléphone** : touche une conversation, dicte ton message, vérifie le texte puis appuie sur « Envoyer ». La cloche d'un groupe le rend silencieux en voiture, et tu peux changer les réponses rapides dans les réglages.
- **Hors voiture**, IGInAndroidAuto n'affiche rien, pour éviter les notifications en double avec Instagram.

## Comment ça marche

IGInAndroidAuto lit les notifications de messages privés d'Instagram (`NotificationListenerService`), les republie au format messagerie qu'Android Auto comprend (`MessagingStyle` avec les actions Répondre et Marquer comme lu), puis renvoie ta réponse dictée au bouton « Répondre » de la notification Instagram d'origine. L'appli n'a pas accès à Internet : elle n'envoie rien elle-même, ta réponse part par Instagram.

## Limites

- Impossible d'écouter les messages vocaux ou de voir les photos : Instagram ne les met pas dans ses notifications.
- L'appli ne connaît que les conversations qui ont reçu un message depuis son démarrage. Si Android la ferme, elle retrouve celles dont la notification Instagram est encore affichée. Les autres reviennent à leur prochain message.
- On ne peut pas répondre à une réaction (« A réagi 🖤 à votre message »), ni à une notification Instagram sans bouton « Répondre ».
- Écouter un message en voiture ne le marque pas comme lu dans Instagram.

## Compiler

Il faut un JDK 17 ou plus récent et le SDK Android (plateforme 35).

```sh
./gradlew assembleDebug testDebugUnitTest
```

L'APK est dans `app/build/outputs/apk/debug/app-debug.apk`.

Pour tester sans voiture, `sim/` contient un faux Instagram et une fausse voiture. Avec un émulateur Android (image sans Google Play) :

```sh
./gradlew :app:assembleRelease :sim:assembleEmulateurDebug
python3 sim/jouer.py --installer sim/scenarios/*.txt
```
