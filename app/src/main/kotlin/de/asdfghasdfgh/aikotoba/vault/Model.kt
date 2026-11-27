package de.asdfghasdfgh.aikotoba.vault

import de.asdfghasdfgh.aikotoba.otp.OtpField
import de.asdfghasdfgh.aikotoba.otp.OtpSpec
import java.util.UUID

/** One entry as the screens show it. */
data class Item(
    val uuid: UUID,
    val title: String,
    val username: String,
    val url: String,
    val notes: String,
    /** Where it sits, the folder's name; empty when it is not in one. */
    val group: String,
    val otp: OtpSpec?,
    val hasPassword: Boolean,
    /** Every other field, by name: what autofill matching reads, and what is kept on edit. */
    val extra: Map<String, String>,
    /** Every address the entry names, including `androidapp://` claims, in the server's order. */
    val uris: List<String> = listOf(url),
) {
    /** The name to list it under: the title, or failing that whatever else it has. */
    val label: String get() = title.ifBlank { username.ifBlank { url } }
}

/** What an edit screen hands back. [otp] is an `otpauth://` link, or empty for none. */
data class Draft(
    val title: String,
    val username: String,
    val password: String,
    val url: String,
    val notes: String,
    val otp: String,
)

/** One of an item's custom fields, with the kind the server knows it by. */
data class CipherField(
    val name: String,
    var value: String,
    val type: Int,
    val linkedId: Int?,
)

/** One address and the kind of match Bitwarden uses for it; null is the default. */
data class CipherUri(
    var value: String,
    val match: Int?,
)

/**
 * One login in the account, decrypted. The encrypted form the server keeps is rebuilt from this
 * on every change, so what this app does not show still goes back unharmed.
 */
class Cipher(
    var uuid: UUID,
    var serverId: String,
    var folderId: String?,
    var favorite: Boolean,
    var reprompt: Int,
    var itemKey: BitwardenCrypto.SymmetricKey,
    /** The item key as wrapped for the account, or null when the account key encrypts the fields. */
    var keyEnc: String?,
    var name: String,
    var username: String,
    var password: String,
    var totp: String,
    var notes: String,
    val uris: MutableList<CipherUri>,
    val fields: MutableList<CipherField>,
    /** The item as the server last sent it, for the parts this app does not edit. */
    private val raw: Map<String, Any?> = emptyMap(),
) {

    fun item(folder: String): Item {
        val addresses = uris.map { it.value }.filter { it.isNotBlank() }
        val web = addresses.firstOrNull { !it.startsWith(APP_SCHEME, ignoreCase = true) }
        return Item(
            uuid = uuid,
            title = name,
            username = username,
            url = web ?: "",
            notes = notes,
            group = folder,
            otp = OtpField.fromBitwarden(totp, name, username),
            hasPassword = password.isNotEmpty(),
            extra = fields.filter { it.name.isNotBlank() }.associate { it.name to it.value },
            uris = addresses,
        )
    }

    /** What to PUT or POST: every part this app knows, plus the parts it only carries. */
    fun body(userId: String): Map<String, Any?> {
        val oldLogin = BitwardenClient.map(raw["login"]).orEmpty()
        val login = LinkedHashMap<String, Any?>()
        login["username"] = encOrNull(username)
        login["password"] = encOrNull(password)
        login["totp"] = encOrNull(totp)
        login["uris"] = uris.filter { it.value.isNotBlank() }
            .map { linkedMapOf("uri" to enc(it.value), "match" to it.match) }
        oldLogin["fido2Credentials"]?.let { login["fido2Credentials"] = it }
        oldLogin["passwordRevisionDate"]?.let { login["passwordRevisionDate"] = it }

        val body = LinkedHashMap<String, Any?>()
        body["type"] = 1
        body["name"] = enc(name)
        body["notes"] = encOrNull(notes)
        body["folderId"] = folderId
        body["favorite"] = favorite
        body["reprompt"] = reprompt
        body["organizationId"] = raw["organizationId"]
        // Newer Vaultwarden requires the acting user's id here; without it the
        // JSON guard rejects the cipher with "missing field `encryptedFor`".
        body["encryptedFor"] = userId
        body["key"] = keyEnc
        body["login"] = login
        body["fields"] = fields.map {
            linkedMapOf(
                "name" to enc(it.name),
                "value" to encOrNull(it.value),
                "type" to it.type,
                "linkedId" to it.linkedId,
            )
        }
        raw["passwordHistory"]?.let { body["passwordHistory"] = it }
        raw["collectionIds"]?.let { body["collectionIds"] = it }
        return body
    }

    fun addUri(address: String) {
        if (uris.none { it.value.equals(address, ignoreCase = true) }) uris.add(CipherUri(address, null))
    }

    /** A copy to change, so a failed request leaves the open vault exactly as it was. */
    fun copyForChange(): Cipher = Cipher(
        uuid = uuid,
        serverId = serverId,
        folderId = folderId,
        favorite = favorite,
        reprompt = reprompt,
        itemKey = itemKey,
        keyEnc = keyEnc,
        name = name,
        username = username,
        password = password,
        totp = totp,
        notes = notes,
        uris = uris.map { it.copy() }.toMutableList(),
        fields = fields.map { it.copy() }.toMutableList(),
        raw = raw,
    )

    companion object {
        const val APP_SCHEME = "androidapp://"

        /** One login from the server's JSON, or null when it is not a login or cannot be read. */
        fun fromSync(json: Map<String, Any?>, userKey: BitwardenCrypto.SymmetricKey): Cipher? {
            val type = BitwardenClient.int(json, "type") ?: return null
            if (type != 1) return null
            if (json["deletedDate"] is String) return null
            val id = BitwardenClient.string(json, "id") ?: return null
            return runCatching {
                val keyEnc = BitwardenClient.string(json, "key")?.takeIf { it.isNotBlank() }
                val itemKey = if (keyEnc == null) userKey
                else BitwardenCrypto.SymmetricKey.of(BitwardenCrypto.decryptRaw(keyEnc, userKey))
                val login = BitwardenClient.map(json["login"]).orEmpty()
                Cipher(
                    uuid = runCatching { UUID.fromString(id) }.getOrElse { UUID.nameUUIDFromBytes(id.toByteArray()) },
                    serverId = id,
                    folderId = BitwardenClient.string(json, "folderId"),
                    favorite = BitwardenClient.bool(json, "favorite") ?: false,
                    reprompt = BitwardenClient.int(json, "reprompt") ?: 0,
                    itemKey = itemKey,
                    keyEnc = keyEnc,
                    name = BitwardenCrypto.decrypt(BitwardenClient.string(json, "name"), itemKey),
                    username = BitwardenCrypto.decrypt(BitwardenClient.string(login, "username"), itemKey),
                    password = BitwardenCrypto.decrypt(BitwardenClient.string(login, "password"), itemKey),
                    totp = BitwardenCrypto.decrypt(BitwardenClient.string(login, "totp"), itemKey),
                    notes = BitwardenCrypto.decrypt(BitwardenClient.string(json, "notes"), itemKey),
                    uris = BitwardenClient.list(login, "uris").mapNotNull { u ->
                        val m = BitwardenClient.map(u) ?: return@mapNotNull null
                        val value = BitwardenCrypto.decrypt(BitwardenClient.string(m, "uri"), itemKey)
                        if (value.isBlank()) null else CipherUri(value, BitwardenClient.int(m, "match"))
                    }.toMutableList(),
                    fields = BitwardenClient.list(json, "fields").mapNotNull { f ->
                        val m = BitwardenClient.map(f) ?: return@mapNotNull null
                        val fieldName = BitwardenCrypto.decrypt(BitwardenClient.string(m, "name"), itemKey)
                        if (fieldName.isBlank()) null
                        else CipherField(
                            name = fieldName,
                            value = BitwardenCrypto.decrypt(BitwardenClient.string(m, "value"), itemKey),
                            type = BitwardenClient.int(m, "type") ?: 0,
                            linkedId = BitwardenClient.int(m, "linkedId"),
                        )
                    }.toMutableList(),
                    raw = json,
                )
            }.getOrNull()
        }
    }

    private fun enc(value: String): String = BitwardenCrypto.encrypt(value, itemKey)

    private fun encOrNull(value: String): String? = if (value.isEmpty()) null else enc(value)
}

/**
 * The account's decrypted logins and folders, and the calls that change them. Immutable from the
 * outside: every change comes back as a new [Vault], so the screens see a new state.
 */
class Vault(
    val client: BitwardenClient,
    val userKey: BitwardenCrypto.SymmetricKey,
    val ciphers: List<Cipher>,
    val folders: Map<String, String>,
    /** The account's user id, sent as `encryptedFor` on every cipher write. */
    val userId: String,
) {

    val items: List<Item> by lazy {
        ciphers.map { it.item(folders[it.folderId].orEmpty()) }
            .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
    }

    fun password(uuid: UUID): String = ciphers.firstOrNull { it.uuid == uuid }?.password.orEmpty()

    fun cipher(uuid: UUID): Cipher? = ciphers.firstOrNull { it.uuid == uuid }

    /** A new login in the account's root folder. */
    fun add(draft: Draft): Vault {
        val key = BitwardenCrypto.newKey()
        val cipher = Cipher(
            uuid = UUID.randomUUID(),
            serverId = "",
            folderId = null,
            favorite = false,
            reprompt = 0,
            itemKey = key,
            keyEnc = BitwardenCrypto.encryptRaw(key.bytes, userKey),
            name = draft.title.trim(),
            username = draft.username.trim(),
            password = draft.password,
            totp = draft.otp.trim(),
            notes = draft.notes,
            uris = mutableListOf<CipherUri>(),
            fields = mutableListOf(),
        )
        applyDraft(cipher, draft)
        val answer = client.createCipher(cipher.body(userId))
        val id = BitwardenClient.string(answer, "id") ?: throw BitwardenClient.Failure(0, "", "the server did not name the new item")
        val made = Cipher.fromSync(answer, userKey) ?: run {
            cipher.serverId = id
            cipher.uuid = runCatching { UUID.fromString(id) }.getOrElse { UUID.nameUUIDFromBytes(id.toByteArray()) }
            cipher
        }
        return Vault(client, userKey, ciphers + made, folders, userId)
    }

    fun update(uuid: UUID, draft: Draft): Vault {
        val current = cipher(uuid) ?: throw BitwardenClient.Failure(0, "", "the item is no longer in the vault")
        val changed = current.copyForChange()
        applyDraft(changed, draft)
        client.updateCipher(current.serverId, changed.body(userId))
        return replace(changed)
    }

    fun setOtp(uuid: UUID, link: String): Vault {
        val current = cipher(uuid) ?: throw BitwardenClient.Failure(0, "", "the item is no longer in the vault")
        val changed = current.copyForChange().also { it.totp = link }
        client.updateCipher(current.serverId, changed.body(userId))
        return replace(changed)
    }

    /** Add an address (usually an `androidapp://` claim) and keep it on the server. */
    fun addUri(uuid: UUID, address: String): Vault {
        val current = cipher(uuid) ?: throw BitwardenClient.Failure(0, "", "the item is no longer in the vault")
        val changed = current.copyForChange().also { it.addUri(address) }
        client.updateCipher(current.serverId, changed.body(userId))
        return replace(changed)
    }

    private fun replace(changed: Cipher): Vault =
        Vault(client, userKey, ciphers.map { if (it.uuid == changed.uuid) changed else it }, folders, userId)

    fun delete(uuid: UUID): Vault {
        val current = cipher(uuid) ?: return this
        client.deleteCipher(current.serverId)
        return Vault(client, userKey, ciphers.filterNot { it.uuid == uuid }, folders, userId)
    }

    private fun applyDraft(cipher: Cipher, draft: Draft) {
        cipher.name = draft.title.trim()
        cipher.username = draft.username.trim()
        cipher.password = draft.password
        cipher.notes = draft.notes
        cipher.totp = draft.otp.trim()
        val old = cipher.uris.toList()
        val claims = old.filter { it.value.startsWith(Cipher.APP_SCHEME, ignoreCase = true) }
        val others = old.filterNot { it.value.startsWith(Cipher.APP_SCHEME, ignoreCase = true) }
        val address = draft.url.trim()
        cipher.uris.clear()
        if (address.isNotEmpty()) {
            // The address typed takes the place of the first web address; its old match kind stays.
            cipher.uris.add(CipherUri(address, others.firstOrNull()?.match))
        }
        cipher.uris.addAll(others.drop(1))
        cipher.uris.addAll(claims)
    }

    companion object {
        fun fromSync(json: Map<String, Any?>, userKey: BitwardenCrypto.SymmetricKey, client: BitwardenClient): Vault {
            val folders = BitwardenClient.list(json, "folders").mapNotNull { f ->
                val m = BitwardenClient.map(f) ?: return@mapNotNull null
                val id = BitwardenClient.string(m, "id") ?: return@mapNotNull null
                id to BitwardenCrypto.decrypt(BitwardenClient.string(m, "name"), userKey)
            }.toMap()
            val ciphers = BitwardenClient.list(json, "ciphers").mapNotNull { c ->
                BitwardenClient.map(c)?.let { Cipher.fromSync(it, userKey) }
            }
            val userId = BitwardenClient.map(json["profile"])
                ?.let { BitwardenClient.string(it, "id") }
                .orEmpty()
            return Vault(client, userKey, ciphers, folders, userId)
        }
    }
}
