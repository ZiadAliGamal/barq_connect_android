# Barq Connect

**[Download the app](https://github.com/ZiadAliGamal/barq_connect_android/releases/latest)** · [حمّل التطبيق](https://github.com/ZiadAliGamal/barq_connect_android/releases/latest)

The Android app that links a phone with a Barq OS computer over the local network:

- **Remote control**: the phone as touchpad (move, tap, two finger scroll, right click, drag) and as keyboard, Arabic
  included, with Ctrl, Alt, Shift, Win, arrows and the other keys a phone does not have.
- **Screen**: opens the computer's whole screen in a remote desktop app, through Barq OS' own Remote desktop.
- **Files, links and text** both ways, also from "Share" in any app.
- **Media** buttons for what plays on the computer, its battery, and ringing the computer or the phone to find it.
- **82 choices of language**, in its settings. The app begins in English; when it connects to a computer that speaks another language, it asks
  whether it should change to that one.

Android 8 and newer. No account, no server: nothing leaves the local network.

## Safety

Both devices show the same 8 character code before they pair, and remember each other's certificate from then on. Everything
after that is encrypted with TLS. The computer only takes the pointer and the keyboard while **Control this computer from the
phone** is on in the settings of Barq Connect there. It is off until somebody turns it on.

## How it talks to the computer

The protocol is KDE Connect's, version 8, with a packet of our own for the touchpad and the keyboard. The other end is the app
**Barq Connect** on the computer. Any computer with KDE Connect should do most of it too. That was not tried.

| Folder | What |
|---|---|
| `protocol/`, `link/` | Packets, discovery, TLS, pairing |
| `device/` | The computers this phone knows and what it can do with them |
| `ui/` | Screens, touchpad gestures, the invisible text field for the phone's keyboard |

## Build

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

## Release

**Actions > Release the app > Run workflow** builds the app, signs it and puts it in the releases, where the QR code of the
computer's phone panel leads. It needs the secret `BARQ_APK_KEY` (Settings > Secrets and variables > Actions): a private key and
its certificate, both as PEM text. Raise `versionCode` and `versionName` in `app/build.gradle.kts` before each release.

## License

GPL-3.0-or-later. Whose work the parts are: [licenses/NOTICE.md](licenses/NOTICE.md).
