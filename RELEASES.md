# Releases

Every APK published in this repository is built from the source here and signed
with the project's release key. The signing certificate is identical across
versions, so this fingerprint identifies builds made by this project.

Verify a download yourself:

```bash
apksigner verify --print-certs TouchBridge-2.22.apk
sha256sum TouchBridge-2.22.apk
```

## 2.22 (versionCode 33)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.22.apk` |
| SHA-256 | `6d6669ffa8f852c3ce4ded0e9799131bb68f246d6f3c863821f3bf8620d3157c` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: diagnostics Upload now goes to a **fixed drop** (ntfy topic
`touchbridge-diag-7f3k9q2x8w`) baked into the app as the primary path. The log
tail (24k chars, MACs redacted) is sent in sequenced chunks
(`TBDIAG role=… session=… part=i/N`); it can be read back from
`https://ntfy.sh/touchbridge-diag-7f3k9q2x8w/json?since=<window>&poll=1`
(messages kept ~12 h). No account, no login, and no random link for the user
to copy — upload on each phone, then say "check the log". If the fixed drop
is unreachable, the app falls back to anonymous file hosts (Litterbox →
tmpfiles.org → 0x0.st) and shows a link as before.

## 2.21 (versionCode 32)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.21.apk` |
| SHA-256 | `aaf6203cc08aa4e50713d6241eb4ea7a9127cab5621c31c88aa64ec55f895d30` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: the diagnostics viewer gains a direct **Upload** button. It uploads
the log from inside the app to an anonymous temporary file host (Litterbox,
then tmpfiles.org, then 0x0.st — no account, no login on the phone), shows a
progress dialog, and returns a shareable link (Open / Copy link). Bluetooth
MAC addresses are redacted before upload or share. The GitHub issue button
remains as a fallback.

## 2.20 (versionCode 31)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.20.apk` |
| SHA-256 | `1b90381e727d80e7de701d29ae2df18040ca151e053a0dd3156a358897ee44b7` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: persistent disconnect diagnostics on both roles. Connects, accepts,
EOF/IOException exits, watchdog timeouts (which side closed), Bluetooth
adapter/ACL and screen on/off broadcasts, keepalive-alarm state (including
whether battery optimization is ignored), service start/stop/task-removed and
boot events are timestamped to
`Android/data/com.touchbridge/files/touchbridge-diagnostics.log`. The log can
be viewed, shared, or uploaded to this repo as a pre-filled GitHub issue from
the receiver screen (Diagnostics log button) or the controller Settings menu.

## 2.19 (versionCode 30)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.19.apk` |
| SHA-256 | `0db04e07121a6bf14c53db933f81465944a4528ab6e948effcd0034ca78830ef` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: the controller now shows the receiver battery used since connecting
(current %, % used since connect, connected time, charging state; protocol v2
is negotiated in HELLO so older builds never desync). Outline mode gains a
**Full screen** option: the outline covers the whole screen edge-to-edge with
Back / Home / Recents (and Exit) as buttons at the bottom of the outline.

## 2.18 (versionCode 29)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.18.apk` |
| SHA-256 | `29f51ab95a40230ec9fbe5476740230a835b371f8e2da977530d56135ffde6cb` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: Realme/ColorOS resilience. A keepalive alarm wakes the receiver every
10 minutes to confirm the Bluetooth server is listening, the service schedules
a restart if the task is removed, and boot/update/power-connected broadcasts
restart the receiver when it was enabled.

## 2.17 (versionCode 28)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.17.apk` |
| SHA-256 | `d47f1f5f0f068c0b620faab9f3818ba2f5f5d23a8de180f890cd856f7234dc8e` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: auto-reconnect after idle/Bluetooth drops (controller retries with
backoff), and watchdogs on both sides close stuck RFCOMM links so the receiver
returns to listening.

## 2.16 (versionCode 27)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.16.apk` |
| Size | 175185 bytes |
| SHA-256 | `1c4205c54fdbb3fa6b1be492875ad522973f6b9992d0da76dc89a4e9e18e2cfa` |
| Signer DN | `CN=TouchBridge, OU=Personal, O=TouchBridge, L=Local, ST=Local, C=IN` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: updates detect where the app was installed from. F-Droid copies leave
updating to F-Droid; GitHub and sideload copies keep the built-in updater.

## 2.15 (versionCode 26)

| Field | Value |
|---|---|
| APK | `TouchBridge-2.15.apk` |
| SHA-256 | `efd6ed514da3f928f58da56c22a5ea3b6c5862f515cd1f7e5491e29f5641f041` |
| Certificate SHA-256 | `b79448eaf869c8d00ef691b5a9ca9818d65234ac5b0db15e100d744137d6bd7b` |

Changes: hardcoded GitHub update feed; pattern presets, hold-to-drag.
