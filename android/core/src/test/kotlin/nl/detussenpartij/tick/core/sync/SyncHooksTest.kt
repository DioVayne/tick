package nl.detussenpartij.tick.core.sync

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Login
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.TickRepository
import nl.detussenpartij.tick.core.net.ApiResult
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.testing.Rig
import nl.detussenpartij.tick.core.testing.json
import nl.detussenpartij.tick.core.testing.line
import nl.detussenpartij.tick.core.testing.task
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What features hang on the data layer: after a round, after the 15-minute job, and when an account's data goes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncHooksTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @After fun clear() {
        SyncHooks.afterSync.clear()
        SyncHooks.afterPeriodic.clear()
        SyncHooks.accountWiped.clear()
    }

    @Test fun `every round that ran is reported with its result, what it fetched and when it began`() = runBlocking {
        val rig = Rig()
        val rounds = ArrayList<SyncRound>()
        rig.engine.onRound = { rounds += it }
        rig.server.put(task("a"))

        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.TASKS))
        rig.now += 1000
        rig.server.offline = true
        assertEquals(SyncResult.Offline, rig.engine.sync(Parts.ALL, byUser = true))

        assertEquals(
            listOf(SyncRound(SyncResult.Ok, Parts.TASKS, rig.now - 1000), SyncRound(SyncResult.Offline, Parts.ALL, rig.now)),
            rounds,
        )
    }

    @Test fun `the report comes after the tasks are on the phone, and a change made in it is sent by a next round`() = runBlocking {
        val rig = Rig()
        rig.server.put(task("a"))
        var seen: List<String>? = null
        rig.engine.onRound = { round ->
            if (seen == null && round.result == SyncResult.Ok) {
                seen = rig.titles()
                rig.repo.editTask("a") { put("location_notified", kotlinx.serialization.json.JsonPrimitive(true)) }
            }
        }
        rig.repo.refresh()
        assertEquals(listOf("a"), seen)
        assertTrue("PATCH /api/tasks/a" in rig.transport.writes())
        assertEquals(0, rig.state().waiting)
    }

    @Test fun `a report that throws does not change how the round ended`() = runBlocking {
        val rig = Rig()
        rig.engine.onRound = { error("a feature's own trouble") }
        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.TASKS))
        assertEquals(SyncResult.Ok, rig.engine.sync(Parts.TASKS))
    }

    @Test fun `a hook that throws does not stop the hooks after it`() = runBlocking {
        val log = ArrayList<String>()
        val round = SyncRound(SyncResult.Ok, Parts.TASKS, 5)
        SyncHooks.afterSync += { _, _ -> error("first") }
        SyncHooks.afterSync += { c, r -> log += "sync ${c === context} ${r.startedAt}" }
        SyncHooks.afterPeriodic += { error("first") }
        SyncHooks.afterPeriodic += { c -> log += "periodic ${c === context}" }
        SyncHooks.accountWiped += { error("first") }
        SyncHooks.accountWiped += { c -> log += "wiped ${c === context}" }

        SyncHooks.runAfterSync(context, round)
        SyncHooks.runAfterPeriodic(context)
        SyncHooks.runAccountWiped(context)

        assertEquals(listOf("sync true 5", "periodic true", "wiped true"), log)
    }

    @Test fun `a request as the logged-in account carries its key, and is nothing without a login`() = runBlocking {
        val rig = Rig()
        rig.server.intercept = { r -> if (r.line() == "POST /api/device") json("""{"ok":true}""") else null }
        val body = TickJson.parseToJsonElement("""{"name":"Phone","location":"always"}""")

        val res = rig.engine.call("POST", "/api/device", body)

        assertTrue(res is ApiResult.Ok)
        val sent = rig.transport.requests.single()
        assertEquals("Bearer tick_test", sent.headers["Authorization"])
        assertEquals(body, TickJson.parseToJsonElement(sent.body!!))

        rig.server.offline = true
        assertEquals(ApiResult.Offline, rig.engine.call("POST", "/api/device", body))
        assertNull(Rig(account = null).engine.call("POST", "/api/device", body))
    }

    @Test fun `logging out and logging in both say that the account's data went`() = runBlocking {
        val rig = Rig()
        var wiped = 0
        val repo = TickRepository(
            rig.accounts, rig.store, rig.engine, Login(rig.api, "Test phone"),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), io = Dispatchers.Unconfined, clock = { rig.now },
            onWiped = { wiped++ },
        )
        repo.refresh()
        assertEquals(0, wiped)
        repo.logout(agreed = 99)
        assertEquals(1, wiped)
        rig.server.token = "tick_next" // logging out ended the key it had
        assertTrue(repo.loginWithKey("tick.test", "tick_next") is LoginResult.Ok)
        assertEquals(2, wiped)
    }

    @Test fun `a key the server no longer takes also says so`() = runBlocking {
        val rig = Rig()
        var wiped = 0
        val repo = TickRepository(
            rig.accounts, rig.store, rig.engine, Login(rig.api, "Test phone"),
            scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), io = Dispatchers.Unconfined, clock = { rig.now },
            onWiped = { wiped++ },
        )
        rig.server.token = "tick_other"
        assertEquals(SyncResult.Unauthorized, repo.refresh())
        assertEquals(1, wiped)
    }
}
