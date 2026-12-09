# IG Auto

🇫🇷 [Version française](README.md)

Read and reply to Instagram messages while driving: IG Auto brings your Instagram DMs into Android Auto, the way WhatsApp messages show up. Google Assistant reads them aloud and you reply by voice.

Website: https://ataurinesber.github.io/IGauto/ On your phone, the app lists the conversations it has received and lets you dictate a message.

> Unofficial personal project, not affiliated with Instagram or Meta.

## Download

Grab `IgAuto.apk` from the [latest release](../../releases/latest).

## Installation

1. Install the APK: open it on your phone, or run `adb install IgAuto.apk` from a computer.
2. Open IG Auto (the app is in French) and go through the "À faire une fois" (One-time setup) checklist:
   - allow notifications;
   - turn on notification access for IG Auto. If the option is grayed out (Android 13 and up): Settings → Apps → IG Auto → ⋮ → "Allow restricted settings";
   - battery: "Don't optimize", so your phone doesn't kill the app while you drive.
3. In Android Auto: Developer settings → check "Unknown sources". (To reveal these settings, tap "Version" 10 times at the bottom of the Android Auto settings.)

## Usage

- **In the car**: new messages show up in Android Auto. Google Assistant reads them to you and you reply by voice.
- **On your phone**: tap a conversation, dictate your message, check the text, then tap "Envoyer" (Send).
- **Outside the car**, IG Auto shows nothing, so you don't get every Instagram notification twice.

## How it works

IG Auto reads Instagram's DM notifications (`NotificationListenerService`) and reposts them in the messaging format Android Auto understands (`MessagingStyle` with Reply and Mark as read actions). Your dictated reply goes back through the "Reply" button of the original Instagram notification. No data leaves your phone, and the app has no internet permission.

## Limitations

- You can't listen to voice messages or see photos: Instagram doesn't include them in its notifications.
- Only conversations received since the app started are listed, and they're lost if Android kills the app.
- Reactions ("Reacted 🖤 to your message") are ignored.
- You can't reply if the Instagram notification has no "Reply" button.

## Build

You need JDK 17 or newer and the Android SDK (platform 35).

```sh
./gradlew assembleDebug testDebugUnitTest
```

The APK ends up in `app/build/outputs/apk/debug/app-debug.apk`.
