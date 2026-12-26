# Bitwarden sign-ins and codes for the Mudita Kompakt

[![build](https://github.com/baud-9600/kagi/actions/workflows/build.yml/badge.svg)](https://github.com/baud-9600/kagi/actions/workflows/build.yml) [![Open Weights Endorsed](https://kongeskog.github.io/boycott-claude/badges/open-weights-endorsed.svg)](https://kongeskog.github.io/boycott-claude/) [![Built Without Claude](https://kongeskog.github.io/boycott-claude/badges/no-claude.svg)](https://kongeskog.github.io/boycott-claude/)

Signs in to a Bitwarden or Vaultwarden account, decrypts the vault on the
phone, and shows each login's two-step code. It also fills sign-ins in other
apps and generates passwords. Built for the Mudita Kompakt; it installs on any
Android 12 device.

## Provenance

Fork of [wanderwildwood/aikotoba](https://github.com/wanderwildwood/aikotoba)
at upstream commit `f023b82`, published as `kagi` from
[baud-9600/kagi](https://github.com/baud-9600/kagi). The fork replaces the
KeePass file with a Bitwarden/Vaultwarden client; the KeePass reader is not in
this tree. The fork is **not merged upstream**. Commits outside the table below
are upstream's, apart from the build workflow (`7c73fc4`) and the badge change
(`1a6c2aa`).

## What it runs on

| | |
|---|---|
| Device | Mudita Kompakt, Android 12 |
| Android | `minSdk 31`, `targetSdk 31`, `compileSdk 36` |
| Build | Gradle 8.14.3, JDK 17; the release workflow uses JDK 21 |
| Package | `de.asdfghasdfgh.kagi` |
| Version | `0.3.0`, `versionCode 30000` |

## What the fork changes

| Change | Commit | Effect |
|---|---|---|
| Vault source | `d6e11dd`, `7315f03`, `19b29b6` | Reads and writes a Bitwarden/Vaultwarden account instead of a KeePass file; key derivation and EncString encryption are checked against Bitwarden's SDK vectors. |
| Package and publishing | `0ac5d98`, `8a79cd7`, `515f912`, `609c49b`, `c4cd93f`, `744249a` | Installs as `de.asdfghasdfgh.kagi`; a pushed `v*` tag builds, signs and publishes the APK and its `.sha256`. |
| Version | `4977827`, this tree | `0.2.0`, `versionCode 20000`; `0.3.0`, `versionCode 30000` in this tree. |
| Cloud sign-in | `67f3107` | Uses the `mobile` OAuth client and Bitwarden client headers; handles the emailed new-device code and resend. |
| Home and deletes | `997f1da` | The add button joins the top bar; a delete goes to the server's trash. |
| German | `4998da2` | Complete translation in `values-de/strings.xml`. |
| Cipher writes | `86f1bdf` | Sends `encryptedFor` with every write. |
| Name and icon | `9fefb5f` | Display name Keys, a gear icon, and `kagi` naming throughout. |

## Build and run

```sh
./gradlew assembleDebug
# -> app/build/outputs/apk/debug/app-debug.apk

adb install -r app/build/outputs/apk/debug/app-debug.apk
# -> Success

./gradlew testDebugUnitTest
# -> BitwardenClientTest, BitwardenCryptoTest and BitwardenModelTest pass

./gradlew :app:assembleRelease
# -> app/build/outputs/apk/release/app-release.apk
```

A release build needs `signing/signing.keystore` and
`signing/signing.properties`. Without them the APK is unsigned and will not
install; there is no fallback key.

## Configuration

| Setting | Default | Effect |
|---|---|---|
| Lock when away from the app | 5 minutes | Locks after 0, 1, 5 or 15 minutes away; the screen going dark always locks. |
| Vibrate when codes change | on | One short tick per code roll while the codes are on screen. |
| Unlock with fingerprint | off | Keeps the master password sealed by a key in the phone's keystore. |
| Remember the app a sign-in was picked for | on | Adds the app to the entry's addresses for future autofill offers. |
| Password generator | 20 characters, all sets, look-alikes avoided | Keeps the last settings; word mode makes 6 words joined by `-`. |

## Getting it

Releases are listed at <https://github.com/baud-9600/kagi/releases>. A push to
`mk` that changes `versionName` creates the matching `v<version>` tag and
starts the release workflow, which builds, signs and publishes
`kagi-v<tag>.apk`, its `.sha256`, `kagi.apk` and `kagi.apk.sha256`. The current
release is `v0.3.0` with package `de.asdfghasdfgh.kagi`; it installs alongside
an older `de.asdfghasdfgh.aikotoba` install instead of updating it.

Report problems at <https://github.com/baud-9600/kagi/issues>.

## Status

The Bitwarden crypto and model have unit tests. Only logins are edited; cards,
identities, secure notes, attachments, passkeys and organisation collections
are left alone. There is no background sync and no two-step login to the
server; the emailed code Bitwarden sends for a new device is handled. Account
creation, master password changes and self-signed certificates are not
supported. Debug builds permit plain HTTP; release builds require HTTPS.

Kagi has its own version line: `v0.3.0` follows the app's `versionName`, while the
upstream aikotoba tags (`v0.1.0` to `v0.1.33`) are neither pushed here nor used.

## Licence

GPL-3.0-only. See [LICENSE](LICENSE). Upstream authorship is wander wildwood's
aikotoba; the fork keeps the original notices.
