package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Build
import android.provider.CalendarContract
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.PhoneCalLinks.Taken
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.calendar.CalendarLink.Kind
import nl.detussenpartij.tick.core.calendar.CalendarLink.Proof
import nl.detussenpartij.tick.core.calendar.CalendarNotice
import nl.detussenpartij.tick.core.calendar.LinkMemory
import nl.detussenpartij.tick.core.calendar.LinkPlan
import nl.detussenpartij.tick.core.calendar.Take
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.sync.SyncHooks
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver

/**
 * [PhoneCalLinks] against a Tick that keeps linked calendars as the real one does ([CalendarTick]): what the phone
 * recognises, what it sends for that (nothing), and taking a calendar over from an app that is gone, also when that
 * stops half-way. Which calendar is which, and what follows from it, is tested in `CalendarLinksTest` of `:core`.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PhoneCalLinksTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private lateinit var rig: LegacyRig
    private lateinit var tick: CalendarTick
    private val phone = FakeCalendars()
    private val prefs get() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = System.currentTimeMillis()
    private val here = DeviceStatus.deviceName(Build.MANUFACTURER, Build.MODEL)

    private fun at(title: String, days: Int) = Triple(title, now + days * day + hour, now + days * day + 2 * hour)
    private val work = listOf(at("Dentist", 2), at("Lunch with Alex", 3), at("Review", 9), at("Garage", 20))
    private val home = listOf(at("Secret party", 4), at("Doctor", 5), at("Swimming", 6))

    @Before fun setUp() {
        phone.calendar(1, "Work", "sam@example.com").calendar(2, "Home", "sam@example.com")
        for ((t, b, e) in work) phone.event(1, t, b, e)
        for ((t, b, e) in home) phone.event(2, t, b, e)
        start(Account("https://tick.test", "tick_test", "u1", Account.KIND_APP))
    }

    private fun start(account: Account) {
        rig = LegacyRig(account)
        rig.now = now
        tick = CalendarTick { rig.now }
        rig.server.calendars = true
        rig.server.unlink = true
        rig.server.linked = tick
        rig.engine.onRound = { round -> SyncHooks.runAfterSync(app, round) }
        LegacyFakes.install(app, rig, FakeGeofences(), FakeActivities())
        LegacyFakes.installPhone(app, rig)
        prefs.edit().putString("token", "tick_test").commit()
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        runBlocking { rig.repo.load() }
        sync()
        tick.asked.clear()
    }

    @After fun tearDown() = LegacyFakes.reset()

    private fun sync() = runBlocking { rig.repo.refresh() }

    /** What the page does when it opens. */
    private fun open(): LinkPlan = runBlocking {
        PhoneCalLinks.renew(app, rig.repo, rig.now)
        PhoneCalLinks.check(app, rig.repo, rig.now)
    }

    private fun take(cal: String = "1", feed: String): Taken = runBlocking { PhoneCalLinks.take(app, rig.repo, cal, feed) }

    private fun toggle(id: String, on: Boolean = true) = runBlocking { LegacyPhone.togglePhoneCal(app, id, on).also { if (it) LegacyPhone.sendPhoneCals(app) } }

    private fun memory() = LinkMemory.of(Prefs.phoneCalsLinks(app))

    private fun mine() = tick.feeds.filter { it.key == CalendarTick.ME }

    private fun later(ms: Long) {
        rig.now += ms
        // PhoneCal and the hook after a round look at the clock of the phone.
        prefs.edit().putLong("phoneCalsSent", prefs.getLong("phoneCalsSent", 0) - ms).commit()
        val m = memory()
        m.taking?.let { t -> prefs.edit().putString("phoneCalsLinks", m.copy(taking = t.copy(tried = t.tried - ms)).text()).commit() }
    }

    // ---------- recognising ----------

    @Test fun `a calendar that is in Tick is recognised, and nothing of the phone's calendars is sent for it`() {
        tick.link("Work", work, device = here)
        val row = open().rows.getValue("1")
        assertEquals(Kind.IN, row.kind)
        assertEquals(setOf("1"), memory().links.keys)
        sync()
        assertEquals("one question to the server", listOf("POST refresh"), tick.asked)
        val said = rig.server.requests.joinToString("\n") { it.url + it.body.orEmpty() } + rig.server.requests.joinToString { it.headers.toString() }
        for (word in work.map { it.first } + home.map { it.first } + "sam@example.com") assertFalse(word, word in said)
        assertEquals("nothing is ticked by itself", "", Prefs.phoneCals(app))
    }

    @Test fun `opening the page again asks nothing within five minutes, and never more than once`() {
        tick.link("Work", work)
        repeat(4) { open() }
        assertEquals(1, tick.asked.size)
        later(6 * 60_000)
        open()
        assertEquals(2, tick.asked.size)
    }

    @Test fun `without a connection the last known state is there, also when the phone's calendar cannot be read`() {
        tick.link("Work", work)
        open()
        rig.server.offline = true
        later(3 * day)
        assertEquals(Kind.IN, open().rows.getValue("1").kind)
        val asked = phone.asked.size
        assertEquals("what is known comes without reading anything", Kind.IN, runBlocking { PhoneCalLinks.known(app, rig.repo, rig.now) }.rows.getValue("1").kind)
        assertEquals(asked, phone.asked.size)
        phone.fails = "calendars" to FakeCalendars.Fails.AT_ONCE
        assertEquals(Kind.IN, open().rows.getValue("1").kind)
        shadowOf(app).denyPermissions(Manifest.permission.READ_CALENDAR)
        assertEquals(Kind.IN, open().rows.getValue("1").kind)
    }

    @Test fun `the Calendar does not read the phone as long as nothing was recognised`() {
        tick.link("Old work", home, device = "Tablet", ago = 5 * day)
        runBlocking { rig.repo.calendars.refresh() }
        val notice = runBlocking { PhoneCalLinks.check(app, rig.repo, rig.now, onlyKnown = true) }.notice
        assertTrue(notice is CalendarNotice.Silent)
        assertEquals(emptyList<String>(), phone.asked.toList())
        runBlocking { PhoneCalLinks.hide(app, notice!!.key) }
        assertNull(runBlocking { PhoneCalLinks.check(app, rig.repo, rig.now, onlyKnown = true) }.notice)
    }

    @Test fun `a ticked calendar stays ticked and is still sent when it is there through something else too`() {
        toggle("1")
        tick.link("Work", work, device = "Tablet")
        rig.now += 6 * 60_000
        assertEquals(Kind.TWICE, open().rows.getValue("1").kind)
        assertEquals("1", Prefs.phoneCals(app))
        val before = tick.asked.count { it == "PUT" }
        later(20 * 60_000)
        sync()
        assertEquals(before + 1, tick.asked.count { it == "PUT" })
        assertEquals(1, mine().size)
    }

    @Test fun `ticked before the server said which are ours - the next round asks it, and then it is said`() {
        // As after an update from before that was kept: ticked and sent, nothing known of it.
        toggle("2")
        prefs.edit().remove("phoneCalsOwn").commit()
        tick.link("Home", home.take(1), device = here)
        rig.now += 6 * 60_000
        val before = PhoneCalLinks.ownChanges.value
        assertTrue("which of the two is ours is not known", open().rows.isEmpty())
        sync()
        assertTrue("an open page looks again", PhoneCalLinks.ownChanges.value > before)
        assertEquals(Kind.TWICE to Proof.LIKELY, open().rows["2"]?.let { it.kind to it.proof })
    }

    @Test fun `no longer from this phone - only this one goes, and nothing ticks it again`() {
        toggle("2")
        val other = tick.link("Home", home.take(1), device = here)
        rig.now += 6 * 60_000
        assertTrue(open().rows.getValue("2").mayLeave)
        prefs.edit().putString("phoneCalsLinks", memory().copy(waiting = LinkMemory.Waiting("2", other.id, rig.now)).text()).commit()
        runBlocking {
            assertEquals(PhoneCalLinks.Left.DONE, PhoneCalLinks.leave(app, rig.repo, "2", other.id))
            LegacyPhone.sendPhoneCals(app)
            // The list of before is still there.
            val between = PhoneCalLinks.check(app, rig.repo, rig.now)
            assertTrue("${between.rows}", between.rows.isEmpty())
            rig.repo.calendars.refresh()
        }
        assertEquals(listOf(other), tick.feeds)
        assertEquals(setOf("2"), open().maybe.keys)
        tick.feeds -= other
        later(20 * 60_000)
        sync()
        assertTrue(open().rows.isEmpty())
        sync()
        assertEquals("", Prefs.phoneCals(app))
        assertTrue(tick.feeds.isEmpty())
    }

    @Test fun `no longer from this phone, but the other app was just removed - the last one stays`() {
        toggle("1")
        val other = tick.link("Work", work, device = here)
        rig.now += 6 * 60_000
        assertTrue(open().rows.getValue("1").mayLeave)
        // Without an answer of the server nothing changes either.
        rig.server.offline = true
        assertEquals(PhoneCalLinks.Left.NOT_ASKED, runBlocking { PhoneCalLinks.leave(app, rig.repo, "1", other.id) })
        rig.server.offline = false
        tick.feeds -= other
        assertTrue("the page does not know it yet", open().rows.getValue("1").mayLeave)
        assertEquals(PhoneCalLinks.Left.LAST, runBlocking { PhoneCalLinks.leave(app, rig.repo, "1", other.id) })
        assertEquals("1", Prefs.phoneCals(app))
        sync()
        assertEquals(1, mine().size)
        assertTrue("and it is not said to be there twice any more", open().rows.isEmpty())
    }

    @Test fun `no longer from this phone, of one that was certain - in Tick through the other one, also with the list of before`() {
        toggle("1")
        val other = tick.link("Work", work, device = here)
        rig.now += 6 * 60_000
        assertEquals(Proof.CERTAIN, open().rows.getValue("1").proof)
        runBlocking {
            PhoneCalLinks.leave(app, rig.repo, "1", other.id)
            LegacyPhone.sendPhoneCals(app)
            assertEquals(other.id, PhoneCalLinks.check(app, rig.repo, rig.now).rows.getValue("1").feed)
            rig.repo.calendars.refresh()
        }
        assertEquals(Kind.IN to other.id, open().rows.getValue("1").let { it.kind to it.feed })
        assertEquals("", Prefs.phoneCals(app))
    }

    @Test fun `a calendar that fell away is asked about, and leaving it makes it an ordinary one`() {
        val feed = tick.link("Work", work, device = "Tablet")
        open()
        tick.feeds -= feed
        later(6 * 60_000)
        assertEquals(Kind.GONE, open().rows.getValue("1").kind)
        assertEquals("", Prefs.phoneCals(app))
        runBlocking { PhoneCalLinks.forget(app, "1") }
        assertTrue(open().rows.isEmpty())
    }

    @Test fun `what is remembered is of one login`() {
        tick.link("Work", work)
        open()
        toggle("2")
        PhoneCalLinks.loggedIn(app)
        assertTrue(prefs.all.keys.containsAll(listOf("phoneCalsOwn", "phoneCalsLinks", "phoneCalsLogin")))
        Prefs.wipeAccountData(app, false)
        assertEquals(emptySet<String>(), prefs.all.keys intersect LegacyInvariants.PHONE_WIPED.toSet())
    }

    @Test fun `a Tick without linked calendars is not asked for more than that`() {
        rig.server.linked = null
        rig.server.calendars = false
        sync()
        assertTrue(open().rows.isEmpty() && open().stale.isEmpty())
    }

    // ---------- the old app is gone ----------

    @Test fun `one tap - first this phone sends, and only then the other one goes`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        val row = open().rows.getValue("1")
        assertEquals(Take.TAP, row.take)
        tick.asked.clear()
        tick.before = { what -> if (what.startsWith("DELETE")) assertEquals("it is there already", 1, mine().size) }
        assertEquals(Taken.DONE, take(feed = old.id))
        assertEquals(listOf("PUT", "DELETE ${old.id}", "POST refresh"), tick.asked)
        assertEquals(listOf("Work"), tick.feeds.map { it.name })
        assertEquals(1, mine().size)
        assertNull(memory().taking)
        assertTrue("an ordinary calendar of this phone now", open().rows.isEmpty())
    }

    @Test fun `right after logging in, with an old app that sent an hour ago, nothing is sent`() {
        tick.link("Work", work, device = here, ago = 4 * hour)
        PhoneCalLinks.loggedIn(app)
        val row = open().rows.getValue("1")
        assertTrue(row.sinceLogin)
        assertEquals("not with one tap yet", Take.PAGE, row.take)
        assertEquals(now - 4 * hour + 49 * hour, row.takeFrom)
        sync()
        assertFalse("PUT" in tick.asked)
        later(45 * hour + 60_000)
        assertEquals(Take.TAP, open().rows.getValue("1").take)
    }

    @Test fun `the other device wakes up after this phone sent - what was only just ticked goes again`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        tick.before = { what -> if (what.startsWith("DELETE")) old.ok = rig.now }
        assertEquals(Taken.AWAKE, take(feed = old.id))
        assertEquals("nothing is there twice", listOf(old), tick.feeds)
        assertEquals("", Prefs.phoneCals(app))
        assertEquals(Kind.IN, open().rows.getValue("1").kind)
    }

    @Test fun `it wakes up and the untick cannot be sent either - the next round does it`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        tick.before = { what ->
            if (what.startsWith("DELETE")) {
                old.ok = rig.now
                rig.server.during = { rig.server.offline = true }
            }
        }
        assertEquals(Taken.AWAKE, take(feed = old.id))
        assertEquals("still there twice", 2, tick.feeds.size)
        assertTrue(Prefs.phoneCalsDirty(app))
        tick.before = {}
        rig.server.during = {}
        rig.server.offline = false
        sync()
        assertEquals(listOf(old), tick.feeds)
    }

    @Test fun `it wakes up while this phone sent the calendar already - the tick of the person stays, with the warning`() {
        toggle("1")
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        rig.now += 6 * 60_000
        assertEquals(Kind.TWICE to Take.TAP, open().rows.getValue("1").let { it.kind to it.take })
        tick.before = { what -> if (what.startsWith("DELETE")) old.ok = rig.now }
        assertEquals(Taken.AWAKE, take(feed = old.id))
        assertEquals("1", Prefs.phoneCals(app))
        assertEquals(Kind.TWICE, open().rows.getValue("1").kind)
    }

    @Test fun `without a connection nothing goes, and the next round finishes it in the same order`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        rig.server.offline = true
        assertEquals(Taken.NOT_SENT, take(feed = old.id))
        assertEquals(listOf(old), tick.feeds)
        rig.server.offline = false
        tick.asked.clear()
        sync()
        assertEquals(listOf("PUT", "DELETE ${old.id}"), tick.asked.take(2))
        assertEquals(1, tick.feeds.size)
        assertNull(memory().taking)
    }

    @Test fun `the app is ended between sending and removing - the next round removes it, and until then it says twice`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        tick.before = { what -> if (what == "PUT") rig.server.during = { rig.server.during = {}; rig.server.offline = true } }
        assertEquals("sent, and no answer to the rest", Taken.LATER, take(feed = old.id))
        assertEquals(2, tick.feeds.size)
        tick.before = {}
        assertNotNull("kept on the phone", memory().taking)
        rig.server.offline = false
        later(6 * 60_000)
        assertEquals(Kind.TWICE, open().rows.getValue("1").kind)
        sync()
        assertEquals(1, mine().size)
        assertEquals(1, tick.feeds.size)
    }

    @Test fun `it was removed but the answer got lost - the next round takes not there for done`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        rig.server.answers["DELETE /api/calendar/feeds/${old.id}"] = HttpResponse(503, "")
        assertEquals(Taken.LATER, take(feed = old.id))
        rig.server.answers.clear()
        tick.feeds -= old
        later(20 * 60_000)
        sync()
        assertNull(memory().taking)
        assertEquals(1, tick.feeds.size)
    }

    @Test fun `trying again by itself is not done every round`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        val path = "DELETE /api/calendar/feeds/${old.id}"
        rig.server.answers[path] = HttpResponse(503, "")
        take(feed = old.id)
        repeat(5) { sync() }
        assertEquals("the tap, and one round", 2, rig.server.lines().count { it == path })
        later(15 * 60_000)
        sync()
        assertEquals(3, rig.server.lines().count { it == path })
    }

    @Test fun `the server will not remove it - said, still offered, and not asked again by itself`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        val path = "DELETE /api/calendar/feeds/${old.id}"
        rig.server.answers[path] = HttpResponse(403, """{"error":"no","key":"err.forbidden","vars":{}}""")
        assertEquals(Taken.REFUSED, take(feed = old.id))
        later(20 * 60_000)
        sync()
        assertEquals(1, rig.server.lines().count { it == path })
        val row = open().rows.getValue("1")
        assertTrue(row.failed && row.kind == Kind.TWICE && row.take == Take.TAP)
        rig.server.answers.clear()
        assertEquals(Taken.DONE, take(feed = old.id))
        assertEquals(1, tick.feeds.size)
    }

    @Test fun `unticked before it was done - nothing is removed`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        rig.server.offline = true
        take(feed = old.id)
        rig.server.offline = false
        toggle("1", on = false)
        later(20 * 60_000)
        sync()
        assertEquals(listOf(old), tick.feeds)
        assertFalse(tick.asked.any { it.startsWith("DELETE") })
        assertNull(memory().taking)
    }

    @Test fun `with ten ticks there is no room, and nothing changes`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        prefs.edit().putString("phoneCals", (11..20).joinToString(",")).commit()
        assertEquals(Taken.TOO_MANY, take(feed = old.id))
        assertEquals(listOf(old), tick.feeds)
        assertNull(memory().taking)
    }

    @Test fun `a Tick that cannot do it - unlinked on the page, and then this phone takes over at once`() {
        rig.server.unlink = false
        sync()
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        val row = open().rows.getValue("1")
        assertEquals(Take.PAGE, row.take)
        runBlocking { PhoneCalLinks.waitFor(app, "1", row, rig.now) }
        open()
        assertEquals("not unlinked yet: nothing is sent", listOf(old), tick.feeds)
        tick.feeds -= old
        assertTrue(open().rows.isEmpty())
        assertEquals("1", Prefs.phoneCals(app))
        assertEquals(1, mine().size)
        assertEquals(1, tick.feeds.size)
        assertFalse(tick.asked.any { it.startsWith("DELETE") })
    }

    @Test fun `unlinked on the computer while the app was closed - the next round takes over`() {
        rig.server.unlink = false
        sync()
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        val row = open().rows.getValue("1")
        runBlocking { PhoneCalLinks.waitFor(app, "1", row, rig.now) }
        tick.feeds -= old
        rig.now += 20 * 60_000
        runBlocking { PhoneCalLinks.afterSync(app, rig.now) }
        assertEquals(1, mine().size)
    }

    /** Somebody went to the page Linked calendars to unlink this one, and [back] comes back from it. */
    private fun waiting(): CalendarTick.Feed {
        rig.server.unlink = false
        sync()
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        val row = open().rows.getValue("1")
        runBlocking { PhoneCalLinks.waitFor(app, "1", row, rig.now) }
        tick.asked.clear()
        return old
    }

    private fun back() = runBlocking { PhoneCalLinks.backFromPage(app, rig.repo, System.currentTimeMillis()) }

    @Test fun `back from the page without a connection - the first round with one takes over, though the page was read a moment ago`() {
        val old = waiting()
        sync()
        tick.feeds -= old
        rig.server.offline = true
        back()
        assertEquals("", Prefs.phoneCals(app))
        rig.server.offline = false
        sync()
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
    }

    @Test fun `back without having unlinked - one question, and the rounds after it ask nothing for a while`() {
        val old = waiting()
        back()
        repeat(5) { sync() }
        assertEquals(listOf("POST refresh"), tick.asked)
        assertEquals(listOf(old), tick.feeds)
        assertNotNull("still waited for", memory().waiting)
    }

    @Test fun `a server that fails is not asked again every round`() {
        waiting()
        rig.server.answers["POST /api/calendar/refresh"] = HttpResponse(503, "")
        val before = rig.server.lines().count { "calendar/refresh" in it }
        back()
        repeat(5) { sync() }
        assertEquals(1, rig.server.lines().count { "calendar/refresh" in it } - before)
    }

    @Test fun `back from the page with nobody waiting - only the appointments are asked`() {
        tick.link("Work", work)
        open()
        tick.asked.clear()
        back()
        assertEquals(listOf("GET events"), tick.asked)
    }

    // ---------- this phone's own one was unlinked on the computer ----------

    /** This phone and a silent other device both have Work in Tick. */
    private fun doubled(): CalendarTick.Feed {
        toggle("1")
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        rig.now += 6 * 60_000
        assertEquals(Kind.TWICE to Take.TAP, open().rows.getValue("1").let { it.kind to it.take })
        return old
    }

    /** On the computer: the one this phone sends goes. */
    private fun unlinkMine() = tick.feeds.removeAll { it.key == CalendarTick.ME }

    private fun deletes() = tick.asked.count { it.startsWith("DELETE") }

    @Test fun `its own one unlinked on the computer - the tap sends it again before the other one goes`() {
        val old = doubled()
        unlinkMine()
        tick.asked.clear()
        tick.before = { what -> if (what.startsWith("DELETE")) assertEquals("it is there", 1, mine().size) }
        assertEquals(Taken.DONE, take(feed = old.id))
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
        assertTrue(tick.asked.indexOf("PUT") in 0 until tick.asked.indexOf("DELETE ${old.id}"))
        assertEquals("1", Prefs.phoneCals(app))
    }

    @Test fun `the tap brings back only that one, not another calendar that was unlinked on the computer`() {
        toggle("2")
        val old = doubled()
        unlinkMine()
        assertEquals(Taken.DONE, take(feed = old.id))
        assertEquals(listOf("1"), mine().map { it.cal })
        assertEquals("1", Prefs.phoneCals(app))
    }

    @Test fun `its own one unlinked - it is not said to be there twice, and the tick going off leaves a row`() {
        val old = doubled()
        unlinkMine()
        rig.now += 6 * 60_000
        assertEquals(Kind.IN, open().rows.getValue("1").kind)
        later(20 * 60_000)
        sync()
        assertEquals("", Prefs.phoneCals(app))
        val row = open().rows.getValue("1")
        assertEquals(Triple(Kind.IN, Take.TAP, 3), Triple(row.kind, row.take, row.silentDays))
        assertEquals(listOf(old), tick.feeds)
    }

    @Test fun `both unlinked - it is asked about, before and after the tick went off, and one tap brings it back`() {
        val old = doubled()
        unlinkMine()
        tick.feeds -= old
        rig.now += 6 * 60_000
        assertEquals(Kind.GONE, open().rows.getValue("1").kind)
        later(20 * 60_000)
        sync()
        assertEquals("", Prefs.phoneCals(app))
        rig.now += 6 * 60_000
        assertEquals(Kind.GONE, open().rows.getValue("1").kind)
        toggle("1")
        rig.now += 6 * 60_000
        assertTrue(open().rows.isEmpty())
        assertEquals(1, mine().size)
    }

    @Test fun `unlinked before a tap without a connection - the next round sends it again and only then removes the other`() {
        val old = doubled()
        unlinkMine()
        rig.server.offline = true
        assertEquals(Taken.NOT_SENT, take(feed = old.id))
        rig.server.offline = false
        tick.before = { what -> if (what.startsWith("DELETE")) assertEquals("it is there", 1, mine().size) }
        sync()
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
        assertEquals(1, deletes())
    }

    @Test fun `unlinked after it was sent, while the removing still had to be done - the other one stays`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        val path = "DELETE /api/calendar/feeds/${old.id}"
        rig.server.answers[path] = HttpResponse(503, "")
        assertEquals(Taken.LATER, take(feed = old.id))
        rig.server.answers.clear()
        unlinkMine()
        sync()
        assertEquals("the brake of 14 minutes on sending does not make it trust its own notes", listOf(old), tick.feeds)
        rig.now += 6 * 60_000
        assertEquals(Kind.IN to Take.TAP, open().rows.getValue("1").let { it.kind to it.take })
    }

    @Test fun `what an earlier version left to do is not done on its word either`() {
        val old = doubled()
        unlinkMine()
        prefs.edit().putString("phoneCalsLinks", """{"links":{"1":{"feed":"${old.id}","name":"Work","device":"$here","host":""}},"taking":{"cal":"1","feed":"${old.id}","added":false,"tried":0,"refused":false}}""").commit()
        tick.before = { what -> if (what.startsWith("DELETE")) assertEquals("it is there", 1, mine().size) }
        sync()
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
    }

    @Test fun `unlinked in the very moment between sending and removing - it is asked about`() {
        val old = doubled()
        tick.before = { what -> if (what.startsWith("DELETE")) unlinkMine() }
        take(feed = old.id)
        tick.before = {}
        assertTrue(tick.feeds.isEmpty())
        rig.now += 6 * 60_000
        assertEquals(Kind.GONE, open().rows.getValue("1").kind)
        later(20 * 60_000)
        sync()
        rig.now += 6 * 60_000
        assertEquals("also after the tick went off", Kind.GONE, open().rows.getValue("1").kind)
    }

    @Test fun `the answer to sending gets lost - nothing is removed, and the next round finishes it`() {
        val old = tick.link("Work", work, device = here, ago = 3 * day)
        open()
        rig.server.answers["PUT /api/calendar/phone"] = HttpResponse(503, "")
        assertEquals(Taken.NOT_SENT, take(feed = old.id))
        assertEquals(0, deletes())
        rig.server.answers.clear()
        sync()
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
    }

    @Test fun `with ten ticks, its own one unlinked - it takes its own place again`() {
        val old = doubled()
        prefs.edit().putString("phoneCals", (listOf(1) + (11..19)).joinToString(",")).commit()
        unlinkMine()
        assertEquals(Taken.DONE, take(feed = old.id))
        assertEquals(listOf(CalendarTick.ME), tick.feeds.map { it.key })
    }

    @Test fun `the other one woke up after this phone's own was unlinked - it is there once, as before the tap`() {
        val old = doubled()
        unlinkMine()
        tick.before = { what -> if (what.startsWith("DELETE")) old.ok = rig.now }
        assertEquals(Taken.AWAKE, take(feed = old.id))
        assertEquals(listOf(old), tick.feeds)
    }

    @Test fun `a login that came along from the old app may not remove anything, and is not offered it`() {
        LegacyFakes.reset()
        start(LegacyRig.ACCOUNT)
        tick.link("Work", work, device = here, ago = 3 * day)
        assertEquals(Take.PAGE, open().rows.getValue("1").take)
    }

    // ---------- the update over the old app ----------

    /**
     * The switch-over: the same login and ticks, and the calendar the old app sent is of this very key. Tick Next, the
     * test app, may stand beside it with a login of its own and the same name of the phone.
     */
    @Test fun `updated over the old app - the ticks go on under the same calendar, nothing double and nothing lost`() {
        val old = tick.link("Work", work, key = CalendarTick.ME, device = here, ago = hour).let { f ->
            tick.feeds.clear()
            CalendarTick.Feed(f.id, f.key, "1", f.name, f.device, "", f.created, f.ok, f.events).also { tick.feeds += it }
        }
        prefs.edit().putString("phoneCals", "1").putLong("phoneCalsSent", System.currentTimeMillis()).commit()
        assertTrue("which one is ours is not known yet: nothing is claimed", open().rows.isEmpty())
        sync()
        assertEquals("sent once at once, though it was sent a moment ago", 1, tick.asked.count { it == "PUT" })
        assertEquals(listOf(old.id), tick.feeds.map { it.id })
        assertEquals("""{"1":"${old.id}"}""", Prefs.phoneCalsOwn(app))
        sync()
        assertEquals(1, tick.asked.count { it == "PUT" })
        rig.now += 6 * 60_000
        assertTrue(open().rows.isEmpty())

        // Tick Next beside it sends the same calendar with its own key: seen, said, and nothing is unticked.
        tick.link("Work", work, key = "next", device = here)
        rig.now += 6 * 60_000
        assertEquals(Kind.TWICE, open().rows.getValue("1").kind)
        assertEquals("1", Prefs.phoneCals(app))
        // Tick Next is removed from the phone: two days later one tap clears what it left, the login being the app's own.
        later(3 * day)
        sync()
        val left = open().rows.getValue("1")
        assertEquals(3, left.silentDays)
        assertEquals(Taken.DONE, take(feed = left.feed))
        assertEquals(listOf(old.id), tick.feeds.map { it.id })
    }
}
