package nl.detussenpartij.tick.core.data

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.PushAddress
import nl.detussenpartij.tick.core.notify.PushConfig
import nl.detussenpartij.tick.core.store.Meta
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import nl.detussenpartij.tick.core.testing.str
import nl.detussenpartij.tick.core.testing.task
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What notifications need from the repository: the push address on the server, and the buttons of a notification. */
class TickRepositoryPushTest {
    /** A Tick with `POST`/`DELETE /api/push/fcm`, as `src/fcm.ts` answers. */
    private fun Rig.withPush(status: Int = 200): Rig = also {
        server.intercept = { r -> if (r.line().endsWith("/api/push/fcm")) fcm(r, status) else null }
    }

    private fun fcm(r: HttpRequest, status: Int): HttpResponse = when {
        r.headers["Authorization"] != "Bearer tick_test" -> refusal(401, "err.unauthorized")
        status != 200 -> refusal(status, "err.not_found")
        else -> json("""{"ok":true}""")
    }

    private fun Rig.push() = transport.requests.filter { it.line().endsWith("/api/push/fcm") }

    @Test fun `the push config comes from the server's config, and is absent until the owner set Firebase up`() = runBlocking {
        val rig = Rig()
        rig.repo.refresh()
        assertNull(rig.repo.pushConfig.first())
        rig.server.config = """{"vapidPublicKey":"x","fcm":{"projectId":"tick-1","senderId":"123","apiKey":"AIzaTest","apps":{"nl.example.next":"1:123:android:abc"}}}"""
        rig.repo.refresh()
        assertEquals(PushConfig("tick-1", "123", "AIzaTest", mapOf("nl.example.next" to "1:123:android:abc")), rig.repo.pushConfig.first())
    }

    @Test fun `registering tells the server once, and again only when something changed`() = runBlocking {
        val rig = Rig().withPush()
        assertTrue(rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl") is ApiResult.Ok)
        val sent = rig.push().single()
        assertEquals("POST", sent.method)
        assertEquals("""{"token":"token-1","kind":"fid","app":"nl.example.next","locale":"nl"}""", sent.body)

        assertTrue(rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl") is ApiResult.Ok)
        assertEquals("the same again costs no request", 1, rig.push().size)

        rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "en")
        rig.repo.registerPush(PushAddress("token-2", PushAddress.TOKEN), "nl.example.next", "en")
        assertEquals(listOf("nl", "en", "en"), rig.push().map { it.json().text("locale") })
        assertEquals(listOf("fid", "fid", "token"), rig.push().map { it.json().text("kind") })
        assertEquals(3, rig.push().size)

        // The next day it is said once more, so an address the server lost comes back by itself.
        rig.now += 24 * 60 * 60_000L
        rig.repo.registerPush(PushAddress("token-2", PushAddress.TOKEN), "nl.example.next", "en")
        rig.repo.registerPush(PushAddress("token-2", PushAddress.TOKEN), "nl.example.next", "en")
        assertEquals(4, rig.push().size)
    }

    @Test fun `a refusal is not remembered, so the next try asks again`() = runBlocking {
        val rig = Rig().withPush(status = 404) // the server has no Firebase (any more)
        assertTrue(rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl") is ApiResult.Refused)
        assertNull(rig.store.read { it.meta(Meta.PUSH) })
        rig.withPush()
        assertTrue(rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl") is ApiResult.Ok)
        assertEquals(2, rig.push().size)

        rig.server.offline = true
        assertEquals(ApiResult.Offline, rig.repo.registerPush(PushAddress("token-9"), "nl.example.next", "nl"))
        assertTrue(Rig(account = null).repo.registerPush(PushAddress("t"), "a", null) is ApiResult.Unauthorized)
    }

    @Test fun `unregistering takes the address off the server, once`() = runBlocking {
        val rig = Rig().withPush()
        rig.repo.unregisterPush()
        assertEquals("nothing registered: nothing to ask", 0, rig.push().size)
        rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl")
        rig.repo.unregisterPush()
        rig.repo.unregisterPush()
        assertEquals(listOf("POST", "DELETE"), rig.push().map { it.method })
        assertEquals("""{"token":"token-1"}""", rig.push().last().body)
        // Registering again after that is a new request.
        rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl")
        assertEquals(3, rig.push().size)
    }

    @Test fun `logging out unregisters while the key still works, also when the server does not answer`() = runBlocking {
        val rig = Rig().withPush()
        rig.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl")
        // A server that can end the key drops the address with it; an older one is told to forget the address.
        val push = rig.server.intercept
        rig.server.intercept = { if (it.line() == "DELETE /api/keys/self") refusal(403, "err.forbidden") else push(it) }
        rig.repo.logout(agreed = 99)
        val delete = rig.push().last()
        assertEquals("DELETE", delete.method)
        assertEquals("Bearer tick_test", delete.headers["Authorization"])
        assertNull(rig.store.read { it.meta(Meta.PUSH) })

        val offline = Rig().withPush()
        offline.repo.registerPush(PushAddress("token-1"), "nl.example.next", "nl")
        offline.server.offline = true
        offline.repo.logout(agreed = 99)
        assertNull("logged out all the same", offline.accounts.load())
    }

    @Test fun `In 1 hour is a plain change of the reminder, also offline`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a", "remind_at" to str("2030-01-07T09:00:00.000Z")))
        rig.repo.refresh()
        rig.server.offline = true
        rig.repo.snooze("a")
        assertEquals("2030-01-07T10:00:00.000Z", rig.repo.task("a")!!.json.text("remind_at"))
        assertEquals("""{"remind_at":"2030-01-07T10:00:00.000Z"}""", rig.store.read { it.ops() }.single().body)
        rig.repo.snooze("unknown") // nothing to change, nothing breaks
        assertEquals(1, rig.store.read { it.ops() }.size)
    }

    @Test fun `a button only the server can do is asked with the key and not queued`() = runBlocking {
        val rig = Rig()
        rig.server.intercept = { r -> if (r.line() == "POST /api/tasks/a/tomorrow") json("""{"id":"a"}""") else null }
        val res = rig.repo.post("/api/tasks/a/tomorrow")
        assertTrue(res is ApiResult.Ok)
        val sent = rig.transport.requests.single { it.line() == "POST /api/tasks/a/tomorrow" }
        assertEquals("Bearer tick_test", sent.headers["Authorization"])
        assertEquals("{}", sent.body)

        rig.server.offline = true
        assertEquals(ApiResult.Offline, rig.repo.post("/api/tasks/a/tomorrow"))
        assertEquals(0, rig.store.read { it.ops() }.size)
        assertTrue(Rig(account = null).repo.post("/api/tasks/a/tomorrow") is ApiResult.Unauthorized)
    }
}
