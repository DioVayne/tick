package nl.detussenpartij.tick.feature.settings

import android.Manifest
import android.content.Context
import android.location.LocationManager
import android.provider.Settings
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.ALLOWED
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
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

/**
 * The warning on top of Notifications and of Places: which cause it names, with which button, that the button does it, and
 * that it goes with the switch as soon as it is solved. What the phone does not allow comes from the one source for that
 * (its rules are in NeededRightsTest, the dot and the line on Today in RightsTest).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PageWarningsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int): String = app.getString(id)

    private val today = Screen.Destination(Dest.TODAY)
    private val notify = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Notify))
    private val places = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Places))

    private val noNotices = ALLOWED.copy(notifications = false, notificationPermission = false)
    private val noLocation = ALLOWED.copy(location = false, locationAlways = false)

    private val turnOn get() = s(R.string.geo_wake_button)
    private val allow get() = s(R.string.nat_phone_perm_allow)
    private val open get() = s(R.string.nat_need_open)

    private fun tick(facts: PhoneFacts, lang: String = "en", empty: Boolean = false, off: String? = null) =
        SampleTick(lang, empty = empty).also { t -> t.phone = facts; off?.let { t.features.context.user.set(it, false) } }

    private fun app(tick: SampleTick, screen: Screen, lang: String = "en", act: AppStage.() -> Unit) {
        val stack = BackStack(listOf(today, screen))
        appStage(tick, lang, dialogs = true, content = { Shell(tick.features, stack) }) { act() }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private fun button(word: String, about: Int) = "$word, ${s(about)}"

    private fun AppStage.asked() = shadowOf(activity).lastRequestedPermission?.requestedPermissions?.toList()

    private fun AppStage.opened() = (shadowOf(activity).nextStartedActivity ?: shadowOf(app).nextStartedActivity)?.action

    @Before fun fresh() {
        app.getSharedPreferences("tick_phone", Context.MODE_PRIVATE).edit().clear().commit()
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
    }

    // ---------- Notifications ----------

    @Test fun `nothing on top when all is well`() {
        for (screen in listOf(notify, places)) app(tick(ALLOWED), screen) {
            assertFalse(all().toString(), all().any { it.startsWith("$turnOn, ") || it.startsWith("$allow, ") || it.startsWith("$open, ") })
        }
    }

    @Test fun `switched off in Tick it says so, and Turn on does it at once`() = both { lang ->
        val sample = tick(ALLOWED, lang, off = "reminders")
        app(sample, notify, lang) {
            assertTrue(all().toString(), has(s(R.string.nat_notify_is_off)) && has(s(R.string.nat_notify_is_off_do)))
            assertEquals(false, switchedOn(s(R.string.nat_use_notify)))
            click(button(turnOn, R.string.nat_notify_is_off))
            assertTrue(sample.features.isEnabled("reminders"))
            assertFalse("the warning is gone: ${all()}", has(s(R.string.nat_notify_is_off)))
            assertEquals(true, switchedOn(s(R.string.nat_use_notify)))
        }
    }

    @Test fun `with both causes the choice in Tick comes first, and never two warnings for one thing`() {
        val sample = tick(noNotices.copy(exactAlarms = false), off = "reminders")
        app(sample, notify) {
            assertTrue(has(s(R.string.nat_notify_is_off)))
            assertFalse("not the phone: ${all()}", has(s(R.string.nat_notify_blocked)) || has(s(R.string.nat_need_exact)))
            click(button(turnOn, R.string.nat_notify_is_off))
            assertTrue("then the phone: ${all()}", has(s(R.string.nat_notify_blocked)) && !has(s(R.string.nat_notify_is_off)))
            assertEquals("as the switch does, it asks at once", listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
        }
    }

    @Test fun `what Android still asks says Allow, and the switch does the same`() = both { lang ->
        for (card in listOf(true, false)) app(tick(noNotices, lang), notify, lang) {
            assertTrue(all().toString(), has(s(R.string.nat_notify_blocked)) && has(s(R.string.nat_notify_blocked_ask)))
            click(if (card) button(allow, R.string.nat_notify_blocked) else s(R.string.nat_use_notify))
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
        }
    }

    @Test fun `refused, or off in the phone, it opens the right page of its settings`() {
        val ways = listOf(
            noNotices.copy(refused = setOf(PhoneCheck.NOTIFICATIONS)) to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            ALLOWED.copy(notifications = false) to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
            ALLOWED.copy(reminderChannel = false) to Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS,
        )
        for ((facts, page) in ways) for (tap in listOf(button(open, R.string.nat_notify_blocked), s(R.string.nat_use_notify))) app(tick(facts), notify) {
            assertTrue(all().toString(), has(s(R.string.nat_notify_blocked_open)) && !has(button(allow, R.string.nat_notify_blocked)))
            assertEquals(false, switchedOn(s(R.string.nat_use_notify)))
            click(tap)
            assertEquals(tap, page, opened())
            assertEquals("nothing is asked", null, asked())
        }
    }

    @Test fun `back from the phone's settings the warning, the switch and the test row change together`() {
        val sample = tick(ALLOWED.copy(notifications = false))
        app(sample, notify) {
            assertFalse(canClick(s(R.string.set_push_test)))
            covered { sample.phone = ALLOWED }
            assertFalse(all().toString(), has(s(R.string.nat_notify_blocked)))
            assertEquals(true, switchedOn(s(R.string.nat_use_notify)))
            assertTrue(canClick(s(R.string.set_push_test)))
        }
    }

    @Test fun `reminders that may come late are said here too, under what is worse`() {
        app(tick(ALLOWED.copy(exactAlarms = false)), notify) {
            assertEquals("they do come", true, switchedOn(s(R.string.nat_use_notify)))
            click(button(open, R.string.nat_need_exact))
            assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, opened())
        }
        app(tick(noNotices.copy(exactAlarms = false)), notify) {
            assertTrue(all().toString(), all().indexOf(s(R.string.nat_notify_blocked)) in 0..<all().indexOf(s(R.string.nat_need_exact)))
        }
    }

    // ---------- Places ----------

    @Test fun `location that is missing is explained first, and then asked`() = both { lang ->
        for ((facts, title) in listOf(noLocation to R.string.nat_pair_loc_title, ALLOWED.copy(locationAlways = false) to R.string.nat_loc_background_title)) app(tick(facts, lang), places, lang) {
            assertTrue(all().toString(), has(s(R.string.nat_loc_always)) && has(s(R.string.nat_loc_always_ask)))
            assertEquals(false, switchedOn(s(R.string.nat_use_places)))
            click(button(allow, R.string.nat_loc_always))
            assertTrue("our explanation: ${all()}", has(s(title)))
            assertEquals(null, asked())
            click(s(R.string.nat_pair_loc_ok))
            assertTrue(asked().orEmpty().any { "LOCATION" in it })
        }
    }

    @Test fun `location that was refused leads to the phone's settings, from the card and from the switch`() {
        for (check in listOf(PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS)) {
            val facts = (if (check == PhoneCheck.LOCATION) noLocation else ALLOWED.copy(locationAlways = false)).copy(refused = setOf(check))
            for (tap in listOf(button(open, R.string.nat_loc_always), s(R.string.nat_use_places))) app(tick(facts), places) {
                assertTrue(all().toString(), has(s(R.string.nat_loc_settings_hint_background)))
                click(tap)
                assertEquals("$check, $tap", Settings.ACTION_APPLICATION_DETAILS_SETTINGS, opened())
            }
        }
    }

    @Test fun `no warning without a place, nor when they are switched off by choice`() {
        app(tick(noLocation, empty = true), places) {
            assertFalse("nobody uses a place: ${all()}", has(s(R.string.nat_loc_always)))
            assertEquals("the switch says what it needs", false, switchedOn(s(R.string.nat_use_places)))
            click(s(R.string.nat_use_places))
            assertTrue("and still asks: ${all()}", has(s(R.string.nat_pair_loc_title)))
        }
        app(tick(noLocation, off = "places"), places) { assertTrue(all().toString(), has(s(R.string.nat_places_off)) && !has(s(R.string.nat_loc_always))) }
    }

    @Test fun `location that is off on the phone is said only here`() {
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(false)
        app(tick(ALLOWED), places) {
            assertTrue(all().toString(), has(s(R.string.nat_loc_phone_off)) && has(s(R.string.nat_loc_phone_off_do)))
            assertFalse("no permission, so no dot: ${all()}", has(s(R.string.nat_need_gear)))
            click(button(open, R.string.nat_loc_phone_off))
            assertEquals(Settings.ACTION_LOCATION_SOURCE_SETTINGS, opened())
            covered { shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true) }
            assertFalse(all().toString(), has(s(R.string.nat_loc_phone_off)))
        }
    }

    @Test fun `notifications are named here only when the other page does not say it`() {
        app(tick(noNotices), places) {
            assertFalse("that is said on top of Notifications: ${all()}", has(button(allow, R.string.nat_need_notifications)))
            assertTrue("the switch says it: ${all()}", all().any { s(R.string.nat_loc_missing_notifications) in it })
        }
        app(tick(noNotices, off = "reminders"), places) { assertTrue(all().toString(), canClick(button(allow, R.string.nat_need_notifications))) }
        app(tick(ALLOWED.copy(placeChannel = false)), places) {
            click(button(open, R.string.nat_need_location))
            assertEquals(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS, opened())
        }
        app(tick(ALLOWED.copy(placeChannel = false)), notify) { assertFalse("the reminders do come: ${all()}", all().any { it.startsWith("$open, ") }) }
    }

    // ---------- the list of features ----------

    @Test fun `the window in the list of features has the same button`() {
        for ((facts, word) in listOf(noNotices to allow, ALLOWED.copy(notifications = false) to open)) app(tick(facts), Screen.Destination(Dest.SETTINGS, OwnSettings.FEATURES)) {
            click(s(R.string.reminders_channel))
            assertTrue("$word: ${all()}", has(s(R.string.nat_notify_refused_text)) && canClick(word))
        }
    }
}
