package com.wanderwildwood.aikotoba

import android.content.Context

/**
 * What the app remembers between opens: which account is the vault and how it likes to be shown.
 * No password, no key, nothing from inside the vault.
 */
class Prefs(context: Context) {
    private val p = context.applicationContext.getSharedPreferences("prefs", Context.MODE_PRIVATE)

    var server: String?
        get() = p.getString("server", null)
        set(value) { p.edit().putString("server", value).apply() }

    var email: String?
        get() = p.getString("email", null)
        set(value) { p.edit().putString("email", value).apply() }

    /** The account a fingerprint unlock was set up for, or null when there is no account. */
    val accountKey: String?
        get() {
            val server = server ?: return null
            val email = email ?: return null
            return com.wanderwildwood.aikotoba.vault.Session.accountKey(server, email)
        }

    /** This installation's name to the server, made once. */
    var deviceId: String
        get() {
            val existing = p.getString("deviceId", null)
            if (existing != null) return existing
            val made = java.util.UUID.randomUUID().toString()
            p.edit().putString("deviceId", made).apply()
            return made
        }
        set(value) { p.edit().putString("deviceId", value).apply() }

    /** Minutes away from the app before it locks itself; 0 locks on leaving. */
    var lockMinutes: Int
        get() = p.getInt("lockMinutes", 5)
        set(value) { p.edit().putInt("lockMinutes", value).apply() }

    /** Which list opens after unlocking: the codes, or the whole vault. The last one used. */
    var showCodes: Boolean
        get() = p.getBoolean("showCodes", true)
        set(value) { p.edit().putBoolean("showCodes", value).apply() }

    /** A light tick each time the codes on screen change. */
    var vibrateOnChange: Boolean
        get() = p.getBoolean("vibrateOnChange", true)
        set(value) { p.edit().putBoolean("vibrateOnChange", value).apply() }

    /** Offer a sign-in picked by hand for an app the next time that app asks. */
    var rememberForApp: Boolean
        get() = p.getBoolean("rememberForApp", true)
        set(value) { p.edit().putBoolean("rememberForApp", value).apply() }

    /** The generator's last settings, so it makes the same kind of password next time. */
    var generator: Generator.Chars
        get() = Generator.Chars(
            length = p.getInt("genLength", Generator.LENGTH),
            lower = p.getBoolean("genLower", true),
            upper = p.getBoolean("genUpper", true),
            digits = p.getBoolean("genDigits", true),
            symbols = p.getBoolean("genSymbols", true),
            avoidLookAlikes = p.getBoolean("genAvoid", true),
        )
        set(v) {
            p.edit().putInt("genLength", v.length).putBoolean("genLower", v.lower).putBoolean("genUpper", v.upper)
                .putBoolean("genDigits", v.digits).putBoolean("genSymbols", v.symbols).putBoolean("genAvoid", v.avoidLookAlikes).apply()
        }

    var genWords: Boolean
        get() = p.getBoolean("genWordsMode", false)
        set(value) { p.edit().putBoolean("genWordsMode", value).apply() }

    var genWordCount: Int
        get() = p.getInt("genWordCount", Generator.WORDS)
        set(value) { p.edit().putInt("genWordCount", value).apply() }

    var genSeparator: String
        get() = p.getString("genSeparator", "-") ?: "-"
        set(value) { p.edit().putString("genSeparator", value).apply() }

    companion object {
        val LOCK_CHOICES = listOf(0, 1, 5, 15)
    }
}
