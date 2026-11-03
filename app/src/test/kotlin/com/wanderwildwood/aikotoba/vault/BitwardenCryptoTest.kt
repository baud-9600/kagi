package com.wanderwildwood.aikotoba.vault

import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import java.util.Base64

/**
 * Against the test vectors in Bitwarden's own SDK, so the keys this derives are the keys a
 * Bitwarden/Vaultwarden server and its other clients expect, not merely self-consistent.
 */
class BitwardenCryptoTest {

    private fun bytes(vararg values: Int): ByteArray = ByteArray(values.size) { values[it].toByte() }

    companion object {
        @JvmStatic
        @BeforeAll
        fun installArgon2() {
            // The phone uses Argon2Kt; the JVM has no native Argon2, so the tests use BouncyCastle.
            BitwardenCrypto.argon2id = { password, salt, iterations, memoryKiB, parallelism ->
                val gen = Argon2BytesGenerator()
                gen.init(
                    Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                        .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                        .withIterations(iterations)
                        .withMemoryAsKB(memoryKiB)
                        .withParallelism(parallelism)
                        .withSalt(salt)
                        .build(),
                )
                ByteArray(32).also { gen.generateBytes(password, it) }
            }
        }
    }

    @Test
    fun `PBKDF2 master password hash matches Bitwarden's vector`() {
        val kdf = BitwardenCrypto.Kdf(type = 0, iterations = 100_000)
        for (email in listOf("test@bitwarden.com", "TEST@bitwarden.com", " test@bitwarden.com")) {
            val master = BitwardenCrypto.masterKey("asdfasdf", email, kdf)
            assertEquals("wmyadRMyBZOH7P/a/ucTCbSghKgdzDpPqUnu/DAVtSw=", BitwardenCrypto.masterPasswordHash(master, "asdfasdf"))
        }
    }

    @Test
    fun `Argon2id master password hash matches Bitwarden's vector`() {
        val kdf = BitwardenCrypto.Kdf(type = 1, iterations = 4, memory = 32, parallelism = 2)
        val master = BitwardenCrypto.masterKey("asdfasdf", "test_salt", kdf)
        assertEquals("PR6UjYmjmppTYcdyTiNbAhPJuQQOmynKbdEl1oyi/iQ=", BitwardenCrypto.masterPasswordHash(master, "asdfasdf"))
    }

    @Test
    fun `HKDF stretching matches Bitwarden's vector`() {
        val master = bytes(
            31, 79, 104, 226, 150, 71, 177, 90, 194, 80, 172, 209, 17, 129, 132, 81,
            138, 167, 69, 167, 254, 149, 2, 27, 39, 197, 64, 42, 22, 195, 86, 75,
        )
        val stretched = BitwardenCrypto.stretched(master)
        assertArrayEquals(
            bytes(
                111, 31, 178, 45, 238, 152, 37, 114, 143, 215, 124, 83, 135, 173, 195, 23,
                142, 134, 120, 249, 61, 132, 163, 182, 113, 197, 189, 204, 188, 21, 237, 96,
            ),
            stretched.enc,
        )
        assertArrayEquals(
            bytes(
                221, 127, 206, 234, 101, 27, 202, 38, 86, 52, 34, 28, 78, 28, 185, 16,
                48, 61, 127, 166, 209, 247, 194, 87, 232, 26, 48, 85, 193, 249, 179, 155,
            ),
            stretched.mac,
        )
    }

    @Test
    fun `decrypts the old key format in Bitwarden's vector`() {
        val key = BitwardenCrypto.SymmetricKey.of(Base64.getDecoder().decode("hvBMMb1t79YssFZkpetYsM3deyVuQv4r88Uj9gvYe08="))
        val plain = BitwardenCrypto.decryptRaw(
            "0.tn/heK4HLbbEe+yEkC+kvw==|8QM94f7aVTtjm/bmvRdVxOxiLiiZtHYYO7+oBdjFCkilncesx0iVrXPl+tMKqW+Jo7+FtZdPNsTrL6RdoG7i5QbCRVwK+9010+xm7MTQY8s=",
            key,
        )
        assertArrayEquals(
            bytes(
                116, 170, 187, 43, 80, 212, 193, 202, 234, 181, 57, 66, 151, 249, 59, 47,
                70, 16, 57, 4, 170, 78, 85, 241, 152, 232, 91, 57, 9, 87, 209, 245,
                40, 245, 106, 140, 2, 225, 138, 213, 98, 223, 92, 168, 135, 208, 22, 194,
                31, 21, 178, 252, 203, 198, 35, 174, 53, 218, 254, 151, 235, 57, 7, 98,
            ),
            plain,
        )
    }

    @Test
    fun `encrypts and decrypts a field, and refuses a changed one`() {
        val key = BitwardenCrypto.newKey()
        val enc = BitwardenCrypto.encrypt("correct horse battery staple", key)
        assertEquals("correct horse battery staple", BitwardenCrypto.decrypt(enc, key))
        val parts = enc.split('|')
        val changed = parts[0] + "|" + parts[1].replaceRange(0, 4, "AAAA") + "|" + parts[2]
        assertThrows(IllegalStateException::class.java) { BitwardenCrypto.decrypt(changed, key) }
    }

    @Test
    fun `a key is 32 or 64 bytes`() {
        BitwardenCrypto.SymmetricKey.of(ByteArray(32))
        BitwardenCrypto.SymmetricKey.of(ByteArray(64))
        assertThrows(IllegalArgumentException::class.java) { BitwardenCrypto.SymmetricKey.of(ByteArray(16)) }
    }
}
