# IGInAndroidAuto

🇫🇷 [Version française](README.md)

Read and reply to Instagram messages while driving: IGInAndroidAuto brings your Instagram DMs into Android Auto, the way WhatsApp messages show up. Google Assistant reads them aloud and you reply by voice. On your phone, the app lists the conversations it has received and lets you dictate a message.

<img src="docs/android-auto.png" width="420" alt="Instagram conversations in Android Auto, each with a read aloud button, a suggested reply and a quick replies button">

Website: https://ataurinesber.github.io/IGInAndroidAuto/

> Unofficial personal project, not affiliated with Instagram or Meta.

## Download

Grab `IGInAndroidAuto.apk` from the [latest release](../../releases/latest).

## Installation

1. Install the APK: open it on your phone, or run `adb install IGInAndroidAuto.apk` from a computer.
2. Open IGInAndroidAuto and go through the "One-time setup" checklist. Each step has its own button:
   - allow notifications;
   - turn on notification access for IGInAndroidAuto. If the option is grayed out (Android 13 and up): "Open app info" → ⋮ → "Allow restricted settings";
   - let the app keep running in the background, so your phone doesn't kill it while you drive. On a Samsung phone, also add it in Settings → Battery → Background usage limits → "Never sleeping apps".
3. In Android Auto: Developer settings → check "Unknown sources". (To reveal these settings, tap "Version" 10 times at the bottom of the Android Auto settings.)
4. To check that it works, connect your phone to the car and tap "Send a test message to the car". The car should ring and offer to read it. You can reply to it to try voice input.

## Usage

- **In the car**: a new message rings and shows up in Android Auto. Google Assistant reads it to you and you reply by voice.
- **The IGInAndroidAuto icon in the car** opens your conversations: listen, reply, or send a quick reply ("On my way!", 👍…). Reactions to your messages show up there too, without ringing.
- **On your phone**: tap a conversation, dictate your message, check the text, then tap "Send". A group's bell keeps it silent in the car, and you can change the quick replies in the settings.
- **Outside the car**, IGInAndroidAuto shows nothing, so you don't get every Instagram notification twice.

## How it works

IGInAndroidAuto reads Instagram's DM notifications (`NotificationListenerService`) and reposts them in the messaging format Android Auto understands (`MessagingStyle` with Reply and Mark as read actions). Your dictated reply goes back through the "Reply" button of the original Instagram notification. The app has no internet permission: it sends nothing itself, and your reply goes out through Instagram.

## Limitations

- You can't listen to voice messages or see photos: Instagram doesn't include them in its notifications.
- The app only knows conversations that received a message since it started. If Android kills it, it recovers the ones whose Instagram notification is still showing. The others come back with their next message.
- You can't reply to a reaction ("Reacted 🖤 to your message"), or to an Instagram notification with no "Reply" button.
- Listening to a message in the car doesn't mark it as seen in Instagram.

## Build

You need JDK 17 or newer and the Android SDK (platform 35).

```sh
./gradlew assembleDebug testDebugUnitTest
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.

To test without a car, `sim/` has a fake Instagram and a fake car. With an Android emulator (image without Google Play):

```sh
./gradlew :app:assembleRelease :sim:assembleEmulateurDebug
python3 sim/jouer.py --installer sim/scenarios/*.txt
```
