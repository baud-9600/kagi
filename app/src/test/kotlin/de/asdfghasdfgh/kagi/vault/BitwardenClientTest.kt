package de.asdfghasdfgh.kagi.vault

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.Collections

/**
 * The HTTP contract with Bitwarden's identity and API servers: the mobile client identity
 * headers, Android device fields, new-device email verification and token refresh.
 */
class BitwardenClientTest {

    private data class Reply(val status: Int, val body: String = "")

    private data class Recorded(
        val method: String,
        val path: String,
        val headers: Map<String, String>,
        val body: String,
    ) {
        fun form(): Map<String, String> = body.split('&').filter { it.isNotEmpty() }.associate { pair ->
            val (key, value) = pair.split('=', limit = 2).let { it[0] to it.getOrElse(1) { "" } }
            URLDecoder.decode(key, "UTF-8") to URLDecoder.decode(value, "UTF-8")
        }
    }

    private lateinit var socket: ServerSocket
    private lateinit var thread: Thread
    private lateinit var url: String
    private val requests: MutableList<Recorded> = Collections.synchronizedList(mutableListOf())
    private var respond: (Recorded) -> Reply = { Reply(404, "{}") }

    @BeforeEach
    fun start() {
        socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        thread = Thread({
            try {
                while (!socket.isClosed) {
                    val connection = try { socket.accept() } catch (_: IOException) { break }
                    try {
                        connection.use(::handle)
                    } catch (_: IOException) {
                        // The client may close a connection without waiting for the answer.
                    }
                }
            } catch (_: IOException) {
            }
        }, "mock-bitwarden").apply { isDaemon = true; start() }
        url = "http://127.0.0.1:${socket.localPort}"
    }

    @AfterEach
    fun stop() {
        socket.close()
        thread.join(2_000)
    }

    private fun readLine(input: InputStream): String? {
        val line = ByteArrayOutputStream()
        while (true) {
            val b = input.read()
            if (b == -1) return if (line.size() == 0) null else line.toString(Charsets.UTF_8.name())
            if (b == '\n'.code) break
            if (b != '\r'.code) line.write(b)
        }
        return line.toString(Charsets.UTF_8.name())
    }

    private fun handle(connection: Socket) {
        val input = connection.getInputStream()
        val requestLine = readLine(input) ?: return
        val (method, path) = requestLine.split(' ').let { it[0] to it.getOrElse(1) { "/" } }
        val headers = mutableMapOf<String, String>()
        while (true) {
            val line = readLine(input) ?: break
            if (line.isEmpty()) break
            val colon = line.indexOf(':')
            if (colon > 0) {
                val name = line.substring(0, colon).trim().lowercase()
                val value = line.substring(colon + 1).trim()
                headers[name] = headers[name]?.let { "$it,$value" } ?: value
            }
        }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val bytes = ByteArray(length)
        var read = 0
        while (read < length) {
            val n = input.read(bytes, read, length - read)
            if (n < 0) break
            read += n
        }
        val recorded = Recorded(method, path, headers, String(bytes, 0, read, Charsets.UTF_8))
        requests += recorded
        val reply = respond(recorded)
        val body = reply.body.toByteArray(Charsets.UTF_8)
        val reason = when (reply.status) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            404 -> "Not Found"
            else -> "Response"
        }
        val head = "HTTP/1.1 ${reply.status} $reason\r\n" +
            "Content-Type: application/json\r\n" +
            "Content-Length: ${body.size}\r\n" +
            "Connection: close\r\n\r\n"
        connection.getOutputStream().apply {
            write(head.toByteArray(Charsets.US_ASCII))
            write(body)
            flush()
        }
    }

    private fun assertIdentityHeaders(req: Recorded) {
        assertEquals("mobile", req.headers["bitwarden-client-name"])
        assertEquals("0", req.headers["device-type"])
        val version = req.headers["bitwarden-client-version"]
        assertNotNull(version)
        assertTrue(Regex("""\d{4}\.\d{1,2}\.\d{1,2}""").matches(version!!), "client version was $version")
    }

    @Test
    fun `login sends the mobile client identity and Android device fields`() {
        val token = """{"access_token":"access","refresh_token":"refresh","expires_in":3600,"Key":"wrapped-key"}"""
        respond = { req ->
            when (req.path) {
                "/identity/accounts/prelogin" -> Reply(200, """{"kdf":0,"kdfIterations":600000}""")
                "/identity/connect/token" -> Reply(200, token)
                else -> Reply(404, "{}")
            }
        }
        val client = BitwardenClient(url, "device-123", "kagi-test")
        val kdf = client.prelogin("user@example.com")
        assertEquals(600_000, kdf.iterations)
        val account = client.login("user@example.com", "hash-value")
        assertEquals("wrapped-key", account.key)
        assertEquals(2, requests.size)

        val prelogin = requests[0]
        assertEquals("/identity/accounts/prelogin", prelogin.path)
        assertIdentityHeaders(prelogin)
        assertEquals("device-123", prelogin.headers["device-identifier"])

        val login = requests[1]
        assertEquals("/identity/connect/token", login.path)
        assertIdentityHeaders(login)
        val form = login.form()
        assertEquals("password", form["grant_type"])
        assertEquals("user@example.com", form["username"])
        assertEquals("hash-value", form["password"])
        assertEquals("mobile", form["client_id"])
        assertEquals("0", form["deviceType"])
        assertEquals("device-123", form["deviceIdentifier"])
        assertEquals("kagi-test", form["deviceName"])
        assertNull(form["newDeviceOtp"])
    }

    @Test
    fun `new device verification retries with the emailed code and rejects a wrong one`() {
        val token = """{"access_token":"access","refresh_token":"refresh","expires_in":3600,"Key":"wrapped-key"}"""
        respond = { req ->
            when (req.form()["newDeviceOtp"]) {
                null -> Reply(
                    400,
                    """{"error":"device_error","error_description":"New device verification required","ErrorModel":{"Message":"new device verification required","Object":"error"}}""",
                )
                "123456" -> Reply(200, token)
                else -> Reply(
                    400,
                    """{"error":"device_error","error_description":"Invalid New Device OTP","ErrorModel":{"Message":"invalid new device otp","Object":"error"}}""",
                )
            }
        }
        val client = BitwardenClient(url, "device-123", "kagi-test")

        assertThrows(BitwardenClient.NewDevice::class.java) { client.login("user@example.com", "hash-value") }

        val account = client.login("user@example.com", "hash-value", " 123456 ")
        assertEquals("wrapped-key", account.key)
        val retry = requests.last()
        assertEquals("123456", retry.form()["newDeviceOtp"])
        assertIdentityHeaders(retry)

        assertThrows(BitwardenClient.InvalidCode::class.java) {
            client.login("user@example.com", "hash-value", "000000")
        }
    }

    @Test
    fun `resend asks the server for another code with the JSON body and device header`() {
        respond = { req ->
            if (req.method == "POST" && req.path == "/api/accounts/resend-new-device-otp") Reply(200)
            else Reply(404, "{}")
        }
        val client = BitwardenClient(url, "device-123", "kagi-test")
        client.resendNewDeviceOtp(" user@example.com ", "hash-value")

        val req = requests.single()
        assertEquals("POST", req.method)
        assertIdentityHeaders(req)
        assertEquals("device-123", req.headers["device-identifier"])
        assertTrue(req.headers["content-type"].orEmpty().startsWith("application/json"))
        val body = BitwardenClient.obj(req.body)
        assertEquals("user@example.com", body["Email"])
        assertEquals("hash-value", body["MasterPasswordHash"])
    }

    @Test
    fun `refresh uses the mobile client fields and headers and retries with the new token`() {
        respond = { req ->
            when {
                req.path == "/identity/connect/token" && req.form()["grant_type"] == "password" ->
                    Reply(200, """{"access_token":"old","refresh_token":"refresh-old","expires_in":3600,"Key":"k"}""")
                req.path.startsWith("/api/sync") && req.headers["authorization"] == "Bearer old" ->
                    Reply(401, """{"error":"unauthorized"}""")
                req.path == "/identity/connect/token" && req.form()["grant_type"] == "refresh_token" ->
                    Reply(200, """{"access_token":"new","refresh_token":"refresh-new","expires_in":3600}""")
                req.path.startsWith("/api/sync") && req.headers["authorization"] == "Bearer new" ->
                    Reply(200, """{"profile":{},"ciphers":[],"folders":[]}""")
                else -> Reply(404, "{}")
            }
        }
        val client = BitwardenClient(url, "device-123", "kagi-test")
        client.login("user@example.com", "hash-value")
        client.sync()

        val refresh = requests.last { it.path == "/identity/connect/token" && it.form()["grant_type"] == "refresh_token" }
        assertIdentityHeaders(refresh)
        assertEquals("mobile", refresh.form()["client_id"])
        assertEquals("0", refresh.form()["deviceType"])
        assertEquals("refresh-old", refresh.form()["refresh_token"])
        assertTrue(requests.any { it.path.startsWith("/api/sync") && it.headers["authorization"] == "Bearer new" })
    }
}
