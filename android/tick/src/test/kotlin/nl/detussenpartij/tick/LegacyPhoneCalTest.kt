package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.CursorWrapper
import android.database.MatrixCursor
import android.net.Uri
import android.provider.CalendarContract
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.feature.PrefsUserSwitches
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.sync.Parts
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.feature.phonecal.PhoneCalSettings
import nl.detussenpartij.tick.feature.phonecal.Sending
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.appStage
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch

/** The calendar of the phone, as Android's calendar provider answers: the calendars, and the events in a window. */
class FakeCalendars : ContentProvider() {
    private class Event(val cal: Long, val title: String?, val begin: Long, val end: Long, val allDay: Boolean, val availability: Int?, val status: Int?, val self: Int?)

    private val calendars = ArrayList<Triple<Long, String?, String?>>()
    private val events = ArrayList<Event>()

    /** What was asked, as `calendars` or `events <ids>`. */
    val asked = CopyOnWriteArrayList<String>()

    fun calendar(id: Long, name: String?, account: String?) = apply { calendars += Triple(id, name, account) }

    fun event(cal: Long, title: String?, begin: Long, end: Long, allDay: Boolean = false, availability: Int? = 0, status: Int? = 1, self: Int? = 0) =
        apply { events += Event(cal, title, begin, end, allDay, availability, status, self) }

    /** How reading fails: `calendars` or `events`, and what the provider does then. Null: it works. */
    enum class Fails { NO_ANSWER, AT_ONCE, HALFWAY, SHORT }

    var fails: Pair<String, Fails>? = null

    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val what = if (uri.path.orEmpty().startsWith("/instances")) "events" else "calendars"
        val rows = answer(uri, projection, selectionArgs)
        return when (fails?.takeIf { it.first == what }?.second) {
            null -> rows
            Fails.NO_ANSWER -> null
            Fails.AT_ONCE -> error("the calendar app is being updated")
            Fails.HALFWAY -> object : CursorWrapper(rows) {
                override fun moveToNext() = if (position >= 0) error("the calendar app went away") else super.moveToNext()
            }
            // A provider that dies while its rows are read: Android then just says that there are no more.
            Fails.SHORT -> object : CursorWrapper(rows) {
                override fun getCount() = super.getCount() + 1
            }
        }
    }

    private fun answer(uri: Uri, projection: Array<out String>?, selectionArgs: Array<out String>?): Cursor {
        val out = MatrixCursor(projection)
        if (uri.path.orEmpty().startsWith("/instances")) {
            val ids = selectionArgs.orEmpty().toSet()
            asked += "events ${ids.sorted().joinToString(",")}"
            for (e in events.filter { it.cal.toString() in ids }.sortedBy { it.begin }) {
                out.addRow(arrayOf<Any?>(e.cal, e.title, e.begin, e.end, if (e.allDay) 1 else 0, e.availability, e.status, e.self))
            }
        } else {
            asked += "calendars"
            for ((id, name, account) in calendars) out.addRow(arrayOf<Any?>(id, name, account))
        }
        return out
    }

    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/**
 * "Calendars on this phone" (PhoneCal, copied from the old app) on the data layer of the new one: what goes to the
 * server and how often, and what happens without the permission, without a login and with the feature switched off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyPhoneCalTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private val phone = FakeCalendars()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val now = System.currentTimeMillis()
    private val hour = 3_600_000L

    @Before fun setUp() {
        rig = LegacyRig()
        rig.server.calendars = true
        // What follows a round, as TickCore wires it in the app.
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        LegacyFakes.installPhone(app, rig)
        prefs.edit().putString("token", "tick_test").commit()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        phone.calendar(1, "Work", "sam@example.com").calendar(2, "Home", "sam@example.com").calendar(3, null, "")
        phone.event(1, "Meeting", now + hour, now + 2 * hour)
        answer("1", "2", "3")
    }

    @After fun tearDown() {
        LegacyFakes.reset()
    }

    /** The server takes what it gets and says which calendars of this phone it now has. */
    private fun answer(vararg known: String) {
        rig.server.answers["PUT /api/calendar/phone"] = HttpResponse(200, """{"feeds":[${known.joinToString(",") { """{"id":"f$it","cal":"$it"}""" }}]}""")
    }

    private fun sent(): List<JSONObject> = rig.server.requests.filter { it.method == "PUT" }.map { JSONObject(it.body!!) }

    private fun sync() = runBlocking { rig.repo.refresh() }

    private fun tick(id: String, on: Boolean = true): Boolean = runBlocking {
        LegacyPhone.togglePhoneCal(app, id, on).also { if (it) LegacyPhone.sendPhoneCals(app) }
    }

    /** As if the last time it was sent is [minutes] ago. */
    private fun ago(minutes: Int) = prefs.edit().putLong("phoneCalsSent", System.currentTimeMillis() - minutes * 60_000L).commit()

    private fun state() = runBlocking { LegacyPhone.phoneCalState(app) }

    @Test fun `nothing is read or sent as long as no calendar is ticked`() {
        sync()
        sync()
        assertEquals(emptyList<String>(), rig.server.lines().filter { it.startsWith("PUT") })
        assertEquals("the phone's calendar is not opened either", emptyList<String>(), phone.asked.toList())
    }

    /** After the switch-over: ticked in the app before this one, and the app was never opened since. */
    @Test fun `a calendar ticked before the update is sent by the first background round`() {
        Prefs.setPhoneCals(app, "1", false)
        ago(20)
        runBlocking { rig.engine.sync(Parts.TASKS) }
        assertEquals("1", sent().single().getJSONArray("calendars").getJSONObject(0).getString("id"))
    }

    @Test fun `a ticked calendar goes to the server at once, with only the title and times of its events`() {
        sync()
        phone.event(1, "Day off", 1_900_000_000_000 / 86_400_000 * 86_400_000, 1_900_000_000_000 / 86_400_000 * 86_400_000 + 86_400_000, allDay = true, availability = 1)
        phone.event(1, "Cancelled", now + 3 * hour, now + 4 * hour, status = 2)
        phone.event(1, "Declined", now + 5 * hour, now + 6 * hour, self = 2)
        phone.event(2, "Not ticked", now + hour, now + 2 * hour)
        assertTrue(tick("1"))

        val body = sent().single()
        assertEquals("PUT /api/calendar/phone", rig.server.lines().last())
        assertTrue("the name of this phone, for the list on the computer", body.getString("device").isNotEmpty())
        assertTrue("the ticks changed: the server makes its list equal to this one", body.getBoolean("select"))
        val cal = body.getJSONArray("calendars").let { assertEquals(1, it.length()); it.getJSONObject(0) }
        assertEquals("1", cal.getString("id"))
        assertEquals("Work", cal.getString("name"))
        val events = cal.getJSONArray("events")
        assertEquals("a cancelled and a declined event do not count", listOf("Meeting", "Day off"), (0 until events.length()).map { events.getJSONObject(it).getString("title") })
        val meeting = events.getJSONObject(0)
        assertEquals(setOf("title", "start", "end", "allDay", "free"), meeting.keys().asSequence().toSet())
        assertEquals(now + hour, meeting.getLong("start"))
        assertEquals(now + 2 * hour, meeting.getLong("end"))
        assertFalse(meeting.getBoolean("allDay"))
        assertFalse(meeting.getBoolean("free"))
        val day = events.getJSONObject(1)
        assertEquals("a whole day goes as its date", "2030-03-17", day.getString("start"))
        assertEquals("2030-03-18", day.getString("end"))
        assertTrue(day.getBoolean("free"))
        assertEquals("1", Prefs.phoneCals(app))
        assertFalse(Prefs.phoneCalsDirty(app))
        assertEquals("only the ticked calendar is read", listOf("calendars", "events 1"), phone.asked.toList())
    }

    @Test fun `an unchanged calendar is sent at most once per 14 minutes, however often the app syncs`() {
        sync()
        tick("1")
        repeat(5) { sync() }
        assertEquals("opening the app, a tick in the widget, the queue: none of them sends the calendar again", 1, sent().size)

        ago(13)
        sync()
        assertEquals(1, sent().size)

        ago(14)
        sync()
        assertEquals("the 15-minute job does send it every round", 2, sent().size)
        assertFalse("nothing was ticked: the server only gets the events", sent().last().getBoolean("select"))
        sync()
        assertEquals(2, sent().size)
    }

    @Test fun `a new tick is sent at once, also within the 14 minutes`() {
        sync()
        tick("1")
        tick("2")
        assertEquals(2, sent().size)
        val second = sent().last()
        assertTrue(second.getBoolean("select"))
        assertEquals(listOf("1", "2"), (0..1).map { second.getJSONArray("calendars").getJSONObject(it).getString("id") })

        tick("1", on = false)
        assertEquals("also a tick taken away: the server must hear it", 3, sent().size)
        assertEquals(1, sent().last().getJSONArray("calendars").length())
        assertEquals("2", Prefs.phoneCals(app))
    }

    @Test fun `on a Tick without calendars nothing is sent`() {
        rig.server.calendars = false
        sync()
        tick("1")
        sync()
        assertEquals(0, sent().size)
        assertTrue("the tick waits", Prefs.phoneCalsDirty(app))

        rig.server.calendars = true
        sync()
        sync()
        assertEquals("once this Tick says it has calendars, the tick that waited goes", 1, sent().size)
    }

    @Test fun `without the permission nothing is read or sent, and the block says what to do`() {
        sync()
        tick("1")
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        phone.asked.clear()
        ago(20)
        sync()

        assertEquals(1, sent().size)
        assertEquals(emptyList<String>(), phone.asked.toList())
        val state = state()
        assertFalse(state.permitted)
        assertEquals(emptyList<LegacyPhone.PhoneCalRow>(), state.rows)
        assertEquals(app.getString(R.string.nat_phonecal_error_permission), state.status)

        // Allowed again: the message goes, and the next round sends.
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        LegacyPhone.phoneCalPermissionAnswered(app)
        assertTrue(state().permitted)
        assertFalse(state().status == app.getString(R.string.nat_phonecal_error_permission))
        sync()
        assertEquals(2, sent().size)
    }

    @Test fun `logged out nothing is read or sent`() {
        sync()
        tick("1")
        val before = rig.server.requests.size
        prefs.edit().remove("token").commit()
        phone.asked.clear()
        ago(60)
        runBlocking { LegacyPhone.sendPhoneCals(app) }
        assertEquals(before, rig.server.requests.size)
        assertEquals(emptyList<String>(), phone.asked.toList())
    }

    @Test fun `switched off the server is told once to forget this phone's calendars, and nothing is read any more`() {
        sync()
        tick("1")
        tick("2")
        phone.asked.clear()

        PrefsUserSwitches(app).set("phonecal", false)
        LegacyPhone.phoneCalSwitched()
        val forget = sent().last()
        assertEquals(3, sent().size)
        assertTrue(forget.getBoolean("select"))
        assertEquals("an empty list with select: the server drops what it had of this phone", 0, forget.getJSONArray("calendars").length())

        ago(60)
        sync()
        sync()
        assertEquals("told once", 3, sent().size)
        assertEquals("the phone's calendar is not opened while the feature is off", emptyList<String>(), phone.asked.toList())
        assertEquals("the ticks stay on the phone", "1,2", Prefs.phoneCals(app))

        // On again: the whole list goes to the server again, as after a tick.
        PrefsUserSwitches(app).set("phonecal", true)
        LegacyPhone.phoneCalSwitched()
        val again = sent().last()
        assertEquals(4, sent().size)
        assertTrue(again.getBoolean("select"))
        assertEquals(2, again.getJSONArray("calendars").length())
        sync()
        assertEquals(4, sent().size)
    }

    @Test fun `switched off without a connection the server hears it at the next round that works`() {
        sync()
        tick("1")
        PrefsUserSwitches(app).set("phonecal", false)
        rig.server.offline = true
        LegacyPhone.phoneCalSwitched()
        assertFalse(Prefs.phoneCalsOffSent(app))

        rig.server.offline = false
        sync()
        assertTrue(Prefs.phoneCalsOffSent(app))
        assertEquals(0, sent().last().getJSONArray("calendars").length())
    }

    @Test fun `switched off with nothing ever ticked nothing is sent at all`() {
        sync()
        PrefsUserSwitches(app).set("phonecal", false)
        LegacyPhone.phoneCalSwitched()
        sync()
        assertEquals(0, sent().size)
    }

    @Test fun `a calendar the server no longer has loses its tick`() {
        sync()
        tick("1")
        tick("2")
        // Unlinked on the computer.
        answer("2")
        ago(20)
        sync()
        assertEquals("2", Prefs.phoneCals(app))
        assertEquals(listOf(false, true, false), state().rows.map { it.checked })
    }

    @Test fun `a calendar that left the phone is no longer sent`() {
        sync()
        prefs.edit().putString("phoneCals", "1,9").putBoolean("phoneCalsDirty", true).commit()
        answer("1")
        runBlocking { LegacyPhone.sendPhoneCals(app) }
        val body = sent().single()
        assertEquals(1, body.getJSONArray("calendars").length())
        assertEquals("1", Prefs.phoneCals(app))
    }

    @Test fun `a calendar that cannot be read just now is not a calendar that went away`() {
        sync()
        tick("1")
        tick("2")
        val before = sent().size
        for (what in listOf("calendars", "events")) for (how in FakeCalendars.Fails.entries) {
            phone.fails = what to how
            ago(20)
            sync()
            assertEquals("$what $how: nothing is sent", before, sent().size)
            assertEquals("$what $how: the ticks stay", "1,2", Prefs.phoneCals(app))
            assertEquals("$what $how: the block says so", app.getString(R.string.nat_phonecal_error_read), state().status)
            assertEquals("not \"no calendars on this phone\"", what == "calendars", state().unread)
        }
        // The next round that can read sends everything as before.
        phone.fails = null
        sync()
        assertEquals(before + 1, sent().size)
        assertFalse("not as a choice of fewer calendars", sent().last().getBoolean("select"))
        assertEquals(2, sent().last().getJSONArray("calendars").length())
        assertEquals("", Prefs.phoneCalsError(app))
    }

    @Test fun `an answer that names no calendars at all does not take the ticks away`() {
        sync()
        tick("1")
        for (answer in listOf("{}", """{"feeds":null}""", """{"feeds":[{"id":"f1"}]}""", "[]", "<html>")) {
            rig.server.answers["PUT /api/calendar/phone"] = HttpResponse(200, answer)
            ago(20)
            sync()
            assertEquals(answer, "1", Prefs.phoneCals(app))
            assertTrue(answer, Prefs.phoneCalsError(app).isNotEmpty())
        }
        // An empty list is an answer: all of them were unlinked on the computer.
        answer()
        ago(20)
        sync()
        assertEquals("", Prefs.phoneCals(app))
    }

    @Test fun `all ticks taken away goes to the server also when the calendar cannot be read`() {
        sync()
        tick("1")
        phone.fails = "calendars" to FakeCalendars.Fails.AT_ONCE
        answer()
        tick("1", on = false)
        assertEquals(0, sent().last().getJSONArray("calendars").length())
        assertTrue(sent().last().getBoolean("select"))
    }

    @Test fun `when sending fails the block says why, and the next round tries again`() {
        sync()
        rig.server.offline = true
        tick("1")
        assertEquals(app.getString(R.string.nat_phonecal_error_send, app.getString(R.string.nat_error_offline)), state().status)
        assertTrue(Prefs.phoneCalsDirty(app))

        rig.server.offline = false
        rig.server.answers["PUT /api/calendar/phone"] = HttpResponse(500, """{"error":"no","key":"err.server","vars":{}}""")
        runBlocking { LegacyPhone.sendPhoneCals(app) }
        assertEquals(app.getString(R.string.nat_phonecal_error_send, app.getString(R.string.nat_error_server, "500")), state().status)

        answer("1")
        sync()
        assertEquals("", Prefs.phoneCalsError(app))
        assertFalse(Prefs.phoneCalsDirty(app))
        assertTrue(state().status.startsWith("1 "))
    }

    @Test fun `the block lists the calendars of the phone with their account, and takes at most ten ticks`() {
        sync()
        assertEquals(
            listOf("Work" to "sam@example.com", "Home" to "sam@example.com", app.getString(R.string.nat_phonecal_unnamed) to null),
            state().rows.map { it.name to it.account },
        )
        assertEquals(app.getString(R.string.nat_phonecal_status_off), state().status)
        assertEquals(10, LegacyPhone.MAX_PHONE_CALS)
        prefs.edit().putString("phoneCals", (11..20).joinToString(",")).commit()
        assertFalse("an eleventh is refused", tick("1"))
        assertFalse(state().rows.first().checked)
        assertTrue("taking one away is always allowed", runBlocking { LegacyPhone.togglePhoneCal(app, "11", false) })
    }

    @Test fun `a phone without calendars says so, and nothing else`() {
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, FakeCalendars())
        val state = state()
        assertTrue(state.permitted)
        assertEquals(emptyList<LegacyPhone.PhoneCalRow>(), state.rows)
        assertEquals("\"tick a calendar\" would make no sense here", "", state.status)
    }

    @Test fun `the account going takes the ticks along, also the note that the server was told to forget`() {
        sync()
        tick("1")
        PrefsUserSwitches(app).set("phonecal", false)
        LegacyPhone.phoneCalSwitched()
        assertTrue(prefs.all.keys.containsAll(listOf("phoneCals", "phoneCalsSent", "phoneCalsOffSent")))
        Prefs.wipeAccountData(app, false)
        assertEquals(emptySet<String>(), prefs.all.keys intersect LegacyInvariants.PHONE_WIPED.toSet())
    }

    // ---------- the block in Settings ----------

    @Test fun `a calendar ticked right before the phone is turned is sent, and the turned screen says so`() {
        sync()
        var read = 0
        val sample = SampleTick("en", wrap = { inner -> HttpTransport { r -> if ("/api/calendar" in r.url) read++; inner.send(r) } })
        appStage(sample, "en", content = { PhoneCalSettings() }) {
            until("the calendars") { has("Work") }
            val before = read
            val hold = CountDownLatch(1)
            rig.server.hold = hold
            click("Work")
            until("it is on its way") { rig.server.lines().any { it.startsWith("PUT") } }
            turn(891)
            until("still on its way") { has(app.getString(R.string.nat_phonecal_sending)) }
            hold.countDown()
            val done = app.getString(R.string.nat_phonecal_status_on_one, "1", "").trim()
            until("sent") { all().any { it.startsWith(done) } }
            until("the rest of the app hears of it") { read > before }
            assertEquals(1, sent().size)
        }
    }

    @Test fun `what is on its way for one login is not said to who logs in next`() {
        val (sam, alex) = rig.sessions.current()!! to LegacyRig().sessions.current()!!
        Sending.start(sam)
        Sending.start(sam)
        Sending.end(sam)
        assertTrue("the second tick is still on its way", Sending.busy(sam))
        assertFalse(Sending.busy(alex) || Sending.busy(null))
        Sending.end(sam)
        assertFalse(Sending.busy(sam))
    }
}
