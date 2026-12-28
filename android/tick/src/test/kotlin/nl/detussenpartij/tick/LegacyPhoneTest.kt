package nl.detussenpartij.tick

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Looper
import android.os.PowerManager
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import nl.detussenpartij.tick.core.sync.SyncRound
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowToast

/**
 * What milestone 4C added between the copied classes and the data layer: a recording that goes up as it is, a subtask,
 * trading a pairing code for a key, and the pairing link itself (PairActivity), which nothing outside the app can
 * reach as long as Tick Next lives next to the current app.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyPhoneTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        LegacyFakes.installPhone(app, rig)
        prefs.edit().putString("token", "tick_test").commit()
    }

    @After fun tearDown() {
        LegacyFakes.reset()
    }

    /** The server trades the code for [key] of the account [user]. */
    private fun redeems(key: String = "tick_new", user: String = "u1") {
        rig.server.key = key
        rig.server.answers["POST /api/pair/redeem"] = HttpResponse(200, """{"key":"$key","user_id":"$user"}""")
    }

    private fun redeemed(): List<JSONObject> = rig.server.requests.filter { it.url.endsWith("/api/pair/redeem") }.map { JSONObject(it.body!!) }

    /** Lets the activity's own threads and the main thread finish, until [done] or five seconds passed. */
    private fun settle(done: () -> Boolean) {
        val until = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < until) {
            shadowOf(Looper.getMainLooper()).idle()
            if (done()) return
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun link(code: String = "abc123", base: String? = "https://tick.test", nonce: String? = null): Intent {
        val uri = Uri.Builder().scheme("tick").authority("pair").appendQueryParameter("code", code)
        if (base != null) uri.appendQueryParameter("base", base)
        if (nonce != null) uri.appendQueryParameter("nonce", nonce)
        return Intent(Intent.ACTION_VIEW, uri.build()).setClass(app, PairActivity::class.java)
    }

    // ---------- the adapter ----------

    @Test fun `a subtask goes under its task, in that task's list`() {
        val parent = rig.tasks.add("Groceries", "Home", null, "{}")!!
        val sub = rig.tasks.addSub("Milk", parent)
        assertNotNull(sub)
        val body = JSONObject(rig.server.writes().last().substringAfter("/api/tasks "))
        assertEquals("Milk", body.getString("title"))
        assertEquals(parent, body.getString("parent_id"))
        assertNull("a task that is gone takes no subtask", rig.tasks.addSub("Bread", "no-such-task"))
        assertNull(rig.tasks.addSub("  ", parent))
    }

    @Test fun `a recording goes up as it is, as the logged-in account`() {
        rig.server.answers["POST /api/voice/tasks"] = HttpResponse(200, """{"transcript":"buy milk","tasks":[]}""")
        val data = byteArrayOf(0, 1, 2, -1, 127)
        val reply = rig.tasks.upload("/api/voice/tasks", "audio/mp4", data, 1_000, 2_000)

        assertTrue(reply.ok)
        assertEquals("""{"transcript":"buy milk","tasks":[]}""", reply.body)
        val request = rig.server.requests.last()
        assertEquals("POST", request.method)
        assertEquals("https://tick.test/api/voice/tasks", request.url)
        assertEquals("audio/mp4", request.headers["Content-Type"])
        assertEquals("Bearer tick_test", request.headers["Authorization"])
        assertArrayEquals(data, request.bytes)
        assertNull(request.body)
    }

    @Test fun `what the server says about a recording it refuses comes back with its key and numbers`() {
        rig.server.answers["POST /api/voice/tasks"] = HttpResponse(429, """{"error":"no","key":"err.voice_limit","vars":{"max":20}}""")
        val refused = rig.tasks.upload("/api/voice/tasks", "audio/mp4", ByteArray(1), 1_000, 1_000)
        assertFalse(refused.ok)
        assertEquals(429, refused.status)
        assertEquals("err.voice_limit", refused.key)
        assertEquals(20, refused.number("max", 0))
        assertEquals(7, refused.number("other", 7))

        rig.server.offline = true
        assertEquals(LegacyTasks.Answer.OFFLINE, rig.tasks.upload("/api/voice/tasks", "audio/mp4", ByteArray(1), 1_000, 1_000).status)
        assertEquals(LegacyTasks.Answer.NO_ACCOUNT, LegacyRig(account = null).tasks.upload("/api/voice/tasks", "audio/mp4", ByteArray(1), 1_000, 1_000).status)
    }

    @Test fun `the adapter knows which Tick the phone is on`() {
        assertEquals("https://tick.test", rig.tasks.base())
        assertEquals("", LegacyRig(account = null).tasks.base())
    }

    // ---------- trading a pairing code ----------

    @Test fun `pairing again with the same account keeps the tasks, and the old key goes along so the server can clean up`() {
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        prefs.edit().putString("pairNonce", "n1").putLong("pairNonceAt", 5).commit()
        Prefs.setDeviceStatus(app, """{"old":true}""", 99)
        redeems()

        assertTrue(LegacyPhone.pair(app, "https://tick.test", " abc123 ").ok)

        val sent = redeemed().single()
        assertEquals("abc123", sent.getString("code"))
        assertEquals("the server moves this phone's calendars to the new key and drops the old one", "tick_test", sent.getString("old_key"))
        assertTrue(sent.getString("name").isNotEmpty())
        assertEquals("tick_new", rig.accounts.load()?.token)
        assertEquals("the tasks stay: it is the same account", 0, rig.wiped)
        assertEquals("the pairing secret is used up", "", Prefs.pairNonce(app))
        assertEquals(0L, Prefs.pairNonceAt(app))
        assertTrue("the server hears how this phone stands again, with the new key", rig.server.requests.any { it.url.endsWith("/api/device") && it.headers["Authorization"] == "Bearer tick_new" })
    }

    @Test fun `pairing with another account starts clean`() {
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        redeems(key = "tick_other", user = "u2")

        assertTrue(LegacyPhone.pair(app, "https://tick.test", "abc123").ok)
        assertEquals("u2", rig.accounts.load()?.userId)
        assertEquals(1, rig.wiped)
    }

    @Test fun `pairing with another Tick does not send this Tick's key there`() {
        redeems(key = "tick_other", user = "u9")
        assertTrue(LegacyPhone.pair(app, "https://other.test", "abc123").ok)
        val request = rig.server.requests.single { it.url.endsWith("/api/pair/redeem") }
        assertEquals("https://other.test/api/pair/redeem", request.url)
        assertFalse(JSONObject(request.body!!).has("old_key"))
        assertNull(request.headers["Authorization"])
    }

    @Test fun `a code the server does not take changes nothing`() {
        prefs.edit().putString("pairNonce", "n1").putLong("pairNonceAt", 5).commit()
        assertFalse(LegacyPhone.pair(app, "https://tick.test", "wrong").ok)
        assertEquals("tick_test", rig.accounts.load()?.token)
        assertEquals("n1", Prefs.pairNonce(app))
        assertEquals(0, rig.wiped)
    }

    // ---------- the pairing link ----------

    @Test fun `nothing outside the app reaches the pairing link while Tick Next lives next to the current app`() {
        assumeFalse("about Tick Next, not the build of the switch-over (SwitchTest)", BuildConfig.SWITCHED)
        val pm = app.packageManager
        val info = pm.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES).activities!!.single { it.name == PairActivity::class.java.name }
        assertFalse("not exported", info.exported)
        for (uri in listOf("tick://pair?code=abc&base=https%3A%2F%2Ftick.test", "tick://settings", "tick://settings?show=phonecal", "tick://sync")) {
            val view = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)
            assertEquals("$uri is not ours yet", emptyList<String>(), pm.queryIntentActivities(view, 0).map { it.activityInfo.name })
        }
        assertEquals("tick", LegacyInvariants.PAIR_SCHEME)
        assertEquals("pair", LegacyInvariants.PAIR_HOST)
    }

    @Test fun `a link without a code says that pairing failed and asks the server nothing`() {
        val activity = Robolectric.buildActivity(PairActivity::class.java, Intent(Intent.ACTION_VIEW, Uri.parse("tick://pair")).setClass(app, PairActivity::class.java)).setup().get()
        settle { activity.isFinishing }
        assertTrue(activity.isFinishing)
        assertEquals(app.getString(R.string.nat_pair_failed), ShadowToast.getTextOfLatestToast())
        assertEquals(0, redeemed().size)
    }

    @Test fun `a link for the Tick the phone is already on asks first, and Connect pairs and opens the app`() {
        redeems()
        val activity = Robolectric.buildActivity(PairActivity::class.java, link()).setup().get()
        settle { ShadowAlertDialog.getLatestAlertDialog() != null }
        val dialog = ShadowAlertDialog.getLatestAlertDialog()
        assertNotNull("logged in already: the app asks before it takes another key", dialog)
        assertEquals(0, redeemed().size)

        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle { activity.isFinishing }
        assertEquals("abc123", redeemed().single().getString("code"))
        assertEquals("tick_new", rig.accounts.load()?.token)
        assertTrue(activity.isFinishing)
        val opened = shadowOf(activity).nextStartedActivity
        assertEquals("the app itself", app.packageName, opened.component?.packageName ?: opened.`package`)
    }

    /** Whose code it is shows only after trading it; then the question comes, with how many changes go. */
    @Test fun `a code of somebody else asks before it takes changes and photos that were not sent`() {
        val what = app.getString(R.string.nat_unsent_changes, "1") + ", " + app.getString(R.string.nat_unsent_photos, "1")
        val kept = AttachHub.of(app, rig.repo).kept
        val mark = rig.repo.sessions.current()!!
        kept.expect(mark, "shot", "a")
        AttachPaths.camera(AttachPaths.root(app.cacheDir), "shot").also { it.parentFile!!.mkdirs() }.writeBytes(ByteArray(9))
        assertNotNull(kept.arrived(mark, "shot"))
        fun question(): Pair<PairActivity, android.app.AlertDialog> {
            ShadowAlertDialog.reset()
            val activity = Robolectric.buildActivity(PairActivity::class.java, link()).setup().get()
            settle { ShadowAlertDialog.getLatestAlertDialog() != null }
            val first = ShadowAlertDialog.getLatestAlertDialog()
            first.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            settle { ShadowAlertDialog.getLatestAlertDialog() !== first }
            val second = ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(app.getString(R.string.nat_lose_title), shadowOf(second).title)
            assertEquals(app.getString(R.string.nat_lose_other, what), shadowOf(second).message)
            return activity to second
        }
        rig.server.offline = true
        rig.tasks.add("Not sent", "Inbox", null, "{}")
        rig.server.offline = false
        redeems(key = "tick_other", user = "u2")
        rig.server.answers["POST /api/tasks"] = HttpResponse(503, "{}")

        val (back, dialog) = question()
        dialog.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        settle { back.isFinishing }
        assertTrue(back.isFinishing)
        assertEquals(app.getString(R.string.nat_lose_kept), ShadowToast.getTextOfLatestToast())
        // Trading the code ended the key this phone had: logged out, with what was not sent still there.
        settle { rig.wiped == 1 }
        assertNull(rig.accounts.load())
        assertEquals("nothing went", 1, runBlocking { rig.store.read { it.ops() } }.size)
        assertEquals(1, rig.wiped)
        assertEquals("nor the photo", 1, runBlocking { kept.waiting() })

        val (gone, again) = question()
        again.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
        settle { gone.isFinishing }
        assertEquals("u2", rig.accounts.load()?.userId)
        assertEquals(0, runBlocking { rig.store.read { it.ops() } }.size)
        assertEquals(2, rig.wiped)
    }

    @Test fun `Cancel leaves everything as it was`() {
        redeems()
        val activity = Robolectric.buildActivity(PairActivity::class.java, link(base = "https://other.test")).setup().get()
        settle { ShadowAlertDialog.getLatestAlertDialog() != null }
        ShadowAlertDialog.getLatestAlertDialog().getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
        settle { activity.isFinishing }
        assertTrue(activity.isFinishing)
        assertEquals(0, redeemed().size)
        assertEquals("tick_test", rig.accounts.load()?.token)
    }

    @Test fun `the question names the Tick, and says what a switch to another Tick takes from the phone`() {
        fun step(link: String, current: String, hasKey: Boolean) = PairPlan.decide(link, current, hasKey, "", 0, 1_000)
        val relink = step("tick://pair?code=a&base=https%3A%2F%2Ftick.test", "https://tick.test", true)
        assertEquals(app.getString(R.string.nat_pair_relink_title), PairActivity.title(app, relink))
        assertEquals(app.getString(R.string.nat_pair_relink_text, "tick.test"), PairActivity.message(app, relink))
        val first = step("tick://pair?code=a&base=https%3A%2F%2Ftick.test", "https://tick.test", false)
        assertEquals(app.getString(R.string.nat_pair_link_title), PairActivity.title(app, first))
        val new = step("tick://pair?code=a&base=https%3A%2F%2Ftick.test", "", false)
        assertEquals(app.getString(R.string.nat_pair_confirm_title, "tick.test"), PairActivity.title(app, new))
        assertEquals(app.getString(R.string.nat_pair_confirm_new, "tick.test"), PairActivity.message(app, new))
        val switch = step("tick://pair?code=a&base=https%3A%2F%2Fother.test", "https://tick.test", true)
        assertEquals(app.getString(R.string.nat_pair_confirm_title, "other.test"), PairActivity.title(app, switch))
        assertEquals(app.getString(R.string.nat_pair_confirm_switch, "tick.test", "other.test"), PairActivity.message(app, switch))
    }

    // ---------- the battery that was left as it is ----------

    @Test fun `the battery that was left counts again once the phone allowed it, also when only a sync saw that`() = runBlocking {
        val power = shadowOf(app.getSystemService(PowerManager::class.java))
        power.setIgnoringBatteryOptimizations(app.packageName, false)
        LegacyPhone.install()
        assertFalse(BatteryChoice.left(app))
        BatteryChoice.leave(app)
        val offline = SyncRound(SyncResult.Offline, Parts.ALL, 0)
        SyncHooks.runAfterSync(app, offline)
        assertTrue("still not allowed: the choice stays", BatteryChoice.left(app))
        Prefs.wipeAccountData(app, false)
        assertTrue("it is of this phone, not of the account", BatteryChoice.left(app))
        power.setIgnoringBatteryOptimizations(app.packageName, true)
        SyncHooks.runAfterSync(app, offline)
        power.setIgnoringBatteryOptimizations(app.packageName, false)
        assertFalse("allowed in between, and taken away: news again", BatteryChoice.left(app))
    }
}
