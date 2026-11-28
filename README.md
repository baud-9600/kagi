# 鍵 kagi — Keys

[![build](https://github.com/baud-9600/aikotoba/actions/workflows/build.yml/badge.svg)](https://github.com/baud-9600/aikotoba/actions/workflows/build.yml)

Sign-ins and their two-step codes, kept in a Bitwarden or Vaultwarden account. Sign in with the
server's address, the account's email and its master password; the app brings the vault down
encrypted, decrypts it on the phone, and writes changes back to the server. Built for the
[Mudita Kompakt](https://mudita.com/products/kompakt/), and it will install on any Android 12
device.

*Kagi* is 鍵 — a key. This is the Bitwarden/Vaultwarden fork of [aikotoba](https://github.com/wanderwildwood/aikotoba), which keeps a KeePass file; this one keeps a Bitwarden or Vaultwarden account.

| | | |
|---|---|---|
| ![The codes, each pressed to copy](screenshots/1-codes.png) | ![One sign-in](screenshots/2-entry.png) | ![A new password, its strength said plainly](screenshots/3-generator.png) |

## What it does

- **Signs in to Bitwarden or Vaultwarden** at the address you give it, over HTTPS. The app asks
  the server how the account's key is made (PBKDF2-SHA256 or Argon2id), derives it on the phone,
  and logs in with the one-iteration hash the server expects. Neither the master password nor
  the master key is ever sent.
- **The vault is decrypted on the phone.** The server stores and returns encrypted fields; the
  app encrypts each item with its own random key, and that key with the account's symmetric key,
  exactly as the other Bitwarden clients do. Changes made here show up in the official apps and
  the web vault, and the other way round.
- **Two-step codes beside the passwords.** Each login can carry its code in Bitwarden's `totp`
  field, either an `otpauth://` link or the bare base32 secret. The Codes list shows every one;
  press a code to copy it. TOTP with SHA-1, SHA-256 or SHA-512, any number of digits and seconds,
  counter-based HOTP, and Steam Guard. The seconds until the codes change sit on the line above
  the list, beside the magnifier, so they stay in view however far down a long list you are; a
  code on another step says its own on its row. A search beside *Codes* and *All* narrows the
  list by name, issuer or account as you type. Each time the codes change, the phone gives one
  short tick while they are on screen (Settings can turn it off; it follows the phone's own
  touch vibration setting).
- **Adds a code** by scanning its QR code with the app's own scanner, which reads the camera's
  live picture and goes on to the code as soon as one is in view, with nothing to press; from a
  picture already on the phone; from a pasted `otpauth://` link; or from the secret typed by hand.
- **Brings codes in from other authenticators:** a kAuth backup (opened with kAuth's own master
  password) or kAuth's exported list, an Aegis export without a password, and Google
  Authenticator's transfer codes. Google's transfer format has no place for how often a code
  changes, so every code arrives as a 30-second one; the app says so, and a 60-second code from
  it needs its step set once under Edit.
- **Makes passwords:** characters, of a length and from the sets you choose, with the
  look-alikes (l I 1 O 0 o) left out if you like; or words from the EFF's large word list, with
  the separator you choose. The strength is shown as the bits of randomness it really has.
- **Copies with a clock on it.** A copied password or code is taken off the clipboard thirty
  seconds later, and it is marked sensitive so a keyboard that keeps a clipboard history leaves
  it out.
- **Fills sign-ins in other apps** (Android's autofill). Entries are offered to a page in a
  browser whose address is theirs, and to an app that the entry names; anything else is a search
  away, and a sign-in picked by hand can be remembered for that app. A web page shown inside some
  other app counts as that app, since the app can read what is filled into it. While the vault is
  locked the offer is a single line that unlocks it.
- **Locks itself** when the screen goes dark, and after a few minutes away from the app (on
  leaving, 1, 5 or 15 minutes). No screenshots, nothing in the Recents picture.
- **Opens with a fingerprint**, if you ask it to in Settings. The master password is then kept
  encrypted by a key in the phone's secure key store that only a registered finger can use; a
  fingerprint added or removed on the phone destroys that key, and the password is asked for once
  again. The password field is always there beside it, and turning the setting off deletes the key
  and what it kept.

## The server is the copy

There is no cloud of this app's own, and no account made by it. The vault is the Bitwarden or
Vaultwarden account you sign in to, and that account's own backup is the backup. On a
self-hosted Vaultwarden, back up its database and data directory the way its documentation says.
A copy of that data stays locked with the same master password. Forget that password and nobody
can open the vault, this app included.

Nothing is kept on the phone between locks: no vault file, no cache of entries. What the app
remembers is the server address, the email, the device name it gave the server, and how you like
it to behave. With fingerprint unlock on, it keeps the master password encrypted by the phone's
key store and nothing else.

## What it does not do

- **It does not sync in the background.** The vault is read when you sign in, when you press
  **Settings → Sync now**, and after each change. There is no push notification and no timer.
- **Only logins are shown.** Cards, identities, secure notes, attachments, passkeys and
  organisation collections are not edited here. A login's other addresses and custom fields are
  kept when it is changed.
- **Two-step login to the server is not answered yet.** An account that asks for a code at
  sign-in is told so plainly.
- **No account creation, master password change, or self-signed certificates.** Use the official
  web vault for account changes, and a certificate Android trusts for the server.
- **The camera only for scanning.** The permission is asked the first time a code is scanned,
  the picture is read as it comes and nothing of it is kept, and a picture already on the phone
  still works without it.
- **Not saved from other apps.** Filling never offers to save what you typed elsewhere.

## On the Kompakt: DuraSpeed

DuraSpeed, the Kompakt's background manager, can stop apps it is not told to leave alone, and a
stopped app's fill service is not started for other apps. If the fill list stops appearing,
open **Settings → If fill stops appearing**, press *Open*, and switch Keys on in DuraSpeed's
list.

## Moving from kAuth

1. In kAuth, make an encrypted backup. It is locked with kAuth's master password.
2. In Keys, sign in, then **Settings → Bring in codes → From another authenticator**, and
   choose the backup. kAuth's master password opens it here once; it is not kept.
3. Tick the codes to bring in and press *Add*. Each becomes an entry with its code.
4. Check one or two codes against the sites, then delete the kAuth backup file if it is no
   longer wanted.

## Building

```
./gradlew assembleDebug
./gradlew testDebugUnitTest
```

A release build needs a keystore at `signing/signing.keystore` with a matching
`signing/signing.properties`. There is no fallback key in this repository: without one, a
release build comes out unsigned rather than wrongly signed.

The app keeps the package id `de.asdfghasdfgh.aikotoba` from the first fork build, so this
release installs over the earlier one; the display name is Keys. The local debug build installs
under the same id. A debug build also permits plain HTTP, so a Vaultwarden on the local network
can be tried before it has a certificate; release builds require HTTPS.

## Getting it, and keeping it

Download the newest release from <https://github.com/baud-9600/kagi/releases/latest> and
sideload its APK. From 0.2.0 the asset is `kagi.apk`; every release publishes a `.sha256`
beside the APK if you would rather check than trust.

For updates without doing this by hand, add this repository to
[Obtainium](https://github.com/ImranR98/Obtainium):

    https://github.com/baud-9600/kagi

## Whose work is inside

This is [kagi](https://github.com/baud-9600/kagi), built on wander wildwood's
[aikotoba](https://github.com/wanderwildwood/aikotoba). The KeePass vault is replaced by the
Bitwarden/Vaultwarden client described here; the original app's licence and notices are kept.

- The Bitwarden vault format and API are [Bitwarden](https://bitwarden.com)'s, and
  [Vaultwarden](https://github.com/dani-garcia/vaultwarden) is their compatible self-hosted
  implementation. The client side here is this app's own code, checked against Bitwarden's
  published test vectors.
- [Argon2Kt](https://github.com/lambdapioneer/argon2kt) (MIT), around the reference
  [Argon2](https://github.com/P-H-C/phc-winner-argon2) in C (CC0), derives an Argon2id account key
  in seconds on the phone.
- [kAuth](https://github.com/ok1cdj/kAuth) by Ondrej Kolonicny (OK1CDJ) (GPL-3.0-or-later):
  the code generation, the `otpauth://` and Google Authenticator transfer readers, and kAuth's
  backup format are its own files, under `com/ok1cdj/kauth/core`, with their notices. One change,
  marked in the file: kAuth's Argon2id is reached through the same native Argon2.
- [Calm QR](https://github.com/jacobrmoss/calm-qr) by Jacob Moss (Apache 2.0): the QR scanner,
  its live camera picture and the way it focuses on a code, under `com/caravanfire/calmqr` with
  its notice and licence. Changed, as the file says: it reads with ZXing in place of Calm QR's
  own Rust decoder.
- [ZXing](https://github.com/zxing/zxing) (Apache 2.0) reads QR codes, in the camera's picture
  and in pictures on the phone. [CameraX](https://developer.android.com/jetpack/androidx/releases/camera)
  (Apache 2.0) runs the camera.
- The [EFF large word list](https://www.eff.org/dice) (CC BY 3.0) for passphrases.
- [MMD](https://github.com/mudita/MMD) (Apache 2.0), Mudita's design system, and icons from
  Material Symbols (Apache 2.0).

## Licence

GPL-3.0-only. See [LICENSE](LICENSE).

Copyright (C) 2026 wander wildwood

This program is free software: you can redistribute it and/or modify it under the terms of the
GNU General Public License as published by the Free Software Foundation, version 3.

This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See
the GNU General Public License for more details.

You should have received a copy of the GNU General Public License along with this program. If
not, see <https://www.gnu.org/licenses/>.

The kAuth files keep their own GPL-3.0-or-later notices, which allow them here. The Calm QR
file keeps its Apache 2.0 notice, with the licence beside it.
