package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.testing.PushSeal
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.refusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A push comes in closed: it opens and shows, or it does not and the phone puts that right, now and then. */
class PushInboxTest {
    /** A phone that is logged in and registered for push, on the real data layer; [show] only writes down what it gets. */
    private class Phone(account: Account? = Rig.ACCOUNT) {
        val rig = Rig(account)
        val shown = ArrayList<String>()
        var syncs = 0
        var status = 200
        val config = MutableStateFlow<PushConfig?>(PushConfig("tick-1", "123", "key", mapOf(APP to "1:123:android:abc")))
        val source = object : PushSource {
            override suspend fun address(config: PushConfig, appId: String) = PushAddress("fid-1")
            override suspend fun forget() = Unit
        }
        val registrar = PushRegistrar(
            account = rig.repo.account, config = config, tick = MutableStateFlow(0),
            register = rig.repo::registerPush, unregister = { rig.repo.unregisterPush() },
            appPackage = APP, locale = { "en" }, scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), session = rig.repo::forLogin,
        ).also { it.attach(source) }
        val inbox = PushInbox(
            session = {
                rig.repo.load()
                rig.sessions.mark()
            },
            keys = rig.pushKeys,
            show = {
                shown += it
                Notice.fromPayload(it)
            },
            sync = {
                syncs++
                rig.engine.sync(Parts.TASKS) is SyncResult.Ok
            },
            register = registrar::again,
        )

        init {
            rig.server.intercept = { r ->
                if (!r.line().endsWith("/api/push/fcm")) null else if (status == 200) json("""{"ok":true}""") else refusal(status, "err.invalid_fcm_token")
            }
        }

        fun posts() = rig.transport.requests.filter { it.line() == "POST /api/push/fcm" }.map { it.json() }

        /** What the server closes a push for: the keys it was told last. */
        fun known(): PushKeys = posts().last().let { PushKeys(ByteArray(32), PushSeal.read(it.text("p256dh")!!), PushSeal.read(it.text("auth")!!)) }
    }

    private val hello = """{"title":"Tick","body":"Hello","to":"u1"}"""

    @Test fun `a login of the app before this one, without a user id - its keys and pushes come right at the first sync`() = runBlocking {
        val p = Phone(Rig.ACCOUNT.copy(userId = ""))
        p.registrar.again()
        val before = p.known()
        assertNotNull("until then a push for u1 shows as well", p.inbox.arrived(PushSeal.seal(hello, before)))
        assertTrue(p.rig.engine.sync() is SyncResult.Ok)
        assertEquals("u1", p.rig.accounts.load()?.userId)
        p.registrar.again() // the login changed, so the registrar looks again by itself (PushRegistrar.start)
        assertEquals("the keys are of this person now, and the server was told", 2, p.posts().size)
        assertNotNull(p.inbox.arrived(PushSeal.seal(hello, p.known())))
        p.registrar.again()
        assertEquals("once", 2, p.posts().size)
        assertEquals(2, p.shown.size)
        // One that was under way with the old keys: does not show, but the tasks are fetched.
        assertNull(p.inbox.arrived(PushSeal.seal(hello, before)))
        assertEquals(1, p.syncs)
    }

    @Test fun `what the server closes for the keys it was told opens and shows`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        assertNotNull(p.inbox.arrived(PushSeal.seal(hello, p.known())))
        assertEquals(listOf(hello), p.shown)
        assertEquals("nothing had to be put right", 1, p.posts().size)
    }

    @Test fun `a phone that lost its keys shows nothing, fetches, and registers new ones at once`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        val old = p.known()
        p.rig.pushKeyStore.held = null
        assertNull(p.inbox.arrived(PushSeal.seal(hello, old)))
        assertTrue(p.shown.isEmpty())
        assertEquals(1, p.syncs)
        assertEquals(2, p.posts().size)
        assertFalse(p.known().publicKey.contentEquals(old.publicKey))
        assertNotNull("the next one opens", p.inbox.arrived(PushSeal.seal(hello, p.known())))
    }

    @Test fun `keys that changed are put right the same way`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        val old = p.known()
        p.rig.pushKeyStore.held = p.rig.pushKeyStore.held!!.first to PushCrypto.newKeys()!!
        assertNull(p.inbox.arrived(PushSeal.seal(hello, old)))
        assertEquals(2, p.posts().size)
        assertNotNull(p.inbox.arrived(PushSeal.seal(hello, p.known())))
    }

    @Test fun `rubbish keeps the phone busy once, not each time`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        repeat(50) { assertNull(p.inbox.arrived(if (it % 2 == 0) "rubbish" else PushSeal.seal(hello, PushCrypto.newKeys()!!))) }
        assertEquals(1, p.syncs)
        assertEquals("the first time and once more", 2, p.posts().size)
        assertNotNull("and what the server sends still comes", p.inbox.arrived(PushSeal.seal(hello, p.known())))
        p.rig.now += PushKeyring.RENEW_MS
        assertNull(p.inbox.arrived("rubbish"))
        assertEquals(2, p.syncs)
        assertEquals(3, p.posts().size)
        assertEquals(1, p.shown.size)
    }

    @Test fun `without a connection the new keys are registered as soon as there is one`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        p.rig.server.offline = true
        assertNull(p.inbox.arrived("rubbish"))
        assertEquals(PushState.ERROR, p.registrar.state.value)
        p.rig.server.offline = false
        p.registrar.again() // the registrar does this after each sync
        assertEquals(PushState.ON, p.registrar.state.value)
        assertNotNull(p.inbox.arrived(PushSeal.seal(hello, p.known())))
    }

    @Test fun `nobody logged in, no field, or a server that stopped - nothing happens`() = runBlocking {
        val nobody = Phone(account = null)
        assertNull(nobody.inbox.arrived(PushSeal.seal(hello, PushCrypto.newKeys()!!)))
        assertNull(nobody.rig.pushKeyStore.held)
        assertEquals(0, nobody.syncs)

        val p = Phone()
        assertNull(p.inbox.arrived(null))
        assertEquals(0, p.syncs)

        p.registrar.again()
        p.config.value = null
        p.registrar.again()
        assertNull("the keys went with the registration", p.rig.pushKeyStore.held)
        repeat(3) { assertNull(p.inbox.arrived("rubbish")) }
        assertNull("and none are kept", p.rig.pushKeyStore.held)
        assertEquals("told nothing any more", 1, p.posts().size)
        assertEquals(1, p.syncs)
    }

    @Test fun `a push for who was here before does not open for who is here now`() = runBlocking {
        val p = Phone()
        p.registrar.again()
        val old = p.known()
        p.rig.sessions.end(mayReturn = false)
        p.rig.pushKeys.clear()
        p.rig.sessions.begin(Account("https://tick.test", "tick_alex", "u2"))
        assertNull(p.inbox.arrived(PushSeal.seal(hello, old)))
        assertTrue(p.shown.isEmpty())
    }

    private companion object {
        const val APP = "nl.example.next"
    }
}
