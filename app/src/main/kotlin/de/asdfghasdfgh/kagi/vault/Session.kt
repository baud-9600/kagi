package de.asdfghasdfgh.kagi.vault

import android.content.Context
import de.asdfghasdfgh.kagi.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The one open account, while it is open. Locking drops it: what is left to reach the vault is
 * the server, the email, and the master password.
 *
 * Everything that reads or writes the server blocks and is called off the main thread.
 */
object Session {

    data class Open(
        val server: String,
        val email: String,
        val vault: Vault,
        /**
         * The master password as typed. Held so fingerprint unlock can be turned on without
         * asking for it again; it is never written anywhere except behind the phone's key store
         * when the person asks for that.
         */
        val password: String,
        /** Bumped after every change, so the screens see the new state even when a list is reused. */
        val revision: Int = 0,
    ) {
        val name: String get() = email.ifBlank { server }
        val accountKey: String get() = accountKey(server, email)
        val items: List<Item> get() = vault.items
    }

    private val _state = MutableStateFlow<Open?>(null)
    val state: StateFlow<Open?> = _state
    val open: Open? get() = _state.value

    sealed class Opened {
        object Done : Opened()
        object WrongPassword : Opened()
        object TwoFactor : Opened()
        /** The server emailed a code for this new device; call [login] again with it. */
        object NewDevice : Opened()
        object InvalidCode : Opened()
        data class Unreachable(val reason: String) : Opened()
        data class Failed(val reason: String) : Opened()
    }

    sealed class Saved {
        object Done : Saved()
        data class Failed(val reason: String) : Saved()
    }

    sealed class Sent {
        object Done : Sent()
        data class Failed(val reason: String) : Sent()
    }

    fun accountKey(server: String, email: String): String = "$server|${email.trim().lowercase()}"

    /**
     * Unlock the account: ask the server how its key is made, derive it, log in, and bring the
     * vault down. Nothing is kept if any step fails.
     */
    fun login(context: Context, serverInput: String, email: String, password: String, code: String? = null): Opened {
        val server = BitwardenClient.normalizeServer(serverInput)
        if (server.isEmpty()) return Opened.Failed("the server address is empty")
        if (email.isBlank()) return Opened.Failed("the email address is empty")
        if (password.isEmpty()) return Opened.WrongPassword
        val client = BitwardenClient(server, Prefs(context).deviceId)
        return try {
            val kdf = client.prelogin(email)
            val masterKey = BitwardenCrypto.masterKey(password, email, kdf)
            val hash = BitwardenCrypto.masterPasswordHash(masterKey, password)
            val account = client.login(email, hash, code)
            val stretched = BitwardenCrypto.stretched(masterKey)
            val sync = client.sync()
            val profile = BitwardenClient.map(sync["profile"])
            val protectedKey = account.key ?: profile?.let { BitwardenClient.string(it, "key") }
                ?: return Opened.Failed("the account has no key this app can open")
            val userKey = BitwardenCrypto.SymmetricKey.of(BitwardenCrypto.decryptRaw(protectedKey, stretched))
            val vault = Vault.fromSync(sync, userKey, client)
            if (de.asdfghasdfgh.kagi.BuildConfig.DEBUG) {
                android.util.Log.i("kagi", "opened ${vault.items.size} items from $server")
            }
            _state.value = Open(server, email.trim(), vault, password)
            Opened.Done
        } catch (e: BitwardenClient.WrongPassword) {
            Opened.WrongPassword
        } catch (e: BitwardenClient.TwoFactor) {
            Opened.TwoFactor
        } catch (e: BitwardenClient.NewDevice) {
            Opened.NewDevice
        } catch (e: BitwardenClient.InvalidCode) {
            Opened.InvalidCode
        } catch (e: BitwardenClient.Failure) {
            if (e.status == 0) Opened.Unreachable(e.message ?: "the server could not be reached")
            else Opened.Failed(e.message ?: "the server answered ${e.status}")
        } catch (e: Exception) {
            Opened.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** Ask the server to email another new-device verification code. */
    fun resendCode(context: Context, serverInput: String, email: String, password: String): Sent {
        val server = BitwardenClient.normalizeServer(serverInput)
        if (server.isEmpty()) return Sent.Failed("the server address is empty")
        if (email.isBlank()) return Sent.Failed("the email address is empty")
        if (password.isEmpty()) return Sent.Failed("the master password is empty")
        val client = BitwardenClient(server, Prefs(context).deviceId)
        return try {
            val kdf = client.prelogin(email)
            val masterKey = BitwardenCrypto.masterKey(password, email, kdf)
            val hash = BitwardenCrypto.masterPasswordHash(masterKey, password)
            client.resendNewDeviceOtp(email, hash)
            Sent.Done
        } catch (e: BitwardenClient.Failure) {
            Sent.Failed(if (e.status == 0) e.message ?: "the server could not be reached" else e.message ?: "the server answered ${e.status}")
        } catch (e: Exception) {
            Sent.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    fun lock() {
        _state.value = null
    }

    /** Read the vault from the server again, keeping the open account. */
    fun sync(): Opened {
        val current = _state.value ?: return Opened.Unreachable("the account is locked")
        return try {
            val json = current.vault.client.sync()
            val vault = Vault.fromSync(json, current.vault.userKey, current.vault.client)
            // A lock while the server was answering must win: do not bring the vault back.
            if (_state.value === current) _state.value = current.copy(vault = vault, revision = current.revision + 1)
            Opened.Done
        } catch (e: BitwardenClient.Failure) {
            if (e.status == 0) Opened.Unreachable(e.message ?: "the server could not be reached")
            else Opened.Failed(e.message ?: "the server answered ${e.status}")
        } catch (e: Exception) {
            Opened.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /**
     * [change] applied to the open vault; the change itself talks to the server. The vault is
     * only replaced when the server accepted it, so a failed change leaves the list as it was.
     */
    fun save(change: (Vault) -> Vault): Saved {
        val current = _state.value ?: return Saved.Failed("the account is locked")
        return try {
            val vault = change(current.vault)
            // A lock while the change was going up must win: do not bring the vault back.
            if (_state.value === current) _state.value = current.copy(vault = vault, revision = current.revision + 1)
            Saved.Done
        } catch (e: BitwardenClient.Failure) {
            Saved.Failed(e.message ?: "the server answered ${e.status}")
        } catch (e: Exception) {
            Saved.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    /** What opened the account, for fingerprint unlock to keep. */
    fun secret(): Fingerprint.Secret? {
        val current = _state.value ?: return null
        if (current.password.isEmpty()) return null
        return Fingerprint.Secret(current.server, current.email, current.password)
    }

    const val GENERATOR = "Keys"
}
