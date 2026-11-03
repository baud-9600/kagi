# Privacy

Passwords talks only to the Bitwarden or Vaultwarden server you name, over HTTPS, and only to
sign in and to read and write your vault.

That is the whole policy. The rest of this page is the evidence for it, because a privacy
policy that cannot be checked is just a promise.

## What it asks for, and why

`app/src/main/AndroidManifest.xml` declares four permissions:

- **Internet** (`INTERNET`) — the vault lives on your server, so the app must reach it. It
  connects to the address you type and to nothing else.
- **Alarms** (`SCHEDULE_EXACT_ALARM`) — to empty the clipboard thirty seconds after a copy, even
  if the app was closed in between. Android 12 grants it without asking.
- **Camera** (`CAMERA`) — only for the QR scanner, asked the first time a code is scanned. The
  live picture is read for a code and nothing of it is kept.
- **Fingerprint** (`USE_BIOMETRIC`) — only when Settings → Unlock with fingerprint is on. The
  reading happens in the phone's own fingerprint sheet; the app never sees the fingerprint, only
  whether the phone accepted it.

## Where your passwords are

On the Bitwarden or Vaultwarden server you signed in to, encrypted. The app derives the account
key from your master password with the account's own KDF settings, decrypts the vault on the
phone, and encrypts every change before it goes back. The server receives the email address,
your device's name, the encrypted vault, and the usual connection metadata (such as your IP
address). It never receives the master password or a key that opens the vault.

While the vault is unlocked its contents are in the app's memory; locking (by hand, when the
screen goes dark, or after the minutes chosen in Settings) drops them. No copy of the vault is
kept on the phone.

What is kept inside the app:

- **Its settings**: the server address, the email, the device name given to the server, how long
  until it locks, which list opens first, and the password generator's choices. No password, key
  or entry.
- **With fingerprint unlock on, the master password encrypted** (AES-GCM) by a key that lives in
  the phone's hardware key store and never leaves it. That key can only be used right after a
  registered fingerprint is read, and the phone destroys it if a fingerprint is added or removed.
  Turning the setting off, locking, or signing out deletes both the key and the ciphertext.
  Nothing that could open the vault is ever written in the clear.

Both are left out of Android's backups and device-to-device transfers (`allowBackup="false"`, and
data-extraction rules that exclude everything).

## What goes over the connection

- The email address, a one-iteration hash of the account key (never the key itself), a random
  device identifier, and the login token.
- The vault as the server stores it: item names, user names, passwords, notes, addresses, custom
  fields and codes, all encrypted on the phone with keys the server does not have.
- Changes, encrypted the same way, when you add, edit or delete an item.

No analytics, no crash reporting, no third-party service. The only address the app opens is the
one you gave it.

## Other apps

- **Autofill.** When you choose Passwords as the phone's autofill service, other apps ask it for
  sign-ins. It answers only with entries that name that app or that web site, or with the entry
  you pick yourself, and never keeps what you type in those apps.
- **Shared to it.** Links and pictures shared to Passwords are read for two-step codes and not
  kept.
- **The clipboard.** What you copy is marked sensitive and cleared after thirty seconds.

No screen of the app can be captured in a screenshot or shown in Recents (`FLAG_SECURE`), and
none of its fields are offered to any autofill service, its own included.
