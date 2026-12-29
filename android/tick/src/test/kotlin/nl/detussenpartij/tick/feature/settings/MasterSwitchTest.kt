package nl.detussenpartij.tick.feature.settings

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.graphics.toArgb
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.ChoiceRow
import nl.detussenpartij.tick.core.design.OpenRow
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.RowGroup
import nl.detussenpartij.tick.core.design.RowHeading
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.WarningGroup
import nl.detussenpartij.tick.core.design.WarningRow
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers

/**
 * The switch of a feature on its page ([rememberMaster]), large on top of Places or a row at the end of Notifications, in
 * all it can be: on, turned off by the person, held back by the phone, refused, and allowed in the phone's settings
 * meanwhile. It is the switch under Features, so the two always say the same. Plus what a screen reader and a finger find on the rows it is made of.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class MasterSwitchTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private val today = Screen.Destination(Dest.TODAY)
    private fun settings(at: String? = null) = Screen.Destination(Dest.SETTINGS, at)
    private val notify = settings(SettingsBlocks.arg(SettingsGroup.Notify))
    private val features = settings(OwnSettings.FEATURES)
    private val places = settings(SettingsBlocks.arg(SettingsGroup.Places))

    private fun app(tick: SampleTick, vararg screens: Screen, act: AppStage.(BackStack) -> Unit) {
        // What this phone itself says, as the permissions are given here.
        tick.phone = null
        val stack = BackStack(screens.toList())
        appStage(tick, "en", dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun notifications(allowed: Boolean) {
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(allowed)
        if (allowed) shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS) else shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun location(allowed: Boolean) {
        val all = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        shadowOf(RuntimeEnvironment.getApplication()).let { if (allowed) it.grantPermissions(*all) else it.denyPermissions(*all) }
    }

    /** What the phone was asked for last. */
    private fun AppStage.asked(): List<String> = shadowOf(activity).lastRequestedPermission?.requestedPermissions?.toList().orEmpty()

    /** Every screen that was opened since this was asked last. */
    private fun started(): List<String?> = generateSequence { shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity }.map { it.action }.toList()

    /** The person answers the question of the phone, which lies over the app until then. */
    @Suppress("DEPRECATION")
    private fun AppStage.answer(yes: Boolean) {
        val question = shadowOf(activity).lastRequestedPermission
        val result = if (yes) PackageManager.PERMISSION_GRANTED else PackageManager.PERMISSION_DENIED
        ReflectionHelpers.setField(activity, "mHasCurrentPermissionsRequest", false) // the question is gone from the screen
        covered { activity.onRequestPermissionsResult(question.requestCode, question.requestedPermissions, IntArray(question.requestedPermissions.size) { result }) }
    }

    private val use get() = s(R.string.nat_use_notify)
    private val usePlaces get() = s(R.string.nat_use_places)

    @Test fun `on and off are the same on the page and under Features, and off keeps the switch`() {
        notifications(true)
        val tick = SampleTick("en")
        val name = featureNameOf(tick, "reminders")
        app(tick, today, notify) { stack ->
            assertEquals(true, switchedOn(use))
            click(use)
            click(s(R.string.nat_master_off))
            assertFalse("the stored switch of the feature", tick.features.isEnabled("reminders"))
            assertEquals("it is still there, off: ${all()}", false, switchedOn(use))
            assertEquals("and the page is still open", notify, stack.current)
            stack.open(Dest.SETTINGS, OwnSettings.FEATURES)
            settle()
            assertEquals("the same under Features", false, switchedOn(name))
            click(name)
            assertTrue(tick.features.isEnabled("reminders"))
            assertEquals(true, switchedOn(name))
            back()
            assertEquals("and back on the page", true, switchedOn(use))
        }
    }

    @Test fun `before notifications go off it asks, on the page and under Features, and Cancel changes nothing`() {
        notifications(true)
        val tick = SampleTick("en")
        val question = s(R.string.nat_notify_ask_title)
        for ((screen, switch) in listOf(notify to use, features to featureNameOf(tick, "reminders"))) app(tick, today, screen) {
            click(switch)
            assertTrue("$screen: ${all()}", has(question) && has(s(R.string.nat_notify_ask_text)))
            assertTrue("nothing happened yet", tick.features.isEnabled("reminders"))
            turn(500)
            assertTrue("still there when Android makes the screen again: ${all()}", has(question))
            turn(411)
            click(s(R.string.dialog_cancel))
            assertFalse("the window is gone", has(question))
            assertTrue("and it is still on", tick.features.isEnabled("reminders") && switchedOn(switch) == true)
            click(switch)
            click(s(R.string.nat_master_off))
            assertFalse("now it is off", tick.features.isEnabled("reminders") || has(question))
            click(switch)
            assertTrue("on again without a question: ${all()}", tick.features.isEnabled("reminders") && !has(question))
        }
    }

    /** What the row of the feature [id] says as its name. */
    private fun featureNameOf(tick: SampleTick, id: String): String {
        var name = ""
        appStage(tick, "en", content = { name = featureName(tick.features.all.first { it.id == id }) }) {}
        return name
    }

    @Test fun `held back by the phone it is off with the reason, and a tap asks the phone at once`() {
        notifications(false)
        val tick = SampleTick("en")
        app(tick, today, notify) {
            assertEquals(false, switchedOn(use))
            assertTrue(all().toString(), has(s(R.string.nat_notify_refused)))
            assertTrue("the feature itself is on", tick.features.isEnabled("reminders"))
            click(use)
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
            assertTrue("it stays switched on", tick.features.isEnabled("reminders"))
            notifications(true)
            answer(yes = true)
            assertEquals("allowed: ${all()}", true, switchedOn(use))
            assertFalse(has(s(R.string.nat_notify_refused)))
        }
    }

    @Test fun `refused for good, the phone's settings open, and what was allowed there counts on the way back`() {
        notifications(false)
        RuntimeEnvironment.getApplication().getSharedPreferences("tick_phone", Context.MODE_PRIVATE).edit().clear().commit()
        app(SampleTick("en"), today, notify) {
            repeat(2) { // Android asks a second time; after that it does not any more
                click(use)
                assertEquals("asked", listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
                answer(yes = false)
                assertFalse("whoever just said no is not sent anywhere", Settings.ACTION_APP_NOTIFICATION_SETTINGS in started())
            }
            click(use)
            assertTrue("the next tap goes where it can still be changed", Settings.ACTION_APP_NOTIFICATION_SETTINGS in started())
            assertEquals("still off", false, switchedOn(use))
            covered { notifications(true) }
            assertEquals("on without another tap", true, switchedOn(use))
            covered { notifications(false) }
            assertEquals("and off when it was taken back", false, switchedOn(use))
        }
    }

    @Test fun `under Features a window says why, and there it can also be turned off`() {
        notifications(false)
        val tick = SampleTick("en")
        val name = featureNameOf(tick, "reminders")
        app(tick, today, features) { stack ->
            assertEquals("the same as on the page", false, switchedOn(name))
            click(name)
            assertTrue("why: ${all()}", has(s(R.string.nat_notify_refused_text)))
            assertEquals("nothing asked before that", emptyList<String>(), asked())
            turn(500)
            assertTrue("still there when Android makes the screen again: ${all()}", has(s(R.string.nat_notify_refused_text)))
            turn(411)
            click(s(R.string.nat_phone_perm_allow), last = true)
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), asked())
            assertFalse("the window is gone", has(s(R.string.nat_notify_refused_text)))
            click(name)
            click(s(R.string.nat_master_off))
            assertFalse(tick.features.isEnabled("reminders"))
            stack.open(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Notify))
            settle()
            assertEquals("off on purpose, on the page too", false, switchedOn(use))
            assertFalse("and that is not the fault of the phone", has(s(R.string.nat_notify_refused)))
            click(use)
            assertTrue("on again, and it asks at once", tick.features.isEnabled("reminders") && has(s(R.string.nat_notify_refused)))
        }
    }

    @Test fun `places say what is missing, explain it before the phone asks, and keep the list while off`() {
        notifications(true)
        location(false)
        val tick = SampleTick("en")
        app(tick, today, places) {
            assertEquals(false, switchedOn(usePlaces))
            assertTrue(all().toString(), all().any { s(R.string.nat_loc_missing_location) in it })
            click(usePlaces)
            assertTrue("our explanation first: ${all()}", has(s(R.string.nat_pair_loc_text)))
            assertEquals(emptyList<String>(), asked())
            click(s(R.string.nat_pair_loc_ok))
            assertTrue("then the phone: ${asked()}", Manifest.permission.ACCESS_FINE_LOCATION in asked())
            covered { location(true) }
            assertEquals("allowed in the phone's settings: ${all()}", true, switchedOn(usePlaces))
            click(usePlaces)
            assertFalse(tick.features.isEnabled("places"))
            assertTrue("what it means: ${all()}", has(s(R.string.nat_places_off)))
            assertTrue("your places stay, without a button that opens nothing: ${all()}", isHeading(s(R.string.nat_head_your_places)) && !has(s(R.string.nat_place_add)))
        }
    }

    @Test fun `notifications off by choice are a warning on the start screen, places are not`() {
        notifications(true)
        location(true)
        val tick = SampleTick("en")
        app(tick, today, settings()) {
            assertFalse("a row that is fine", warns(s(R.string.nat_about_advanced)))
            for (id in listOf("reminders", "places")) tick.features.context.user.set(id, false)
            settle()
            assertTrue("notifications: ${all()}", warns(s(R.string.nat_now_notify_off)))
            assertFalse("places: ${all()}", warns(s(R.string.set_places)))
        }
    }

    /** Is something in the row that says [name] in the colour of a warning? */
    private fun AppStage.warns(name: String): Boolean = TickPalettes.Standard.light.bell.toArgb() in pixels(name).toSet()

    @Test fun `a warning has its button and at most one more, and they say what they are for`() {
        val done = ArrayList<String>()
        appStage(SampleTick("en"), "en", content = {
            WarningGroup {
                WarningRow(TickIcons.Bell, "You get no notifications", "Allow notifications.", RowButton("Allow") { done += "bell" }, about = "notifications")
                WarningRow(TickIcons.Battery, "Android slows Tick down", "The widget may fall behind.", RowButton("Open phone settings", outside = true) { done += "battery" }, filled = false, about = "battery", other = RowButton("Leave it") { done += "leave" })
            }
        }) {
            assertFalse(canClick("You get no notifications") || canClick("The widget may fall behind."))
            for (button in listOf("Allow, notifications", "Open phone settings, battery", "Leave it, battery")) {
                assertTrue("$button: ${all()}", isButton(button))
                assertTrue("$button: ${touchSize(button)} dp", touchSize(button) >= 48f)
                click(button)
            }
            assertEquals(listOf("bell", "battery", "leave"), done)
        }
    }

    // ---------- the rows, for a screen reader and a finger ----------

    @Test fun `a split row has two targets, each says what it is, and one never does what the other does`() {
        var opened = 0
        var on = true
        val tick = SampleTick("en")
        appStage(tick, "en", content = { Column { RowGroup { SplitRow("Overdue", "Every day", on, onOpen = { opened++ }) { on = it } } } }) {
            assertEquals("the words and the switch", 2, tappable("Overdue"))
            assertTrue("the words are a button", isButton("Every day"))
            assertNull("and no switch", switchedOn("Every day"))
            click("Every day")
            assertEquals(1 to true, opened to on)
            assertEquals(true, switchedOn("Overdue"))
            assertTrue("${touchSize("Overdue")} dp", touchSize("Overdue") >= 48f)
            assertTrue("${touchSize("Every day")} dp", touchSize("Every day") >= 48f)
        }
    }

    @Test fun `a switch row and a choice row are one target, a heading is a heading, and at rest nothing can be tapped`() {
        var on = false
        var chosen = "a"
        appStage(SampleTick("en"), "en", dialogs = true, content = {
            Column {
                RowHeading("Reminders")
                RowGroup {
                    SwitchRow("Driving", on, state = "A big screen") { on = it }
                    ChoiceRow("Size", listOf("a" to "Small", "b" to "Large"), chosen, close = "Cancel") { chosen = it }
                    OpenRow("Resting", "Only while online", enabled = false) { error("it rests") }
                }
            }
        }) {
            assertTrue(isHeading("Reminders"))
            assertEquals(1, tappable("Driving"))
            assertEquals("the whole row is the switch", false, switchedOn("A big screen"))
            click("A big screen")
            assertTrue(on)
            assertTrue(isButton("Size") && has("Small"))
            click("Size")
            assertTrue("the chosen one says so", isSelected("Small") || selected("Small") == true)
            click("Large")
            assertEquals("b", chosen)
            assertFalse("a choice closes the window: ${all()}", has("Cancel"))
            assertFalse(canClick("Resting"))
        }
    }
}
