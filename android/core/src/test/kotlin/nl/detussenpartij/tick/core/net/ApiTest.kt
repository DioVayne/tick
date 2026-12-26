package nl.detussenpartij.tick.core.net

import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.testing.FakeTransport
import nl.detussenpartij.tick.core.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException

class ApiTest {
    private val transport = FakeTransport()
    private val api = Api(transport)
    private val base = "https://tick.test"

    @Test fun `2xx is Ok with the body as JSON`() {
        transport.handler = { json("""{"id":"a","later":{"x":1}}""", 201) }
        val res = api.call(base, "POST", "/api/tasks", TickJson.parseToJsonElement("""{"title":"Milk"}"""), Auth.Key("tick_secret")) as ApiResult.Ok
        assertEquals(201, res.status)
        assertEquals("a", res.obj!!.text("id"))
        assertNull(res.array)
        val sent = transport.requests.single()
        assertEquals("https://tick.test/api/tasks", sent.url)
        assertEquals("Bearer tick_secret", sent.headers["Authorization"])
        assertEquals("application/json", sent.headers["Content-Type"])
        assertEquals("""{"title":"Milk"}""", sent.body)
        assertNull("no Origin header: the server's cross-site check lets an app through", sent.headers["Origin"])
    }

    @Test fun `a body that is not JSON is still Ok`() {
        transport.handler = { json("export default {};") }
        val res = api.call(base, "GET", "/config.js") as ApiResult.Ok
        assertNull(res.json)
        assertEquals("export default {};", res.body)
    }

    @Test fun `401 is Unauthorized, other 4xx Refused with the server's key and vars, 5xx Failed`() {
        transport.handler = { json("""{"error":"Niet ingelogd","key":"err.unauthorized","vars":{}}""", 401) }
        assertEquals(ApiResult.Unauthorized(ServerError("err.unauthorized", emptyMap(), "Niet ingelogd")), api.call(base, "GET", "/api/tasks"))

        transport.handler = { json("""{"error":"Too long","key":"err.too_long","vars":{"field":"list","max":100}}""", 400) }
        val refused = api.call(base, "PATCH", "/api/tasks/a") as ApiResult.Refused
        assertEquals(400, refused.status)
        assertEquals("err.too_long", refused.error.key)
        assertEquals(mapOf("field" to "list", "max" to "100"), refused.error.vars)
        assertEquals("Too long", refused.error.message)

        transport.handler = { json("<html>Bad gateway</html>", 502) }
        assertEquals(ApiResult.Failed(502, ServerError.NONE), api.call(base, "GET", "/api/tasks"))
    }

    /** Only a refusal with Tick's own key is Tick's word; a page of something in between says nothing about what was asked. */
    @Test fun `an answer that is not Tick's is Failed, whatever its number says`() {
        for (status in listOf(200, 401, 403, 404, 407, 511)) for (body in listOf("<html>Log in to the wifi</html>", "\n <!DOCTYPE html><title>Blocked</title>")) {
            transport.handler = { json(body, status) }
            assertEquals("$status", ApiResult.Failed(status, ServerError.NONE), api.call(base, "PATCH", "/api/tasks/a"))
        }
        for (body in listOf("", "Forbidden", "[]", """{"error":"blocked"}""", """{"key":"waf-1020"}""")) {
            transport.handler = { json(body, 403) }
            assertEquals(body, 403, (api.call(base, "PATCH", "/api/tasks/a") as ApiResult.Failed).status)
        }
    }

    @Test fun `no answer is Offline`() {
        transport.handler = { throw SocketTimeoutException("timeout") }
        assertEquals(ApiResult.Offline, api.call(base, "GET", "/api/tasks"))
        transport.handler = { throw IOException("unknown host") }
        assertEquals(ApiResult.Offline, api.call(base, "GET", "/api/tasks"))
        transport.handler = { throw IllegalStateException("the platform's HTTP stack gave up") }
        assertEquals(ApiResult.Offline, api.call(base, "GET", "/api/tasks"))
        assertEquals("without an address nothing is sent", ApiResult.Offline, Api(FakeTransport { error("not called") }).call("", "GET", "/api/tasks"))
    }

    @Test fun `a session goes along as a cookie and response headers can be read`() {
        transport.handler = { json("{}", headers = mapOf("set-cookie" to listOf("a=1; Path=/", "b=2"))) }
        val res = api.call(base, "POST", "/api/pair", auth = Auth.Session("tick_session=abc")) as ApiResult.Ok
        assertEquals("tick_session=abc", transport.requests.single().headers["Cookie"])
        assertNull(transport.requests.single().headers["Authorization"])
        assertEquals(listOf("a=1; Path=/", "b=2"), res.headers("Set-Cookie"))
    }

    @Test fun `a key never shows in the text form of a request, a result or an account`() {
        transport.handler = { json("[]") }
        val res = api.call(base, "GET", "/api/tasks", auth = Auth.Key("tick_secret"))
        val texts = listOf(transport.requests.single().toString(), res.toString(), Account(base, "tick_secret", "u1").toString(), HttpResponse(200, "tick_secret").toString())
        assertEquals(listOf("GET https://tick.test/api/tasks", "Ok(200)", "Account(base=https://tick.test, userId=u1, token=***)", "HTTP 200"), texts)
        assertFalse(texts.any { "tick_secret" in it })
    }

    @Test fun `a recording goes as it is, with its own content type, and the answer is read as any other`() {
        val data = byteArrayOf(0, 1, 2, -1, 127)
        transport.handler = { json("""{"transcript":"milk","tasks":[],"left":4}""") }
        val ok = api.upload(base, "/api/voice/tasks", "audio/mp4", data, Auth.Key("tick_secret"), connectTimeoutMs = 10_000, readTimeoutMs = 90_000) as ApiResult.Ok
        assertEquals("milk", ok.obj!!.text("transcript"))
        val sent = transport.requests.single()
        assertEquals("POST https://tick.test/api/voice/tasks", sent.toString())
        assertEquals("audio/mp4", sent.headers["Content-Type"])
        assertEquals("Bearer tick_secret", sent.headers["Authorization"])
        assertTrue(data.contentEquals(sent.bytes))
        assertNull("the bytes are the body: no text next to them", sent.body)
        assertEquals(90_000, sent.readTimeoutMs)

        transport.handler = { json("""{"error":"Te veel","key":"err.voice_limit","vars":{"max":30}}""", 429) }
        val refused = api.upload(base, "/api/voice/tasks", "audio/mp4", data, Auth.Key("tick_secret")) as ApiResult.Refused
        assertEquals("err.voice_limit", refused.error.key)
        assertEquals("30", refused.error.vars["max"])
        transport.handler = { throw IOException("no network") }
        assertEquals(ApiResult.Offline, api.upload(base, "/api/voice/tasks", "audio/mp4", data))
        assertEquals("without an address nothing is sent", ApiResult.Offline, Api(FakeTransport { error("not called") }).upload("", "/x", "audio/mp4", data))
    }

    // ---------- files (attachments) ----------

    @Test fun `a file goes as the body of a POST, with its type, and the answer is read as any other`() {
        val file = File.createTempFile("tick-api", ".txt").also { it.writeText("hello") }
        try {
            transport.handler = { json("""{"id":"att-1","name":"note.txt"}""", 201) }
            val heard = ArrayList<Long>()
            val res = api.uploadFile(base, "/api/tasks/a/attachments?name=note.txt", "text/plain", file, Auth.Key("tick_secret")) { sent, _ -> heard += sent } as ApiResult.Ok
            assertEquals("att-1", res.obj!!.text("id"))
            val sent = transport.requests.single()
            assertEquals("POST", sent.method)
            assertEquals("https://tick.test/api/tasks/a/attachments?name=note.txt", sent.url)
            assertEquals("text/plain", sent.headers["Content-Type"])
            assertEquals("Bearer tick_secret", sent.headers["Authorization"])
            assertEquals(file, sent.file)
            assertNull(sent.body)
            assertNull(sent.bytes)
            assertEquals("a slow line has a minute between two answers of the server", Api.TRANSFER_TIMEOUT_MS, sent.readTimeoutMs)
            sent.onSent!!.invoke(5, 5)
            assertEquals(listOf(5L), heard)

            transport.handler = { json("""{"error":"Too big","key":"err.file_too_big","vars":{"max":10}}""", 413) }
            val refused = api.uploadFile(base, "/api/tasks/a/attachments?name=note.txt", "text/plain", file) as ApiResult.Refused
            assertEquals(413, refused.status)
            assertEquals(ServerError("err.file_too_big", mapOf("max" to "10"), "Too big"), refused.error)
            transport.handler = { throw IOException("no route to host") }
            assertEquals(ApiResult.Offline, api.uploadFile(base, "/x", "text/plain", file))
            assertEquals(ApiResult.Offline, api.uploadFile("", "/x", "text/plain", file))
        } finally {
            file.delete()
        }
    }

    @Test fun `a download is saved under its own name only when it is complete`() {
        val dir = java.nio.file.Files.createTempDirectory("tick-api").toFile()
        try {
            val into = File(dir, "deep/er/photo.jpg")
            transport.handler = { HttpResponse(200, "", bytes = byteArrayOf(1, 2, 3)) }
            val ok = api.download(base, "/api/attachments/att-1", into, Auth.Key("tick_secret"))
            assertTrue(ok.toString(), ok is ApiResult.Ok)
            assertEquals(listOf<Byte>(1, 2, 3), into.readBytes().toList())
            val asked = transport.requests.single()
            assertEquals("GET", asked.method)
            assertEquals("Bearer tick_secret", asked.headers["Authorization"])
            assertEquals("the transport writes next to it", into.parentFile, asked.into!!.parentFile)
            assertTrue("to a name that is not the file yet: ${asked.into}", asked.into!!.name.endsWith(".part"))
            assertEquals(listOf("photo.jpg"), into.parentFile!!.list()!!.toList())

            // Refused, failed, no connection, an answer without a file: nothing is left, not even the half file.
            val other = File(dir, "other/file.pdf")
            transport.handler = { r -> r.into!!.writeText("half"); json("""{"error":"Gone","key":"err.not_found","vars":{}}""", 404) }
            assertEquals("err.not_found", (api.download(base, "/api/attachments/att-2", other) as ApiResult.Refused).error.key)
            transport.handler = { r -> r.into!!.writeText("half"); throw IOException("connection reset") }
            assertEquals(ApiResult.Offline, api.download(base, "/api/attachments/att-2", other))
            transport.handler = { json("", 200) }
            assertEquals(ApiResult.Failed(200, ServerError.NONE), api.download(base, "/api/attachments/att-2", other))
            assertEquals(ApiResult.Offline, api.download("", "/api/attachments/att-2", other))
            assertEquals(emptyList<String>(), other.parentFile!!.list()!!.toList())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a name as long as the disk takes can be downloaded`() {
        val dir = java.nio.file.Files.createTempDirectory("tick-api").toFile()
        try {
            val into = File(dir, "\u0436".repeat(125) + ".jpg") // 254 bytes; the disk takes 255
            transport.handler = { HttpResponse(200, "", bytes = byteArrayOf(1, 2, 3)) }
            assertTrue(api.download(base, "/api/attachments/att-1", into) is ApiResult.Ok)
            assertEquals(3, into.length())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a file this phone cannot save is not a connection that failed`() {
        val dir = java.nio.file.Files.createTempDirectory("tick-api").toFile()
        try {
            transport.handler = { HttpResponse(200, "", bytes = byteArrayOf(1, 2, 3)) }
            val notSaved = ApiResult.Failed(0, ServerError(Api.NOT_SAVED))
            // A file where the folder should be.
            val inTheWay = File(dir, "in-the-way").apply { writeText("x") }
            assertEquals(notSaved, api.download(base, "/api/attachments/att-1", File(inTheWay, "photo.jpg")))
            // The transport that writes the file itself says so with its own exception.
            transport.handler = { throw NotSavedException(IOException("No space left on device")) }
            assertEquals(notSaved, api.download(base, "/api/attachments/att-1", File(dir, "photo.jpg")))
            // There is something under its own name that cannot be replaced.
            transport.handler = { HttpResponse(200, "", bytes = byteArrayOf(1, 2, 3)) }
            File(dir, "photo.jpg/full").mkdirs()
            assertEquals(ServerError(Api.NOT_SAVED), (api.download(base, "/api/attachments/att-1", File(dir, "photo.jpg")) as ApiResult.Failed).error)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `config js - the object inside the module`() {
        val o = WebConfig.parse("export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u1\",\"nested\":{\"a\":\"}\"}};\n")!!
        assertEquals("u1", o.text("userId"))
        assertEquals("Europe/Amsterdam", WebConfig.zone(o)!!.id)
        assertNull(WebConfig.parse("<html>login</html>"))
        assertNull(WebConfig.parse(""))
        assertNull(WebConfig.zone("Mars/Olympus"))
        assertNull(WebConfig.zone(""))
        assertTrue(WebConfig.zone("UTC") != null)
    }
}
