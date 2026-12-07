# TouchBridge

> **Personal-use project.** Created with [OpenCode](https://opencode.ai).
> Built for one household's phones and shared as-is — no warranty, no support
> guarantee. Please only use it on devices you own.

## ⚠️ Install warning — Google Play may block this app

TouchBridge is distributed as a plain APK, **not through Google Play**. Play
Protect does not recognise the app and **may block or warn about the
installation**, for example:

- "App not installed"
- "Unsafe app blocked" / "Play Protect doesn't recognise this developer"
- the installer closing with no explanation

**This is a false positive, but it can stop the install.** The APK is signed and
its SHA-256 hash and signing certificate fingerprint are published in
[RELEASES.md](RELEASES.md), so you can check the file yourself.

To get past it, either:

1. On the warning, tap **More details → Install anyway** (some builds hide the
   button until you expand the message), or
2. Turn off **Play Store → profile → Play Protect → ⚙ → Scan apps with Play
   Protect**, install the APK, then turn scanning back on, or
3. Install it from F-Droid once the app is available there.

After installing, if the Accessibility toggle is greyed out, ColorOS has put
the app under "restricted settings". Open **Settings → App Manager (Apps → App
management) → TouchBridge → ⋮ → Allow restricted settings**, then enable
Accessibility again. If the menu item is missing, tap the greyed-out toggle
once to trigger the "Restricted setting" dialog, then look for the menu item.

**It may not install or may not work on your phone.** Behaviour varies by
manufacturer, Android version, and vendor security software. No warranty, no
support guarantee.

## What it does

Control a phone whose touchscreen has stopped responding from another Android
phone over Bluetooth:

- **Receiver** runs on the broken phone: a foreground service plus an
  Accessibility service that injects the pointer, taps, drags, swipes, and
  Back/Home/Recents.
- **Controller** runs on the working phone: touchpad, device-outline, and
  pattern modes, plus a sound-rescue tone player.

## Download

Latest signed APK: [TouchBridge-2.16.apk](https://github.com/Jupiterisbig18/touchbridge-updates/releases/download/v2.16/TouchBridge-2.16.apk)
— or open the [latest release](https://github.com/Jupiterisbig18/touchbridge-updates/releases/latest)
and download the APK from there.

Install the same APK on both phones. On the broken phone choose
**Set up this phone to be controlled**; enable Accessibility for
*TouchBridge receiver*, start the receiver, and disable battery optimization for
it. On the working phone choose **Use this phone as the controller**, pair over
Bluetooth, and connect.

## Updating

Prefer the in-app updater (TouchBridge → Updates & help). The app checks
`update.json` in this repo once a day, downloads newer builds in the background,
and notifies you — you tap once to confirm the system install.

Copies installed from an F-Droid client skip that updater and send you to
F-Droid instead, because F-Droid signs the app with its own key.

## Sound rescue

If Bluetooth drops and the receiver screen is stuck, the controller plays a DTMF
tone (`*#PIN#`). The receiver — listening quietly in the background while
disconnected — recognises it, wakes the screen, and restarts its Bluetooth
server. The PIN is handed from receiver to controller on connect and remembered,
so you never need to read it off a frozen screen.

## Building from source

Requires JDK 17+, Android SDK 35. The signing keystore is **not** published here;
builds must be signed with the original key to update existing installs
(`adb install -r` fails otherwise).

## Verifying releases

SHA-256 hashes and the release signing certificate fingerprint are listed in
[RELEASES.md](RELEASES.md).

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

Created with [OpenCode](https://opencode.ai) for personal use.
