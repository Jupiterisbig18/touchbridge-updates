# TouchBridge

> **Personal-use project.** Created with [OpenCode](https://opencode.ai).
> Built for one household's phones and shared as-is — no warranty, no support
> guarantee. Please only use it on devices you own.

Control a phone whose touchscreen has stopped responding, from another
Android phone over Bluetooth:

- **Receiver** runs on the broken phone: a foreground service plus an
  Accessibility service that injects the pointer, taps, drags, swipes, and
  Back/Home/Recents.
- **Controller** runs on the working phone: touchpad, device-outline, and
  pattern modes, plus a sound-rescue tone player.

## Download

Latest signed APK: [TouchBridge-2.15.apk](TouchBridge-2.15.apk)
(also served as a GitHub Page: see the repo's Pages site.)

Install the same APK on both phones. On the broken phone choose
**Set up this phone to be controlled**; enable Accessibility for
*TouchBridge receiver* (Android 13+: if it's greyed out, open App info →
⋮ → **Allow restricted settings**), start the receiver, and disable battery
optimization for it. On the working phone choose **Use this phone as the
controller**, pair over Bluetooth, and connect.

**Updating:** prefer the in-app updater (TouchBridge → Updates & help →
Install update from APK). The app checks `update.json` in this repo once a
day, downloads newer builds in the background, and notifies you — you tap
once to confirm the system install. Tapping APKs in a file manager resets
Android's "restricted settings" trust, which can disable Accessibility
again, so avoid that after the first install.

## Sound rescue

If Bluetooth drops and the receiver screen is stuck, the controller plays a
DTMF tone (`*#PIN#`). The receiver — listening quietly in the background
while disconnected — recognises it, wakes the screen, and restarts its
Bluetooth server. The PIN is handed from receiver to controller on connect
and remembered, so you never need to read it off a frozen screen.

## Building from source

Requires JDK 17+, Android SDK 35. The signing keystore is **not** published
here; builds must be signed with the original key to update existing
installs (`adb install -r` fails otherwise).

## Credits

Created with [OpenCode](https://opencode.ai). Personal use only.

## Verifying releases

SHA-256 hashes and the release signing certificate fingerprint are listed in [RELEASES.md](RELEASES.md).

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).

Created with [OpenCode](https://opencode.ai) for personal use.
