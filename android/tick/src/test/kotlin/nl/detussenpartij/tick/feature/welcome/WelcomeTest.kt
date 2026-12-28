package nl.detussenpartij.tick.feature.welcome

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.os.PowerManager
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneChecks
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.checkTexts
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/**
 * The walk past the permissions after logging in (Q-95, milestone 6D): its rules without a phone, what the phone
 * remembers of it, and the screen itself in the whole app, tapped by what a screen reader hears in English and
 * Dutch. The web app has no such walk (a browser asks when a feature is first used); the old app showed its own
 * setup screen after pairing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WelcomeTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private val today = Screen.Destination(Dest.TODAY)
    private val walk = Screen.Destination(WelcomeFeature.DEST)

    private val everything = setOf("reminders", "push", "places", "updates", "road", "phonecal", "voice", "battery", "widget")

    // ---------- the rules ----------

    @Test fun `the steps are what a feature that is on needs and the phone does not allow yet`() {
        val all = listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.BATTERY)
        assertEquals("in the order of the list of permissions", all, Welcome.steps(everything, playStore = false, PhoneFacts()))
        assertEquals("the calendar, the microphone and physical activity are asked where they are used", all, Welcome.steps(everything, false, PhoneFacts(roadOn = true)))
        assertEquals(all, Welcome.steps(everything, playStore = true, PhoneFacts()))
        // Only what a feature that is on needs.
        assertEquals(emptyList<PhoneCheck>(), Welcome.steps(emptySet(), false, PhoneFacts()))
        assertEquals(emptyList<PhoneCheck>(), Welcome.steps(setOf("phonecal", "voice", "battery"), false, PhoneFacts()))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS), Welcome.steps(setOf("reminders"), false, PhoneFacts()))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS), Welcome.steps(setOf("push"), false, PhoneFacts()))
        assertEquals(listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS), Welcome.steps(setOf("places"), false, PhoneFacts()))
        assertEquals(listOf(PhoneCheck.BATTERY), Welcome.steps(setOf("widget", "battery"), false, PhoneFacts()))
        // Only what the phone does not allow yet.
        assertEquals(
            listOf(PhoneCheck.LOCATION_ALWAYS, PhoneCheck.BATTERY),
            Welcome.steps(everything, false, PhoneFacts(notifications = true, exactAlarms = true, location = true)),
        )
        val given = PhoneFacts(notifications = true, exactAlarms = true, location = true, locationAlways = true, battery = true)
        assertEquals("nothing to ask: no walk", emptyList<PhoneCheck>(), Welcome.steps(everything, false, given))
    }

    @Test fun `the next step passes over what was given meanwhile, and all the time waits for location`() {
        val steps = listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.BATTERY)
        assertEquals(0, Welcome.next(steps, 0, PhoneFacts()))
        assertEquals(1, Welcome.next(steps, 1, PhoneFacts()))
        assertEquals(0, Welcome.next(steps, -3, PhoneFacts()))
        // Notifications were allowed in the step: on to the next that still asks.
        assertEquals(1, Welcome.next(steps, 0, PhoneFacts(notifications = true)))
        // Location skipped: "all the time" would be refused by the phone, so it is not asked.
        assertEquals(3, Welcome.next(steps, 2, PhoneFacts()))
        assertEquals(2, Welcome.next(steps, 2, PhoneFacts(location = true)))
        assertEquals(3, Welcome.next(steps, 2, PhoneFacts(location = true, locationAlways = true)))
        // Over: the last page.
        assertEquals(steps.size, Welcome.next(steps, 4, PhoneFacts()))
        assertEquals(steps.size, Welcome.next(steps, 3, PhoneFacts(battery = true)))
        assertEquals(0, Welcome.next(emptyList(), 0, PhoneFacts()))
    }

    @Test fun `the number of a step goes up by one, whatever is passed over`() {
        val steps = listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.BATTERY)
        val none = PhoneFacts()
        assertEquals(1 to 5, Welcome.count(steps, listOf(0), 0, none))
        assertEquals(3 to 5, Welcome.count(steps, listOf(0, 1, 2), 2, none))
        assertEquals("location skipped: all the time is no step", 4 to 4, Welcome.count(steps, listOf(0, 1, 2, 4), 4, none))
        // Location allowed: all the time is the next.
        assertEquals(4 to 5, Welcome.count(steps, listOf(0, 1, 2, 3), 3, PhoneFacts(location = true)))
        assertEquals(5 to 5, Welcome.count(steps, listOf(0, 1, 2, 3, 4), 4, PhoneFacts(location = true)))
        // "All the time" chosen at once in the settings of the phone.
        assertEquals(4 to 4, Welcome.count(steps, listOf(0, 1, 2, 4), 4, PhoneFacts(location = true, locationAlways = true)))
        // The short walk of a phone that has the first two: 1 of 3, then 2 of 2.
        val short = steps.drop(2)
        assertEquals(1 to 3, Welcome.count(short, listOf(0), 0, none))
        assertEquals(2 to 2, Welcome.count(short, listOf(0, 2), 2, none))
    }

    @Test fun `the phone keeps a mark of the account, not who it is`() {
        val mark = Welcome.mark("https://tick.example.com", "u1")
        assertTrue(mark, Regex("[0-9a-f]{16}").matches(mark))
        assertEquals(mark, Welcome.mark("https://tick.example.com", "u1"))
        assertNotEquals(mark, Welcome.mark("https://tick.example.com", "u2"))
        assertNotEquals("the same number on another Tick is somebody else", mark, Welcome.mark("https://other.example.com", "u1"))
    }

    @Test fun `once per account - due after a login, never again after it was left`() {
        val store = WelcomeStore(app)
        assertFalse("an app that was only updated: nobody logged in here", store.due("aaaa"))
        store.arm()
        assertTrue(store.due("aaaa"))
        assertTrue("still due after the app was closed in between", WelcomeStore(app).due("aaaa"))
        store.done("aaaa")
        assertFalse(store.due("aaaa"))
        // Logged out and in again with the same account: not again. Another account: its own walk.
        store.arm()
        assertFalse(store.due("aaaa"))
        assertTrue(store.due("bbbb"))
        store.done("bbbb")
        assertFalse(store.due("bbbb"))
        // Opening the app without a login in between never brings it.
        assertFalse(store.due("cccc"))
        // The marks of the last eight accounts are kept.
        for (i in 1..8) {
            store.arm()
            store.done("mark$i")
        }
        store.arm()
        assertFalse(store.due("mark8"))
        assertFalse(store.due("mark1"))
        assertTrue("from long ago: once more", store.due("aaaa"))
    }

    @Test fun `the data of an account leaving the phone is what arms the walk - a logout or the moment before a login`() {
        assertEquals("welcome", WelcomeFeature.id)
        assertFalse(WelcomeFeature.userSwitchable)
        assertFalse(WelcomeStore(app).due("aaaa"))
        SyncHooks.runAccountWiped(app, mayReturn = true)
        assertFalse("the server ended the login: the same person needs no second walk", WelcomeStore(app).due("aaaa"))
        SyncHooks.runAccountWiped(app)
        assertTrue(WelcomeStore(app).due("aaaa"))
    }

    @Test fun `the update from the app before this one makes the walk due once, for whoever is logged in`() {
        assertEquals("welcome", WelcomeFeature.id)
        SyncHooks.runTakenOver(app)
        assertTrue(WelcomeStore(app).due("aaaa"))
        WelcomeStore(app).done("aaaa")
        SyncHooks.runTakenOver(app)
        assertFalse("taken over again after a return: not a second time", WelcomeStore(app).due("aaaa"))
    }

    // ---------- the screen ----------

    private fun reset() {
        app.getSharedPreferences("tick-welcome", Context.MODE_PRIVATE).edit().clear().commit()
    }

    private fun mark(sample: SampleTick): String = (sample.repo.account.value as AccountState.LoggedIn).let { Welcome.mark(it.base, it.userId) }

    private fun shell(sample: SampleTick, lang: String, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(today)
        appStage(sample, lang, fontScale = fontScale, content = { Shell(sample.features, stack) }) {
            settle()
            act(stack)
        }
    }

    @Test fun `after a login the walk comes with a step for each thing to allow, and each can be skipped`() = both { lang ->
        reset()
        val sample = SampleTick(lang)
        WelcomeStore(app).arm()
        shell(sample, lang) { stack ->
            assertEquals("the walk is open: ${all()}", walk, stack.current)
            assertTrue(isHeading(s(R.string.nat_welcome_title)))
            assertTrue(has(s(R.string.nat_welcome_intro)))
            val enabled = sample.features.enabledFlow.value.map { it.id }.toSet()
            val steps = Welcome.steps(enabled, playStore = false, PhoneChecks.read(app))
            assertTrue("this phone allows nothing yet: $steps", steps.size >= 3 && steps.first() == PhoneCheck.NOTIFICATIONS)
            var number = 1
            for (step in steps) {
                // "All the time" is passed over while location itself was skipped, and is then no step any more.
                if (step == PhoneCheck.LOCATION_ALWAYS) continue
                val total = if (steps.indexOf(step) > steps.indexOf(PhoneCheck.LOCATION)) steps.size - 1 else steps.size
                val (name, why) = checkTexts(step)
                assertTrue("step $number says where it is: ${all()}", has(s(R.string.nat_welcome_step, number.toString(), total.toString())))
                assertTrue("${s(name)} is a heading: ${all()}", isHeading(s(name)))
                assertTrue("and says why it helps", has(s(why)))
                for (button in listOf(R.string.nat_phone_perm_allow, R.string.nat_welcome_skip, R.string.nat_welcome_later)) {
                    assertTrue("${s(button)} is ${touchSize(s(button))} dp", canClick(s(button)) && touchSize(s(button)) >= 48f)
                }
                click(s(R.string.nat_welcome_skip))
                number++
            }
            assertTrue("the last page: ${all()}", has(s(R.string.nat_welcome_end)))
            assertFalse(has(s(R.string.nat_welcome_skip)) || has(s(R.string.nat_phone_perm_allow)))
            click(s(R.string.set_done))
            assertEquals(today, stack.current)
            assertFalse("never again for this account", WelcomeStore(app).due(mark(sample)))
        }
        // The app opened again, and logged in again with the same account: no walk.
        WelcomeStore(app).arm()
        shell(sample, lang) { stack -> assertEquals(today, stack.current) }
    }

    @Test fun `Later and the back gesture leave the walk for good`() = both { lang ->
        for (leave in listOf<AppStage.() -> Unit>({ click(s(R.string.nat_welcome_later)) }, { back() })) {
            reset()
            val sample = SampleTick(lang)
            WelcomeStore(app).arm()
            shell(sample, lang) { stack ->
                assertEquals(walk, stack.current)
                leave()
                assertEquals(today, stack.current)
                assertFalse(WelcomeStore(app).due(mark(sample)))
            }
            shell(sample, lang) { stack -> assertEquals(today, stack.current) }
        }
    }

    @Test fun `no walk for somebody who only updated the app, and none when the phone allows everything`() {
        reset()
        val sample = SampleTick("en")
        shell(sample, "en") { stack -> assertEquals("not armed: nobody logged in", today, stack.current) }

        // Everything given already (the old app asked for it): nothing to walk past, and that counts as done.
        shadowOf(app as android.app.Application).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION,
        )
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(app.packageName, true)
        assertTrue(app.getSystemService(AlarmManager::class.java).canScheduleExactAlarms())
        val enabled = sample.features.enabledFlow.value.map { it.id }.toSet()
        assertEquals(emptyList<PhoneCheck>(), Welcome.steps(enabled, playStore = false, PhoneChecks.read(app)))
        WelcomeStore(app).arm()
        shell(sample, "en") { stack ->
            assertEquals(today, stack.current)
            assertFalse(WelcomeStore(app).due(mark(sample)))
        }
    }

    @Test fun `in large text every step keeps its buttons and its reason`() = both { lang ->
        reset()
        val sample = SampleTick(lang)
        WelcomeStore(app).arm()
        shell(sample, lang, fontScale = 1.5f) { stack ->
            assertEquals(walk, stack.current)
            val (name, why) = checkTexts(PhoneCheck.NOTIFICATIONS)
            assertTrue(isHeading(s(name)) && has(s(why)))
            for (button in listOf(R.string.nat_phone_perm_allow, R.string.nat_welcome_skip, R.string.nat_welcome_later)) {
                assertTrue(canClick(s(button)) && touchSize(s(button)) >= 48f)
            }
        }
    }
}
