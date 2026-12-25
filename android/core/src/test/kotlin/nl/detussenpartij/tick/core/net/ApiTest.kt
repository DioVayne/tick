package nl.detussenpartij.tick.core.net

import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.testing.FakeTransport
import nl.detussenpartij.tick.core.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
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
