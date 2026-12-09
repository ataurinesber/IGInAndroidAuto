# IGInAndroidAuto

🇬🇧 [English version](README.en.md)

Pour lire et répondre aux messages Instagram en voiture : IGInAndroidAuto fait apparaître tes messages privés Instagram dans Android Auto, comme ceux de WhatsApp. L'Assistant Google te les lit et tu réponds à la voix. Sur le téléphone, l'appli liste les conversations reçues et te laisse dicter un message.

Site : https://ataurinesber.github.io/IGInAndroidAuto/

> Projet personnel non officiel, sans lien avec Instagram ni Meta.

## Télécharger

Prends `IGInAndroidAuto.apk` dans la [dernière release](../../releases/latest).

## Installation

1. Installe l'APK : ouvre-le sur le téléphone, ou lance `adb install IGInAndroidAuto.apk` depuis un PC.
2. Ouvre IGInAndroidAuto et suis la liste « À faire une fois » :
   - autorise les notifications ;
   - active l'accès aux notifications pour IGInAndroidAuto. Si l'option est grisée (Android 13 et plus) : Paramètres → Applis → IGInAndroidAuto → ⋮ → « Autoriser les paramètres restreints » ;
   - batterie : « Ne pas optimiser », pour que le téléphone ne ferme pas l'appli pendant le trajet.
3. Dans Android Auto : Paramètres développeur → coche « Sources inconnues ». (Pour afficher ces paramètres : touche 10 fois « Version » en bas des paramètres d'Android Auto.)

## Utilisation

- **En voiture** : les nouveaux messages s'affichent dans Android Auto. L'Assistant les lit, et tu réponds à la voix.
- **Sur le téléphone** : touche une conversation, dicte ton message, vérifie le texte puis appuie sur « Envoyer ».
- **Hors voiture**, IGInAndroidAuto n'affiche rien, pour éviter les notifications en double avec Instagram.

## Comment ça marche

IGInAndroidAuto lit les notifications de messages privés d'Instagram (`NotificationListenerService`), les republie au format messagerie qu'Android Auto comprend (`MessagingStyle` avec les actions Répondre et Marquer comme lu), puis renvoie ta réponse dictée au bouton « Répondre » de la notification Instagram d'origine. Aucune donnée ne quitte le téléphone et l'appli n'a pas accès à Internet.

## Limites

- Impossible d'écouter les messages vocaux ou de voir les photos : Instagram ne les met pas dans ses notifications.
- Seules les conversations reçues depuis le démarrage de l'appli apparaissent, et elles sont perdues si Android ferme l'appli.
- Les réactions (« A réagi 🖤 à votre message ») sont ignorées.
- Pas de réponse possible si la notification Instagram n'a pas de bouton « Répondre ».

## Compiler

Il faut un JDK 17 ou plus récent et le SDK Android (plateforme 35).

```sh
./gradlew assembleDebug testDebugUnitTest
```

L'APK est dans `app/build/outputs/apk/debug/app-debug.apk`.
