package de.asdfghasdfgh.kagi.vault

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/** Reading and rebuilding one login the way the server stores it. */
class BitwardenModelTest {

    private val client = BitwardenClient("https://vault.example.org", "device")
    private val userKey = BitwardenCrypto.newKey()
    private val itemKey = BitwardenCrypto.newKey()

    private fun e(value: String) = BitwardenCrypto.encrypt(value, itemKey)

    private fun cipherJson(id: String = UUID.randomUUID().toString()): Map<String, Any?> = mapOf(
        "id" to id,
        "type" to 1,
        "name" to e("Example Mail"),
        "notes" to e("A note"),
        "folderId" to "f1",
        "favorite" to true,
        "reprompt" to 1,
        "key" to BitwardenCrypto.encryptRaw(itemKey.bytes, userKey),
        "login" to mapOf(
            "username" to e("ada@example.org"),
            "password" to e("s3cret"),
            "totp" to e("otpauth://totp/Example:ada?secret=JBSWY3DPEHPK3PXP"),
            "uris" to listOf(
                mapOf("uri" to e("https://mail.example.org")),
                mapOf("uri" to e("androidapp://com.example.mail")),
            ),
            "fido2Credentials" to listOf(mapOf("credentialId" to "keep-me")),
        ),
        "fields" to listOf(
            mapOf("name" to e("KP2A_URL_1"), "value" to e("androidapp://com.example.other"), "type" to 0),
        ),
    )

    private fun sync(vararg ciphers: Map<String, Any?>): Map<String, Any?> = mapOf(
        "folders" to listOf(mapOf("id" to "f1", "name" to BitwardenCrypto.encrypt("Email", userKey))),
        "ciphers" to ciphers.toList(),
    )

    @Test
    fun `a synced login becomes the item the screens show`() {
        val vault = Vault.fromSync(sync(cipherJson()), userKey, client)
        val item = vault.items.single()
        assertEquals("Example Mail", item.title)
        assertEquals("ada@example.org", item.username)
        assertEquals("A note", item.notes)
        assertEquals("Email", item.group)
        assertEquals("https://mail.example.org", item.url)
        assertEquals("androidapp://com.example.mail", item.uris[1])
        assertTrue(item.hasPassword)
        assertNotNull(item.otp)
        assertEquals("androidapp://com.example.other", item.extra["KP2A_URL_1"])
        assertEquals("s3cret", vault.password(item.uuid))
    }

    @Test
    fun `a changed login rebuilds to the same fields, keeping what this app does not edit`() {
        val vault = Vault.fromSync(sync(cipherJson()), userKey, client)
        val cipher = vault.cipher(vault.items.single().uuid)!!
        cipher.name = "Changed"
        cipher.password = "new-pass"
        cipher.addUri("androidapp://com.example.third")
        val body = cipher.body("user-id") + mapOf("id" to cipher.serverId)
        val again = Cipher.fromSync(body, userKey)!!
        assertEquals("Changed", again.name)
        assertEquals("new-pass", again.password)
        assertEquals("ada@example.org", again.username)
        assertEquals("androidapp://com.example.third", again.uris.last().value)
        assertEquals(1, again.reprompt)
        assertTrue(again.favorite)
        @Suppress("UNCHECKED_CAST")
        val login = again.body("user-id")["login"] as Map<String, Any?>
        assertNotNull(login["fido2Credentials"])
    }

    @Test
    fun `a torn or foreign encrypted field is left out rather than shown wrong`() {
        val broken = cipherJson().toMutableMap().apply { put("name", "2.not|base64|at all") }
        val vault = Vault.fromSync(sync(broken), userKey, client)
        assertTrue(vault.items.isEmpty())
    }

    @Test
    fun `a bare totp secret is a code, and a note is not a login`() {
        val json = cipherJson().toMutableMap().apply {
            @Suppress("UNCHECKED_CAST")
            val login = this["login"] as MutableMap<String, Any?>
            login["totp"] = e("JBSWY3DPEHPK3PXP")
        }
        val item = Vault.fromSync(sync(json), userKey, client).items.single()
        assertNotNull(item.otp)
        assertEquals("Example Mail", item.otp!!.account.issuer)

        val note = mapOf("id" to UUID.randomUUID().toString(), "type" to 2, "name" to e("Note"))
        assertTrue(Vault.fromSync(sync(note), userKey, client).items.isEmpty())
    }

    @Test
    fun `a server address without a scheme becomes https`() {
        assertEquals("https://vault.example.org", BitwardenClient.normalizeServer(" vault.example.org/ "))
        assertEquals("http://192.168.1.2:8000", BitwardenClient.normalizeServer("http://192.168.1.2:8000/"))
        assertEquals("https://vault.example.org/bitwarden", BitwardenClient.normalizeServer("https://vault.example.org/bitwarden/"))
    }

    @Test
    fun `an item without a web address still has its app claim`() {
        val json = cipherJson().toMutableMap().apply {
            @Suppress("UNCHECKED_CAST")
            val login = this["login"] as MutableMap<String, Any?>
            login["uris"] = listOf(mapOf("uri" to e("androidapp://com.example.mail")))
        }
        val item = Vault.fromSync(sync(json), userKey, client).items.single()
        assertEquals("", item.url)
        assertEquals(listOf("androidapp://com.example.mail"), item.uris)
    }
}
