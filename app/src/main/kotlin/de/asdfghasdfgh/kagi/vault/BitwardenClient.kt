package de.asdfghasdfgh.kagi.vault

import com.ok1cdj.kauth.core.Json
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * The small part of the Bitwarden API a Vaultwarden or Bitwarden account needs: the account's
 * KDF settings, a login, a sync, and the calls that add, change and remove an item.
 *
 * Nothing here decides how a password is protected; [BitwardenCrypto] does that. This only
 * carries the already-encrypted data over HTTPS.
 */
class BitwardenClient(
    val server: String,
    private val deviceId: String,
    private val deviceName: String = "kagi",
) {

    class Failure(val status: Int, val body: String, message: String) : Exception(message)
    class WrongPassword : Exception("that email and master password do not open this account")
    class TwoFactor : Exception("this account has two-step login on, which this app cannot answer yet")
    class NewDevice : Exception("the server emailed a verification code for this device")
    class InvalidCode : Exception("that verification code was not accepted")

    data class Token(val access: String, val refresh: String, val expiresAt: Long)

    class Account(val key: String?, val kdf: BitwardenCrypto.Kdf?)

    var token: Token? = null
        private set

    /** What the account's KDF is, before a password is derived with it. */
    fun prelogin(email: String): BitwardenCrypto.Kdf {
        val body = Json.stringify(mapOf("email" to email.trim()))
        val text = try {
            call("POST", "/identity/accounts/prelogin", null, body, form = false)
        } catch (e: Failure) {
            if (e.status != 404 && e.status != 405) throw e
            call("GET", "/api/accounts/prelogin?email=${encode(email.trim())}", null, null, form = false)
        }
        val json = obj(text)
        val type = int(json, "kdf", "Kdf") ?: 0
        val iterations = int(json, "kdfIterations", "KdfIterations") ?: 600_000
        val memory = int(json, "kdfMemory", "KdfMemory") ?: 0
        val parallelism = int(json, "kdfParallelism", "KdfParallelism") ?: 0
        return BitwardenCrypto.Kdf(type, iterations, memory, parallelism)
    }

    /**
     * The login itself. [passwordHash] is what [BitwardenCrypto.masterPasswordHash] made, never
     * the password. The account's protected key comes back encrypted; [BitwardenCrypto] opens it.
     */
    fun login(email: String, passwordHash: String, newDeviceOtp: String? = null): Account {
        val form = linkedMapOf(
            "grant_type" to "password",
            "username" to email.trim(),
            "password" to passwordHash,
            "scope" to "api offline_access",
            "client_id" to CLIENT_ID,
            "deviceType" to DEVICE_TYPE,
            "deviceIdentifier" to deviceId,
            "deviceName" to deviceName,
        )
        if (!newDeviceOtp.isNullOrBlank()) form["newDeviceOtp"] = newDeviceOtp.trim()
        val text = postForm("/identity/connect/token", form)
        val json = obj(text)
        val access = string(json, "access_token") ?: throw Failure(0, text, "the server did not send a token")
        val refresh = string(json, "refresh_token").orEmpty()
        val expires = (long(json, "expires_in") ?: 3600) * 1000
        token = Token(access, refresh, System.currentTimeMillis() + expires)
        return Account(string(json, "Key", "key"), null)
    }

    /** Ask the server to email another new-device verification code for this device. */
    fun resendNewDeviceOtp(email: String, passwordHash: String) {
        val body = Json.stringify(mapOf("Email" to email.trim(), "MasterPasswordHash" to passwordHash))
        call("POST", "/api/accounts/resend-new-device-otp", null, body, form = false)
    }

    fun sync(): Map<String, Any?> = obj(authorized("GET", "/api/sync?excludeDomains=true", null))

    fun createCipher(body: Map<String, Any?>): Map<String, Any?> =
        obj(authorized("POST", "/api/ciphers", Json.stringify(body)))

    fun updateCipher(id: String, body: Map<String, Any?>): Map<String, Any?> =
        obj(authorized("PUT", "/api/ciphers/$id", Json.stringify(body)))

    fun deleteCipher(id: String) {
        // Into the server's trash, as the other clients do, so a deletion can be undone there.
        try {
            authorized("PUT", "/api/ciphers/$id/delete", null)
        } catch (e: Failure) {
            if (e.status != 404 && e.status != 405) throw e
            authorized("DELETE", "/api/ciphers/$id", null)
        }
    }

    private fun authorized(method: String, path: String, body: String?): String {
        val first = token ?: throw Failure(401, "", "the account is locked")
        return try {
            call(method, path, first.access, body, form = false)
        } catch (e: Failure) {
            if (e.status != 401) throw e
            refresh()
            call(method, path, token!!.access, body, form = false)
        }
    }

    private fun refresh() {
        val current = token ?: throw Failure(401, "", "the account is locked")
        if (current.refresh.isBlank()) throw Failure(401, "", "the login has expired; unlock again")
        val text = postForm(
            "/identity/connect/token",
            mapOf(
                "grant_type" to "refresh_token",
                "client_id" to CLIENT_ID,
                "deviceType" to DEVICE_TYPE,
                "deviceIdentifier" to deviceId,
                "deviceName" to deviceName,
                "refresh_token" to current.refresh,
            ),
        )
        val json = obj(text)
        val access = string(json, "access_token") ?: throw Failure(0, text, "the server did not send a token")
        token = Token(access, string(json, "refresh_token") ?: current.refresh, System.currentTimeMillis() + (long(json, "expires_in") ?: 3600) * 1000)
    }

    private fun postForm(path: String, fields: Map<String, String>): String {
        val body = fields.entries.joinToString("&") { "${encode(it.key)}=${encode(it.value)}" }
        return call("POST", path, null, body, form = true)
    }

    private fun call(method: String, path: String, bearer: String?, body: String?, form: Boolean): String {
        val connection = (URL(server + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("Accept", "application/json")
            setRequestProperty("User-Agent", "kagi/0.2")
            // Bitwarden Cloud rejects identity calls without the client identity headers.
            setRequestProperty("Bitwarden-Client-Name", CLIENT_NAME)
            setRequestProperty("Bitwarden-Client-Version", CLIENT_VERSION)
            setRequestProperty("Device-Type", DEVICE_TYPE)
            if (bearer == null) setRequestProperty("Device-Identifier", deviceId)
            if (bearer != null) setRequestProperty("Authorization", "Bearer $bearer")
            if (body != null) {
                doOutput = true
                setRequestProperty(
                    "Content-Type",
                    if (form) "application/x-www-form-urlencoded; charset=utf-8" else "application/json; charset=utf-8",
                )
            }
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val text = (if (status in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                if (status == 400 && isNewDeviceRequired(text)) throw NewDevice()
                if (status == 400 && isInvalidNewDeviceOtp(text)) throw InvalidCode()
                if (status == 400 && (
                        text.contains("TwoFactor", ignoreCase = true) ||
                            text.contains("two factor", ignoreCase = true) ||
                            text.contains("two-step", ignoreCase = true) ||
                            text.contains("2fa", ignoreCase = true)
                        )
                ) throw TwoFactor()
                if (status == 400 && (text.contains("invalid_grant", ignoreCase = true) || text.contains("invalid username or password", ignoreCase = true))) {
                    throw WrongPassword()
                }
                throw Failure(status, text, messageOf(text) ?: "the server answered $status")
            }
            return text
        } catch (e: Failure) {
            throw e
        } catch (e: WrongPassword) {
            throw e
        } catch (e: TwoFactor) {
            throw e
        } catch (e: NewDevice) {
            throw e
        } catch (e: InvalidCode) {
            throw e
        } catch (e: IOException) {
            throw Failure(0, "", e.message ?: "the server could not be reached")
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        // Bitwarden Cloud registers "mobile" as the Android OAuth client; "android" and
        // the iOS device type are what made the token endpoint answer invalid_client.
        private const val CLIENT_ID = "mobile"
        private const val CLIENT_NAME = "mobile"
        // The identity server rejects token requests without this version header.
        private const val CLIENT_VERSION = "2026.12.0"
        private const val DEVICE_TYPE = "0" // DeviceType.Android

        /** A server address as a person types it: no trailing slash, https unless they said otherwise. */
        fun normalizeServer(input: String): String {
            var s = input.trim().trimEnd('/')
            if (s.isEmpty()) return s
            if (!s.startsWith("http://", true) && !s.startsWith("https://", true)) s = "https://$s"
            return s
        }

        fun messageOf(body: String): String? = runCatching {
            val m = Json.parseObject(body)
            val model = (m["ErrorModel"] ?: m["errorModel"]) as? Map<*, *>
            val modelMessage = (model?.get("Message") ?: model?.get("message")) as? String
            modelMessage ?: (m["error_description"] ?: m["message"] ?: m["Message"] ?: m["error"]) as? String
        }.getOrNull()

        private fun errorTexts(body: String): List<String> = runCatching {
            val m = Json.parseObject(body)
            val model = (m["ErrorModel"] ?: m["errorModel"]) as? Map<*, *>
            listOfNotNull(
                model?.get("Message") as? String,
                model?.get("message") as? String,
                m["error_description"] as? String,
                m["message"] as? String,
                m["Message"] as? String,
                m["error"] as? String,
            )
        }.getOrDefault(emptyList())

        private fun isNewDeviceRequired(body: String): Boolean =
            errorTexts(body).any { it.trim().equals("new device verification required", ignoreCase = true) }

        private fun isInvalidNewDeviceOtp(body: String): Boolean =
            errorTexts(body).any { it.contains("invalid new device otp", ignoreCase = true) }

        private fun encode(s: String): String = URLEncoder.encode(s, "UTF-8")

        @Suppress("UNCHECKED_CAST")
        fun obj(text: String): Map<String, Any?> = Json.parse(text) as? Map<String, Any?>
            ?: throw Failure(0, text, "the server sent something other than a JSON object")

        fun string(map: Map<String, Any?>, vararg keys: String): String? =
            keys.firstNotNullOfOrNull { map[it] as? String }

        fun int(map: Map<String, Any?>, vararg keys: String): Int? =
            keys.firstNotNullOfOrNull { (map[it] as? Number)?.toInt() }

        fun long(map: Map<String, Any?>, vararg keys: String): Long? =
            keys.firstNotNullOfOrNull { (map[it] as? Number)?.toLong() }

        fun bool(map: Map<String, Any?>, vararg keys: String): Boolean? =
            keys.firstNotNullOfOrNull { map[it] as? Boolean }

        @Suppress("UNCHECKED_CAST")
        fun list(map: Map<String, Any?>, key: String): List<Any?> = map[key] as? List<Any?> ?: emptyList()

        @Suppress("UNCHECKED_CAST")
        fun map(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>
    }
}
