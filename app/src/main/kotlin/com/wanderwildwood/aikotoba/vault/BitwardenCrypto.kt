package com.wanderwildwood.aikotoba.vault

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The cryptography a Bitwarden/Vaultwarden account uses, without any of the server's code.
 *
 * The master password is stretched into a 256-bit master key, first salted with the account's
 * email address. A second, one-iteration PBKDF2 of that key is what the server sees, and the key
 * itself is expanded with HKDF into the 512-bit key that protects the account's random
 * symmetric key. Everything in the vault is encrypted with that symmetric key.
 *
 * The formats are the ones the Bitwarden clients write: an `EncString` is
 * `2.<iv>|<ciphertext>|<hmac>` in base64, AES-256-CBC with an HMAC-SHA256 over the IV and the
 * ciphertext. Type `0` is the older form with no HMAC and is still read.
 */
object BitwardenCrypto {

    const val TYPE_AES_CBC256 = 0
    const val TYPE_AES_CBC256_HMAC = 2

    /** A 256-bit AES key, or a 512-bit AES key with its own HMAC key. */
    class SymmetricKey(val enc: ByteArray, val mac: ByteArray?) {
        val bytes: ByteArray get() = if (mac == null) enc else enc + mac

        companion object {
            fun of(bytes: ByteArray): SymmetricKey = when (bytes.size) {
                32 -> SymmetricKey(bytes, null)
                64 -> SymmetricKey(bytes.copyOfRange(0, 32), bytes.copyOfRange(32, 64))
                else -> throw IllegalArgumentException("a key is 32 or 64 bytes, not ${bytes.size}")
            }
        }
    }

    /**
     * What the server says about the account's KDF. [type] is 0 for PBKDF2-SHA256 and 1 for
     * Argon2id; [memory] is in MiB, as the server reports it.
     */
    data class Kdf(val type: Int, val iterations: Int, val memory: Int = 0, val parallelism: Int = 0) {
        val argon2: Boolean get() = type == 1
    }

    /**
     * The JVM has no native Argon2, so tests replace this. On the phone the reference C
     * implementation in Argon2Kt does the work; some vaults are tuned for a desktop and this
     * keeps an unlock in seconds rather than tens of seconds.
     */
    var argon2id: ((password: ByteArray, salt: ByteArray, iterations: Int, memoryKiB: Int, parallelism: Int) -> ByteArray)? = null

    /** The 256-bit master key. The email is trimmed and lowercased, as every client does. */
    fun masterKey(password: String, email: String, kdf: Kdf): ByteArray {
        val salt = email.trim().lowercase().toByteArray(Charsets.UTF_8)
        return if (kdf.argon2) {
            // Bitwarden's Argon2 salt is the SHA-256 of the email, not the email itself.
            argon2(sha256(salt), kdf, password.toByteArray(Charsets.UTF_8))
        } else {
            pbkdf2(password.toByteArray(Charsets.UTF_8), salt, kdf.iterations, 32)
        }
    }

    /** What goes to the server instead of the password: PBKDF2(master key, password, 1). */
    fun masterPasswordHash(masterKey: ByteArray, password: String): String =
        base64(pbkdf2(masterKey, password.toByteArray(Charsets.UTF_8), 1, 32))

    /** The 512-bit key that protects the account's symmetric key. */
    fun stretched(masterKey: ByteArray): SymmetricKey {
        val enc = hkdfExpand(masterKey, "enc", 32)
        val mac = hkdfExpand(masterKey, "mac", 32)
        return SymmetricKey(enc, mac)
    }

    /** A new random 512-bit item key, which is wrapped with the account key. */
    fun newKey(): SymmetricKey = SymmetricKey.of(randomBytes(64))

    fun encrypt(plain: String, key: SymmetricKey): String = base64Encrypt(plain.toByteArray(Charsets.UTF_8), key)

    fun encryptRaw(plain: ByteArray, key: SymmetricKey): String = base64Encrypt(plain, key)

    fun decrypt(enc: String?, key: SymmetricKey): String =
        decryptRaw(enc, key).toString(Charsets.UTF_8)

    fun decryptRaw(enc: String?, key: SymmetricKey): ByteArray {
        if (enc.isNullOrBlank()) return ByteArray(0)
        val dot = enc.indexOf('.')
        require(dot > 0) { "not an encrypted value" }
        val type = enc.substring(0, dot).toIntOrNull() ?: throw IllegalArgumentException("unknown encryption type")
        val parts = enc.substring(dot + 1).split('|')
        return when (type) {
            TYPE_AES_CBC256 -> {
                require(parts.size == 2) { "a type 0 value has an IV and data" }
                cbc(Cipher.DECRYPT_MODE, base64(parts[0]), key.enc, base64(parts[1]))
            }
            TYPE_AES_CBC256_HMAC -> {
                require(parts.size == 3) { "a type 2 value has an IV, data and MAC" }
                val iv = base64(parts[0])
                val data = base64(parts[1])
                val macKey = key.mac ?: throw IllegalArgumentException("this key cannot check an HMAC")
                check(MessageDigest.isEqual(hmac(macKey, iv + data), base64(parts[2]))) { "the encrypted value was changed" }
                cbc(Cipher.DECRYPT_MODE, iv, key.enc, data)
            }
            else -> throw IllegalArgumentException("encryption type $type is not supported")
        }
    }

    private fun base64Encrypt(plain: ByteArray, key: SymmetricKey): String {
        val iv = randomBytes(16)
        val data = cbc(Cipher.ENCRYPT_MODE, iv, key.enc, plain)
        return if (key.mac == null) {
            "0.${base64(iv)}|${base64(data)}"
        } else {
            "2.${base64(iv)}|${base64(data)}|${base64(hmac(key.mac, iv + data))}"
        }
    }

    private fun cbc(mode: Int, iv: ByteArray, key: ByteArray, input: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return cipher.doFinal(input)
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** RFC 5869 HKDF-Expand with SHA-256; Bitwarden passes the master key as the PRK. */
    fun hkdfExpand(prk: ByteArray, info: String, length: Int): ByteArray {
        require(length in 1..255 * 32) { "HKDF length out of range" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(prk, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            mac.update(block)
            mac.update(info.toByteArray(Charsets.UTF_8))
            mac.update(counter.toByte())
            block = mac.doFinal()
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    /** PBKDF2-HMAC-SHA256 over raw bytes, so a master key can be used as the password. */
    fun pbkdf2(password: ByteArray, salt: ByteArray, iterations: Int, length: Int): ByteArray {
        require(iterations > 0) { "iterations must be positive" }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(password, "HmacSHA256"))
        val out = ByteArrayOutputStream()
        var block = 1
        while (out.size() < length) {
            val counter = byteArrayOf(
                (block ushr 24).toByte(),
                (block ushr 16).toByte(),
                (block ushr 8).toByte(),
                block.toByte(),
            )
            var u = mac.doFinal(salt + counter)
            val t = u.copyOf()
            repeat(iterations - 1) {
                u = mac.doFinal(u)
                for (i in t.indices) t[i] = (t[i].toInt() xor u[i].toInt()).toByte()
            }
            out.write(t)
            block++
        }
        return out.toByteArray().copyOf(length)
    }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also { SecureRandom().nextBytes(it) }

    private fun argon2(salt: ByteArray, kdf: Kdf, password: ByteArray): ByteArray =
        (argon2id ?: { p: ByteArray, s: ByteArray, i: Int, m: Int, par: Int ->
            Argon2.id(
                password = p,
                salt = s,
                iterations = i,
                memoryKiB = m,
                parallelism = par,
            )
        })(password, salt, kdf.iterations, kdf.memory * 1024, kdf.parallelism)

    private fun base64(bytes: ByteArray): String = Base64.getEncoder().encodeToString(bytes)

    private fun base64(text: String): ByteArray = Base64.getDecoder().decode(text)
}
