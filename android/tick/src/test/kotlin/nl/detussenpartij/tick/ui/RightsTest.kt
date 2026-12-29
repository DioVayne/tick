package nl.detussenpartij.tick.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.BatteryChoice
import nl.detussenpartij.tick.HiddenLine
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.LocalStore
import nl.detussenpartij.tick.core.store.MemoryStore
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.drive.DriveFeature
import nl.detussenpartij.tick.feature.help.HelpFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.welcome.WelcomeFeature
import nl.detussenpartij.tick.screenshots.ALLOWED
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.SampleTick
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import org.robolectric.util.ReflectionHelpers

/**
 * A permission that is missing cannot be overlooked: the orange dot on the gear of every screen, and the line on Today
 * when reminders do not come (in time). Both from one source (NeededRights.kt; its rules are in NeededRightsTest).
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class RightsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)

    private val gear get() = s(R.string.set_title)
    private val warned get() = s(R.string.nat_need_gear)
    private val none get() = s(R.string.nat_need_reminders)
    private val late get() = s(R.string.nat_need_exact)
    private val turnOn get() = s(R.string.geo_wake_button)
    private val hide get() = s(R.string.locbar_hide)

    private val noNotices = ALLOWED.copy(notifications = false, notificationPermission = false)
    private val noAlarms = ALLOWED.copy(exactAlarms = false)

    private fun app(tick: SampleTick, lang: String = "en", vararg screens: Screen = arrayOf(today), width: Int = 411, height: Int = 891, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, height = height, fontScale = fontScale, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun tick(facts: PhoneFacts?, lang: String = "en", empty: Boolean = false) = SampleTick(lang, empty = empty).also { it.phone = facts }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Before fun nothingKept() {
        app.getSharedPreferences("tick_phone", Context.MODE_PRIVATE).edit().clear().commit()
    }

    // ---------- the dot ----------

    @Test fun `every screen with a gear warns, on a phone and on a tablet`() = both { lang ->
        val screens = listOf(
            today, tasks(), tasks(TaskView.Inbox), tasks(TaskView.Done), Screen.Destination(Dest.SEARCH, TaskView.All.arg), Screen.Destination(Dest.TRASH),
            Screen.Destination(CalendarFeature.DEST), Screen.Destination(ManagerFeature.DEST), Screen.Destination(Dest.SETTINGS), Screen.Destination(HelpFeature.HELP),
        )
        // On a phone Settings has no gear: the warning on top of the list says it there.
        for ((width, height) in listOf(411 to 891, 1280 to 800)) for (screen in screens) if (width > 600 || screen.id != Dest.SETTINGS) {
            app(tick(ALLOWED.copy(battery = false), lang), lang, *(if (screen == today) arrayOf(today) else arrayOf(today, screen)), width = width, height = height) {
                assertTrue("${screen.id} at $width ($lang): ${all()}", isButton(warned) && canTap(warned) && touchSize(warned) >= 47.9f)
            }
        }
    }

    private fun orange(pixels: IntArray): Int = pixels.count { Color.red(it) > 150 && Color.green(it) in 40..130 && Color.blue(it) < 70 }
    private fun blue(pixels: IntArray): Int = pixels.count { Color.blue(it) > 200 && Color.red(it) < 110 }

    @Test fun `it wins from the dot of the news`() = both { lang ->
        app(tick(ALLOWED, lang).also { it.newsSeen = null }, lang) {
            val news = s(R.string.set_title) + ", " + s(R.string.nat_news_new)
            assertTrue(all().toString(), canTap(news))
            val seen = pixels(news)
            assertTrue("blue ${blue(seen)}, orange ${orange(seen)}", blue(seen) > 50 && orange(seen) == 0)
        }
        app(tick(noAlarms, lang).also { it.newsSeen = null }, lang) {
            val seen = pixels(warned)
            assertTrue("blue ${blue(seen)}, orange ${orange(seen)}", blue(seen) == 0 && orange(seen) > 100)
        }
    }

    @Test fun `it goes when the phone allows it, when the battery is left, and is not there for what is switched off in Tick`() {
        val sample = tick(noAlarms)
        app(sample) {
            assertTrue(all().toString(), canTap(warned))
            covered { sample.phone = ALLOWED }
            assertTrue("back from the phone's settings: ${all()}", canTap(gear) && !has(warned))
            covered { sample.phone = ALLOWED.copy(battery = false) }
            assertTrue(canTap(warned))
            BatteryChoice.leave(app)
            settle()
            assertFalse("left as it is: ${all()}", has(warned))
        }
        val off = tick(noNotices.copy(exactAlarms = false)).also { t -> listOf("reminders", "places").forEach { t.features.context.user.set(it, false) } }
        app(off) { assertFalse(all().toString(), has(warned) || has(none) || has(late)) }
    }

    @Test fun `location counts while a place is in use`() {
        val location = ALLOWED.copy(location = false, locationAlways = false)
        app(tick(location, empty = true)) { assertFalse("no task, no place: ${all()}", has(warned)) }
        app(tick(location)) { assertTrue("a task with a place: ${all()}", canTap(warned)) }
    }

    /** What Robolectric's phone says itself: nothing is allowed, and after granting it all is well. */
    @Test fun `the phone itself is asked`() {
        app(tick(null)) { assertTrue(all().toString(), canTap(warned) && has(none)) }
    }

    // ---------- the line ----------

    @Test fun `the line says what is wrong with the reminders`() = both { lang ->
        for ((facts, says) in listOf(noNotices to R.string.nat_need_reminders, noNotices.copy(exactAlarms = false) to R.string.nat_need_reminders, ALLOWED.copy(reminderChannel = false) to R.string.nat_need_reminders, noAlarms to R.string.nat_need_exact)) {
            app(tick(facts, lang), lang) {
                val said = s(says)
                assertTrue("$said: ${all()}", has(said) && canTap(turnOn) && canTap(hide))
                assertTrue("48 dp: ${touchSize(turnOn)} ${touchSize(hide)}", touchSize(turnOn) >= 47.9f && touchSize(hide) >= 47.9f)
                val add = place(s(R.string.today_add_placeholder))
                assertTrue("under the bar for a new task and over the first task", spot(said).top >= add.bottom && spot(said).bottom < place(sample(lang)).top)
            }
        }
    }

    private fun sample(lang: String) = if (lang == "nl") "Energierekening betalen" else "Pay the energy bill"

    @Test fun `no line for the battery or the location, without a task with a reminder, or on another screen`() {
        fun quiet(facts: PhoneFacts, empty: Boolean = false, vararg screens: Screen = arrayOf(today)) = app(tick(facts, empty = empty), "en", *screens) {
            assertFalse("${screens.last()}: ${all()}", has(none) || has(late) || canTap(turnOn))
        }
        quiet(ALLOWED.copy(battery = false, location = false))
        quiet(ALLOWED)
        quiet(noNotices, empty = true)
        quiet(noNotices, screens = arrayOf(tasks()))
        app(LinesTick("en").tick.also { it.phone = noNotices }, "en", today, Screen.Destination(DriveFeature.DEST)) { assertFalse("driving: ${all()}", has(none)) }
    }

    @Test fun `with large letters on a narrow phone nothing is cut off`() = both { lang ->
        for (facts in listOf(noNotices, noAlarms)) app(tick(facts, lang), lang, width = 360, fontScale = 1.5f) {
            assertEquals(emptyList<String>(), cut())
            assertTrue(canTap(turnOn) && canTap(hide))
        }
    }

    // ---------- turn on ----------

    @Test fun `Turn on goes the shortest way`() {
        app(tick(noNotices)) { stack ->
            click(turnOn)
            val asked = shadowOf(activity).lastRequestedPermission
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked.requestedPermissions.toList())
            assertEquals(today, stack.current)
        }
        fun opens(facts: PhoneFacts): String? {
            var action: String? = null
            app(tick(facts)) { stack ->
                click(turnOn)
                assertEquals(today, stack.current)
                action = shadowOf(activity).nextStartedActivity?.action
            }
            return action
        }
        assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, opens(noAlarms))
        assertEquals("refused for good", Settings.ACTION_APP_NOTIFICATION_SETTINGS, opens(noNotices.copy(refused = setOf(PhoneCheck.NOTIFICATIONS))))
        assertEquals("Android 12, or switched off there", Settings.ACTION_APP_NOTIFICATION_SETTINGS, opens(ALLOWED.copy(notifications = false)))
        assertEquals("only the category", Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, opens(ALLOWED.copy(reminderChannel = false)))
        for (more in listOf(noNotices.copy(exactAlarms = false), noAlarms.copy(battery = false))) app(tick(more)) { stack ->
            click(turnOn)
            assertEquals("more than one thing", listOf(today, Screen.Destination(Dest.SETTINGS)), stack.screens)
            assertTrue("named on top of the list: ${all()}", inView(s(R.string.nat_need_title)))
            assertFalse("no gear there, so no dot", inView(warned) || inView(gear))
            click(s(R.string.nat_back))
            assertEquals("and back to Today", listOf(today), stack.screens)
            assertTrue(canTap(warned) && inView(turnOn))
        }
        // Over the tasks, as when Today was opened from the bar.
        app(tick(noNotices.copy(exactAlarms = false)), "en", tasks(), today) { stack ->
            click(turnOn)
            back()
            assertEquals(listOf(tasks(), today), stack.screens)
        }
    }

    /** The whole way with the phone itself: refused once is asked again, refused twice opens the phone's settings. */
    @Suppress("DEPRECATION") // how Android itself gives the answer
    @Test fun `a question that was refused twice is not asked a third time`() {
        shadowOf(app).grantPermissions(
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        val packages = shadowOf(app.packageManager)
        app(tick(null)) {
            fun refuse(rationale: Boolean) {
                click(turnOn)
                val asked = shadowOf(activity).lastRequestedPermission
                packages.setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, rationale)
                ReflectionHelpers.setField(activity, "mHasCurrentPermissionsRequest", false) // the question is gone from the screen
                activity.onRequestPermissionsResult(asked.requestCode, asked.requestedPermissions, IntArray(asked.requestedPermissions.size) { PackageManager.PERMISSION_DENIED })
                settle()
            }
            refuse(rationale = true)
            fun opened() = generateSequence { shadowOf(activity).nextStartedActivity }.map { it.action }.filter { it != "android.content.pm.action.REQUEST_PERMISSIONS" }.toList()
            assertEquals("asked again later", emptyList<String>(), opened())
            refuse(rationale = false)
            assertEquals("who just said no is not sent to the settings", emptyList<String>(), opened())
            click(turnOn)
            assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(activity).nextStartedActivity?.action)
            // Given there: all quiet, and when it is taken away it can be asked again.
            covered { shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS) }
            assertFalse(all().toString(), has(none) || has(warned))
        }
        packages.setShouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS, false)
    }

    // ---------- the cross ----------

    @Test fun `the cross takes the line away and keeps the dot, until something changes`() {
        val sample = tick(noAlarms)
        app(sample) {
            click(hide)
            assertFalse(all().toString(), has(late) || canTap(turnOn))
            assertTrue("the dot stays", canTap(warned))
            covered { }
            assertFalse("still closed", has(late))
            turn(891)
            assertFalse("the phone was turned", has(late))
        }
        app(tick(noAlarms)) { assertFalse("after a new start: ${all()}", has(late)) }
        app(tick(noAlarms.copy(battery = false))) { assertFalse("nothing changed for the reminders", has(late)) }
        val more = tick(noNotices.copy(exactAlarms = false))
        app(more) {
            assertTrue("something else is missing: ${all()}", has(none))
            click(hide)
            covered { more.phone = ALLOWED }
            covered { more.phone = noNotices.copy(exactAlarms = false) }
            assertTrue("it was all right, and went wrong again: ${all()}", has(none))
        }
    }

    @Test fun `what was closed is of that login`() {
        LegacyPhone.install()
        app(tick(noAlarms)) { click(hide) }
        SyncHooks.runAccountWiped(app, mayReturn = true)
        app(tick(noAlarms)) { assertFalse("the same person came back", has(late)) }
        assertFalse(HiddenLine.hidden(app, "somebody else", listOf(PhoneCheck.EXACT_ALARMS)))
        SyncHooks.runAccountWiped(app, mayReturn = false)
        // Whoever logs in walks past the permissions first; what was skipped there is said on Today.
        app(tick(noAlarms)) {
            click(s(R.string.nat_welcome_later))
            assertTrue("logged out: ${all()}", has(late))
        }
    }

    // ---------- it never pushes the tasks down ----------

    @Test fun `while somebody looks the line may go but not come`() {
        val sample = tick(noAlarms)
        app(sample) {
            val asked = runBlocking { sample.repo.openTasks.first() }.filter { it.remindAt != null }
            runBlocking { for (t in asked) sample.repo.editTask(t.id) { put("remind_at", JsonNull) } }
            settle()
            assertFalse("no reminder left: ${all()}", has(late))
            runBlocking { sample.repo.editTask("shopping") { put("remind_at", "2030-01-09T13:00:00.000Z") } }
            val tops = frames { if (has(late)) 1 else 0 }
            assertEquals("not under somebody's finger", setOf(0), tops.toSet())
            covered { }
            assertTrue("the next time it is opened: ${all()}", has(late))
        }
    }

    @Test fun `the first picture of Today has it, also when the phone takes its time`() {
        for (slow in listOf(false, true)) {
            val sample = tick(noNotices)
            var on by mutableStateOf(false)
            val stack = BackStack(listOf(today))
            appStage(sample, "en", content = {
                if (on) CompositionLocalProvider(LocalWorkDispatcher provides if (slow) Dispatchers.IO else Dispatchers.Unconfined) { Shell(sample.features, stack) }
            }) {
                on = true
                val seen = frames(40) { (if (has(sample("en"))) place(sample("en")).top else null) to has(none) }.filter { it.first != null }
                assertTrue("the task came", seen.isNotEmpty())
                assertEquals("one height, with the line: $seen", setOf(seen.last()), seen.toSet())
                assertTrue(seen.last().second)
            }
        }
    }

    /** A list that takes longer than it waits for its bars (a slow phone): the line comes with the tasks all the same. */
    @Test fun `also when the tasks take longer than the bars are waited for`() {
        val read = CompletableDeferred<Unit>()
        var slow = false
        val real = MemoryStore()
        val store = object : LocalStore by real {
            override fun openTasks(): Flow<List<Task>> = flow {
                if (slow) read.await()
                emitAll(real.openTasks())
            }
        }
        val sample = SampleTick("en", store = store).also { it.phone = noNotices }
        slow = true
        app(sample) {
            assertEquals("nothing yet", listOf(false), frames(40) { has(sample("en")) || has(none) }.distinct())
            read.complete(Unit)
            val seen = frames(40) { (if (has(sample("en"))) place(sample("en")).top else null) to has(none) }.filter { it.first != null }
            assertEquals("one height, with the line: $seen", 1, seen.distinct().size)
            assertTrue(seen.last().second)
        }
    }

    @Test fun `after the walk past the permissions the line is there, though the tasks lay ready under it`() {
        val sample = tick(ALLOWED)
        app(sample, "en", today, Screen.Destination(WelcomeFeature.DEST)) { stack ->
            assertFalse(has(none))
            sample.phone = noNotices
            covered { }
            stack.pop()
            settle()
            assertTrue(all().toString(), has(none))
        }
    }

    // ---------- one warning at a time ----------

    private val fix get() = s(R.string.locbar_fix)

    /** The bar about place alerts says that location is missing. */
    private fun AppStage.barSaysLocation() = all().any { s(R.string.locbar_why_location) in it }

    /** The phone for the line and the dot ([PhoneFacts]) and for the bar about place alerts at once. */
    private fun SampleTick.phone(notices: Boolean = true, alarms: Boolean = true, location: Boolean = true) = also {
        it.phone = ALLOWED.copy(notifications = notices, notificationPermission = notices, exactAlarms = alarms, location = location, locationAlways = location)
        it.places = LegacyLocation.PlacesState(notifications = notices, channelBlocked = false, fine = location, background = location, systemLocation = true)
    }

    private fun SampleTick.noReminders() = runBlocking {
        for (t in repo.openTasks.first().filter { it.remindAt != null }) repo.editTask(t.id) { put("remind_at", JsonNull) }
    }

    @Test fun `on Today the line has the word, and the bar about places waits`() = both { lang ->
        for ((notices, alarms) in listOf(false to true, false to false, true to false)) {
            app(SampleTick(lang).phone(notices, alarms, location = false), lang) { stack ->
                assertTrue(all().toString(), has(if (notices) late else none) && !has(fix) && canTap(warned))
                click(turnOn)
                assertEquals("more than one thing", listOf(today, Screen.Destination(Dest.SETTINGS)), stack.screens)
                assertTrue("location is named there: ${all()}", inView(s(R.string.nat_need_location)))
            }
        }
        // While searching in Today that list still has the line.
        app(SampleTick(lang).phone(notices = false, location = false), lang, today, Screen.Destination(Dest.SEARCH, TaskView.Today.arg)) {
            assertTrue(all().toString(), has(none) && !has(fix))
        }
    }

    @Test fun `without the line the bar stands on Today, about location only`() {
        app(tick(ALLOWED).phone(location = false)) { assertTrue(all().toString(), has(fix) && barSaysLocation() && !has(none) && !has(late)) }
        app(tick(ALLOWED).phone(notices = false)) { assertTrue(all().toString(), has(none) && !has(fix)) }
        // No reminder that could be missed, so no line.
        val quiet = tick(ALLOWED).phone(notices = false, location = false).also { it.noReminders() }
        app(quiet) { assertTrue(all().toString(), !has(none) && has(fix) && barSaysLocation()) }
        // The reminders are off in Tick: that is no warning, and the bar says all it knows.
        val off = tick(ALLOWED).phone(notices = false, location = false).also { it.features.context.user.set("reminders", false) }
        app(off) { assertTrue(all().toString(), !has(none) && all().any { s(R.string.locbar_why_both) in it }) }
    }

    @Test fun `in the other lists the bar stays as it was`() {
        app(tick(ALLOWED).phone(notices = false, location = false), "en", tasks()) { assertTrue(all().toString(), !has(none) && all().any { s(R.string.locbar_why_both) in it }) }
        app(tick(ALLOWED).phone(notices = false), "en", tasks()) { assertTrue(all().toString(), has(fix)) }
        // Who never used a place is not told that it does not work.
        app(SampleTick("en", empty = true).phone(location = false), "en", tasks()) { assertFalse(all().toString(), has(fix)) }
    }

    @Test fun `when the line is closed or solved the bar comes, but only when somebody looks again`() {
        val closed = tick(ALLOWED).phone(alarms = false, location = false)
        app(closed) {
            click(hide, quiet = true)
            assertEquals("not under a finger", setOf(false), frames(40) { has(fix) }.toSet())
            assertFalse(has(late))
            covered { }
            assertTrue("the next time: ${all()}", !has(late) && has(fix) && barSaysLocation())
        }
        // Other than what was closed above: that stays closed on this phone.
        val ticked = tick(ALLOWED).phone(notices = false, location = false)
        app(ticked) {
            assertTrue(all().toString(), has(none) && !has(fix))
            ticked.noReminders()
            assertEquals("the last reminder went", setOf(false), frames(40) { has(fix) }.toSet())
            covered { }
            assertTrue(all().toString(), !has(none) && has(fix))
        }
        val solved = tick(ALLOWED).phone(notices = false, location = false)
        app(solved) {
            covered(settled = false) { solved.phone(location = false) }
            // In the first picture after coming back, so nothing moves after it.
            val seen = frames(40) { Triple(has(fix), has(none), if (has(sample("en"))) place(sample("en")).top else null) }.filter { it.third != null }
            assertEquals("the bar instead of the line, at once: $seen", 1, seen.drop(1).distinct().size)
            assertTrue(seen.last().toString(), seen.last().first && !seen.last().second)
        }
    }

    @Test fun `a bar that stands there is not taken away by a line that may not come yet`() {
        val sample = tick(ALLOWED).phone(alarms = false, location = false).also { it.noReminders() }
        app(sample) {
            assertTrue(all().toString(), has(fix) && !has(late))
            runBlocking { sample.repo.editTask("shopping") { put("remind_at", "2030-01-09T13:00:00.000Z") } }
            assertEquals(setOf(true to false), frames(40) { has(fix) to has(late) }.toSet())
            covered { }
            assertTrue("now the line has the word: ${all()}", has(late) && !has(fix))
        }
    }

    @Test fun `which of the two it is is decided before the first picture`() {
        for (slow in listOf(false, true)) for (alarms in listOf(false, true)) {
            val sample = tick(ALLOWED).phone(alarms = alarms, location = false)
            var on by mutableStateOf(false)
            val stack = BackStack(listOf(today))
            appStage(sample, "en", content = {
                if (on) CompositionLocalProvider(LocalWorkDispatcher provides if (slow) Dispatchers.IO else Dispatchers.Unconfined) { Shell(sample.features, stack) }
            }) {
                on = true
                val seen = frames(40) { Triple(has(late), has(fix), if (has(sample("en"))) place(sample("en")).top else null) }.filter { it.third != null }
                assertTrue("the task came", seen.isNotEmpty())
                assertEquals("one height, one warning (slow: $slow): $seen", 1, seen.distinct().size)
                assertEquals(!alarms to alarms, seen.last().first to seen.last().second)
            }
        }
    }
}
