package nl.detussenpartij.tick.core.net

import nl.detussenpartij.tick.core.testing.JvmTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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

    @Test fun `a redirect is not followed and nothing listening is Offline`() {
        answer = { Answer(302, "", listOf("Location: /login")) }
        assertEquals(ApiResult.Failed(302, ServerError.NONE), api.call(base, "GET", "/api/tasks"))
        assertEquals(1, seen.size)
        socket.close()
        // Wait until the server thread has left accept(): while it is still in there the port can take one more connection.
        server.join(5000)
        assertEquals(ApiResult.Offline, api.call(base, "GET", "/api/tasks", connectTimeoutMs = 2000, readTimeoutMs = 2000))
    }
}
