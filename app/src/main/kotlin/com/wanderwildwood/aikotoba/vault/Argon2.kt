package com.wanderwildwood.aikotoba.vault

import com.lambdapioneer.argon2kt.Argon2Kt
import com.lambdapioneer.argon2kt.Argon2Mode
import com.lambdapioneer.argon2kt.Argon2Version
import com.ok1cdj.kauth.core.VaultCrypto

/**
 * The reference Argon2 in C (Argon2Kt), used both for a Bitwarden account that chose Argon2id
 * and for kAuth's encrypted backups. Nothing here computes Argon2 itself.
 *
 * A vault tuned on a computer is slow in pure Kotlin on a phone's small cores; the C code is
 * several times quicker on one core and uses every lane the parameters ask for.
 */
object Argon2 {

    val engine by lazy { Argon2Kt() }

    fun id(password: ByteArray, salt: ByteArray, iterations: Int, memoryKiB: Int, parallelism: Int): ByteArray =
        engine.hash(
            mode = Argon2Mode.ARGON2_ID,
            password = password,
            salt = salt,
            tCostInIterations = iterations,
            mCostInKibibyte = memoryKiB,
            parallelism = parallelism,
            hashLengthInBytes = 32,
            version = Argon2Version.V13,
        ).rawHashAsByteArray()

    /** kAuth's backups use Argon2id; they get the same native code. */
    fun installForKauth() {
        VaultCrypto.argon2id = { password, salt, params ->
            id(
                password = password,
                salt = salt,
                iterations = params.iterations,
                memoryKiB = params.memoryKib,
                parallelism = params.parallelism,
            )
        }
    }
}
