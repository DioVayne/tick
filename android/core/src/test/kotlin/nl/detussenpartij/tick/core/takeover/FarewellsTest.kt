package nl.detussenpartij.tick.core.takeover

import android.content.Context
import android.content.SharedPreferences
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.net.Api
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.testing.FakeTransport
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.IOException

/** The logouts the app before this one could not tell the server (`Farewell.java`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FarewellsTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()
    private val prefs: SharedPreferences get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val transport = FakeTransport { json("""{"ok":true}""") }
    private val farewells = Farewells(app, Login(Api(transport), "Phone")) { 5 }

    private fun leave(vararg one: String) = prefs.edit().putString("farewell", one.joinToString(",", "[", "]")).commit()
    private fun bye(token: String, ops: String = "[]") = """{"base":"https://tick.test","token":"$token","ops":$ops}"""
    private val ops = """[{"k":"1","op":"done","id":"a b","body":"{\"at\":\"x\"}"},{"k":"2","op":"create","id":"n","body":"{\"id\":\"n\"}"},{"k":"3","op":"fly","id":"n","body":"{}"},null]"""

    @Test fun `sends what waited, in order and with that key, and then ends the key`() {
        leave(bye("tick_one", ops), bye("tick_two"))
        assertTrue(farewells.run())
        assertEquals(listOf("POST /api/tasks/a%20b/done", "POST /api/tasks", "DELETE /api/keys/self", "DELETE /api/keys/self"), transport.lines())
        assertEquals(listOf("Bearer tick_one", "Bearer tick_one", "Bearer tick_one", "Bearer tick_two"), transport.requests.map { it.headers["Authorization"] })
        assertEquals("1970-01-01T00:00:00.005Z", transport.requests[0].json().text("sent"))
        assertFalse(prefs.contains("farewell"))
        assertFalse(farewells.waits())
    }

    @Test fun `no connection keeps what is left, and the next time goes on there`() {
        leave(bye("tick_one", ops))
        transport.handler = { r: HttpRequest -> if (r.line() == "POST /api/tasks") throw IOException() else json("""{"ok":true}""") }
        assertFalse(farewells.run())
        assertTrue(farewells.waits())
        transport.clear()
        transport.handler = { json("""{"ok":true}""") }
        assertTrue(farewells.run())
        assertEquals("the tick is not sent again", listOf("POST /api/tasks", "DELETE /api/keys/self"), transport.lines())
    }

    @Test fun `a refused change does not keep the key alive, a server in trouble does, and a key that is over is done`() {
        leave(bye("tick_one", ops))
        transport.handler = { r -> if (r.method == "POST") refusal(404, "err.not_found") else json("gateway", 502) }
        assertFalse(farewells.run())
        transport.handler = { refusal(401, "err.unauthorized") }
        assertTrue(farewells.run())
        for (broken in listOf("[{}]", "x", "[1]", """[{"base":"","token":""}]""")) {
            prefs.edit().putString("farewell", broken).commit()
            assertTrue(broken, farewells.run())
            assertFalse(broken, farewells.waits())
        }
    }
}
