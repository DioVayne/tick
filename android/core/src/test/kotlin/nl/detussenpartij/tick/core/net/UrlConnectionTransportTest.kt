package nl.detussenpartij.tick.core.net

import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** The real transport against a small HTTP server on this machine: what goes over the line and what comes back. */
class UrlConnectionTransportTest {
    private class Request(val line: String, val headers: Map<String, String>, val body: String)
    private class Answer(val status: Int, val body: String, val headers: List<String> = emptyList())

    private val seen = CopyOnWriteArrayList<Request>()
    @Volatile private var answer: (Request) -> Answer = { Answer(200, "{}") }

    // HTTP/1.1 in its simplest form: one request per connection.
    private val socket = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    private val server = thread(isDaemon = true) {
        try {
            while (true) socket.accept().use { client ->
                val input = client.getInputStream().buffered()
                fun line(): String = buildString {
                    while (true) {
                        val c = input.read()
                        if (c < 0 || c == '\n'.code) break
                        if (c != '\r'.code) append(c.toChar())
                    }
                }
                val first = line().substringBeforeLast(" HTTP/")
                val headers = generateSequence { line().takeIf { it.isNotEmpty() } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val body = ByteArray(headers["content-length"]?.toInt() ?: 0).also { bytes ->
                    var read = 0
                    while (read < bytes.size) read += input.read(bytes, read, bytes.size - read)
                }.toString(Charsets.UTF_8)
                val request = Request(first, headers, body).also { seen += it }
                val a = answer(request)
                val bytes = a.body.toByteArray()
                val head = "HTTP/1.1 ${a.status} X\r\n" + (a.headers + "Content-Length: ${bytes.size}" + "Connection: close").joinToString("") { "$it\r\n" } + "\r\n"
                client.getOutputStream().apply {
                    write(head.toByteArray())
                    write(bytes)
                    flush()
                }
            }
        } catch (_: SocketException) {
            // closed: the test is over
        }
    }
    private val base = "http://127.0.0.1:${socket.localPort}"
    private val api = Api(UrlConnectionTransport())

    // The same server, reached with the stand-in the tests use for PATCH on a computer (see JvmTransport).
    private val jvm = Api(JvmTransport())

    @After fun stop() {
        socket.close()
        server.join(2000)
    }

    @Test fun `a request carries its method, headers and JSON body`() {
        // PUT, not PATCH: a desktop Java refuses to send PATCH with HttpURLConnection; Android sends it the same way as this.
        val res = api.call(base, "PUT", "/api/tasks/a?x=1", TickJson.parseToJsonElement("""{"title":"Café"}"""), Auth.Key("tick_k"), mapOf("x-tick-op" to "device-1:7"))
        assertTrue(res is ApiResult.Ok)
        val request = seen.single()
        assertEquals("PUT /api/tasks/a?x=1", request.line)
        assertEquals("""{"title":"Café"}""", request.body)
        assertEquals("Bearer tick_k", request.headers["authorization"])
        assertEquals("device-1:7", request.headers["x-tick-op"])
        assertEquals("application/json", request.headers["content-type"])
        assertNull("no cookie jar, no Origin", request.headers["cookie"] ?: request.headers["origin"])
    }

    @Test fun `the stand-in for PATCH in tests sends the same request and reads the same answers`() {
        answer = { Answer(400, """{"error":"Too long","key":"err.too_long","vars":{}}""", listOf("Set-Cookie: a=1")) }
        val res = jvm.call(base, "PATCH", "/api/tasks/a?x=1", TickJson.parseToJsonElement("""{"title":"Café"}"""), Auth.Key("tick_k"), mapOf("x-tick-op" to "device-1:7"))
        assertEquals("err.too_long", (res as ApiResult.Refused).error.key)
        val request = seen.single()
        assertEquals("PATCH /api/tasks/a?x=1", request.line)
        assertEquals("""{"title":"Café"}""", request.body)
        assertEquals("Bearer tick_k", request.headers["authorization"])
        assertEquals("device-1:7", request.headers["x-tick-op"])
        answer = { Answer(200, """{"id":"a"}""") }
        assertEquals("a", (jvm.call(base, "PATCH", "/api/tasks/a", TickJson.parseToJsonElement("{}")) as ApiResult.Ok).obj!!.text("id"))
    }

    /** The reason a login failed is in the body of the 401; a streamed request body would lose it. */
    @Test fun `the body of a 401 to a POST comes back`() {
        answer = { Answer(401, """{"error":"Wrong","key":"err.login_failed","vars":{}}""") }
        val res = api.call(base, "POST", "/login", TickJson.parseToJsonElement("""{"email":"sam@example.test","password":"x"}"""))
        assertEquals(ApiResult.Unauthorized(ServerError("err.login_failed", emptyMap(), "Wrong")), res)
    }

    @Test fun `error bodies, empty answers and every Set-Cookie come back`() {
        answer = { Answer(400, """{"error":"Too long","key":"err.too_long","vars":{"max":100}}""") }
        assertEquals("err.too_long", (api.call(base, "POST", "/api/tasks", TickJson.parseToJsonElement("{}")) as ApiResult.Refused).error.key)
        answer = { Answer(500, "boom") }
        assertEquals(ApiResult.Failed(500, ServerError.NONE), api.call(base, "DELETE", "/api/tasks/a"))
        answer = { Answer(200, "") }
        assertEquals("", (api.call(base, "DELETE", "/api/tasks/a") as ApiResult.Ok).body)
        answer = { Answer(200, """{"ok":true}""", listOf("Set-Cookie: tick_session=abc; Path=/; HttpOnly", "Set-Cookie: other=1")) }
        val ok = api.call(base, "POST", "/login", TickJson.parseToJsonElement("{}")) as ApiResult.Ok
        assertEquals(setOf("tick_session=abc; Path=/; HttpOnly", "other=1"), ok.headers("set-cookie").toSet())
    }

    // ---------- files (attachments) ----------

    @Test fun `a file is sent as it is read, with its length, and the progress is heard up to the end`() {
        val text = "0123456789".repeat(5000) // 50 kB: several pieces
        val file = File.createTempFile("tick-up", ".txt").also { it.writeText(text) }
        try {
            answer = { Answer(201, """{"id":"att-1"}""") }
            val heard = ArrayList<Pair<Long, Long>>()
            val res = api.uploadFile(base, "/api/tasks/a/attachments?name=n.txt", "text/plain", file, Auth.Key("tick_k")) { sent, total -> heard += sent to total }
            assertEquals("att-1", (res as ApiResult.Ok).obj!!.text("id"))
            val request = seen.single()
            assertEquals("POST /api/tasks/a/attachments?name=n.txt", request.line)
            assertEquals(text, request.body)
            assertEquals("50000", request.headers["content-length"])
            assertEquals("text/plain", request.headers["content-type"])
            assertEquals("Bearer tick_k", request.headers["authorization"])
            assertNull("not in pieces: the server refuses an upload without a length (411)", request.headers["transfer-encoding"])
            assertTrue("in several steps: $heard", heard.size > 2)
            assertEquals(heard.map { it.first }.sorted(), heard.map { it.first })
            assertEquals(50000L to 50000L, heard.last())
        } finally {
            file.delete()
        }
    }

    @Test fun `the server's refusal of a file comes back with its key, and a 401 without`() {
        val file = File.createTempFile("tick-up", ".txt").also { it.writeText("hello") }
        try {
            answer = { Answer(413, """{"error":"Too big","key":"err.file_too_big","vars":{"max":2}}""") }
            val refused = api.uploadFile(base, "/api/tasks/a/attachments?name=n.txt", "text/plain", file) as ApiResult.Refused
            assertEquals(413, refused.status)
            assertEquals(ServerError("err.file_too_big", mapOf("max" to "2"), "Too big"), refused.error)
            // A streamed body cannot be sent again, so Java gives no answer to read on a 401: the status is what is left,
            // and without a key it is not known to be Tick's (Attachments says it is about the login all the same).
            answer = { Answer(401, """{"error":"No","key":"err.unauthorized","vars":{}}""") }
            val res = api.uploadFile(base, "/api/tasks/a/attachments?name=n.txt", "text/plain", file, Auth.Key("tick_old"))
            assertEquals(ApiResult.Failed(401, ServerError.NONE), res)
        } finally {
            file.delete()
        }
    }

    @Test fun `a download is written to the file as it comes in, and an error answer is read as one`() {
        val dir = java.nio.file.Files.createTempDirectory("tick-down").toFile()
        try {
            val text = "abcdefghij".repeat(4000)
            answer = { Answer(200, text, listOf("Content-Type: image/png")) }
            val into = File(dir, "a/photo.png")
            val ok = api.download(base, "/api/attachments/att-1", into, Auth.Key("tick_k"))
            assertTrue(ok.toString(), ok is ApiResult.Ok)
            assertEquals(text, into.readText())
            assertEquals("", (ok as ApiResult.Ok).body)
            assertEquals("GET /api/attachments/att-1", seen.single().line)
            assertEquals("Bearer tick_k", seen.single().headers["authorization"])
            assertEquals(listOf("photo.png"), into.parentFile!!.list()!!.toList())

            answer = { Answer(404, """{"error":"Gone","key":"err.not_found","vars":{}}""") }
            val gone = File(dir, "b/gone.png")
            assertEquals("err.not_found", (api.download(base, "/api/attachments/att-2", gone) as ApiResult.Refused).error.key)
            assertEquals(emptyList<String>(), gone.parentFile!!.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a redirect is not followed and nothing listening is Offline`() {
        answer = { Answer(302, "", listOf("Location: /login")) }
        assertEquals(ApiResult.Failed(302, ServerError.NONE), api.call(base, "GET", "/api/tasks"))
        assertEquals(1, seen.size)
        socket.close()
        // Wait until the server thread has left accept(): while it is still in there the port can take one more connection.
        server.join(5000)
        assertEquals(ApiResult.Offline, api.call(base, "GET", "/api/tasks", connectTimeoutMs = 2000, readTimeoutMs = 2000))
    }

    @Test fun `a download this phone cannot save says so, and one the server breaks off is the connection`() {
        val dir = java.nio.file.Files.createTempDirectory("tick-transport").toFile()
        try {
            answer = { Answer(200, "the file") }
            val inTheWay = File(dir, "in-the-way").apply { writeText("x") }
            assertEquals(ApiResult.Failed(0, ServerError(Api.NOT_SAVED)), api.download(base, "/api/attachments/att-1", File(inTheWay, "photo.png")))
            // A piece of 64 bytes is announced and four come: the line broke.
            answer = { Answer(200, "40\r\nhalf", listOf("Transfer-Encoding: chunked")) }
            assertEquals(ApiResult.Offline, api.download(base, "/api/attachments/att-1", File(dir, "photo.png")))
        } finally {
            dir.deleteRecursively()
        }
    }
}
