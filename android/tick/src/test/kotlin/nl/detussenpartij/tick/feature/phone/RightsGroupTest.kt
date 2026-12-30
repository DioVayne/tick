package nl.detussenpartij.tick.feature.phone

import android.Manifest
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.NeededRight
import nl.detussenpartij.tick.NeededRights
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneFacts
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.settings.SettingsBlocks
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

/** The group "This still has to be turned on" on top of Settings; what is needed when is in NeededRightsTest. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RightsGroupTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int, vararg args: Any): String = app.getString(id, *args)

    private val today = Screen.Destination(Dest.TODAY)
    private val settings = Screen.Destination(Dest.SETTINGS)

    private val heading get() = s(R.string.nat_need_title)
    private val notices get() = s(R.string.nat_need_notifications)
    private val late get() = s(R.string.nat_need_exact)
    private val slow get() = s(R.string.nat_need_battery)
    private val places get() = s(R.string.nat_need_location)
    private val always get() = s(R.string.nat_need_always)
    private val more get() = s(R.string.nat_need_more)
    private val leave get() = s(R.string.nat_phone_leave)

    /** A button says its word and what it is about. */
    private fun allow(title: String) = s(R.string.nat_phone_perm_allow) + ", " + title
    private fun open(title: String) = s(R.string.nat_need_open) + ", " + title

    private val three = ALLOWED.copy(notifications = false, notificationPermission = false, exactAlarms = false, battery = false)
    private val four = three.copy(location = false, locationAlways = false)

    private fun app(tick: SampleTick, lang: String = "en", vararg screens: Screen = arrayOf(today, settings), width: Int = 411, height: Int = 891, fontScale: Float = 1f, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(tick, lang, width = width, height = height, fontScale = fontScale, dialogs = true, content = { Shell(tick.features, stack) }) { act(stack) }
    }

    private fun tick(facts: PhoneFacts?, lang: String = "en", empty: Boolean = false) = SampleTick(lang, empty = empty).also { it.phone = facts }
    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Before fun nothingKept() {
        app.getSharedPreferences("tick_phone", android.content.Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun `a row for each, the worst first, with what its button really does`() = both { lang ->
        app(tick(three, lang), lang) {
            val search = place(s(R.string.nat_set_search))
            assertTrue("under the search field: ${all()}", spot(heading).top >= search.bottom)
            val tops = listOf(heading, notices, late, slow, s(SettingsBlocks.look(SettingsGroup.Display).title)).map { spot(it).top }
            assertEquals("in this order", tops.sorted(), tops)
            val battery = if (BuildConfig.PLAY_STORE) open(slow) else allow(slow)
            for (button in listOf(allow(notices), open(late), battery, "$leave, $slow")) assertTrue("$button: ${all()}", canTap(button) && touchSize(button) >= 47.9f)
            assertEquals("only the battery can be left", 1, all().count { it.startsWith("$leave, ") })
            assertFalse(all().toString(), has(places) || has(more))
        }
    }

    @Test fun `nothing missing, nothing there`() = both { lang ->
        app(tick(ALLOWED, lang), lang) { assertFalse(all().toString(), has(heading)) }
    }

    @Test fun `with four things the last is behind one more thing`() = both { lang ->
        app(tick(four, lang), lang) { stack ->
            assertTrue(all().toString(), has(slow) && !has(places) && canTap(more))
            click(more)
            assertEquals(Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Phone)), stack.current)
        }
    }

    @Test fun `solved one by one, each row goes and the others stay`() {
        val sample = tick(four)
        app(sample) {
            covered { sample.phone = four.copy(notifications = true, notificationPermission = true) }
            assertTrue(all().toString(), !has(notices) && has(late) && has(slow) && has(places) && !has(more))
            covered { sample.phone = four.copy(notifications = true, notificationPermission = true, exactAlarms = true) }
            assertTrue(all().toString(), !has(late) && has(slow) && has(places))
            click("$leave, $slow")
            assertTrue("left as it is: ${all()}", !has(slow) && has(places) && has(heading))
            covered { sample.phone = ALLOWED.copy(battery = false, locationAlways = false) }
            assertTrue("then all the time, in the same row: ${all()}", !has(places) && has(always))
            covered { sample.phone = ALLOWED.copy(battery = false) }
            assertFalse("all is well: ${all()}", has(heading) || has(always))
        }
        app(tick(ALLOWED.copy(battery = false))) { assertFalse("the battery stays left: ${all()}", has(heading)) }
        app(tick(ALLOWED)) { }
        app(tick(ALLOWED.copy(battery = false))) { assertTrue("allowed once and taken away again is news: ${all()}", has(slow) && canTap("$leave, $slow")) }
    }

    /** The first picture after coming back is the right one already. */
    @Test fun `back from the phone it is gone at once`() {
        val sample = tick(ALLOWED.copy(exactAlarms = false))
        app(sample) {
            assertTrue(has(late))
            covered(settled = false) { sample.phone = ALLOWED }
            val seen = frames(5) { has(heading) }
            assertEquals(setOf(false), seen.toSet())
        }
    }

    @Test fun `what is switched off in Tick does not stand there, and nothing is said twice`() = both { lang ->
        val off = tick(three.copy(battery = true, locationAlways = false), lang).also { t -> listOf("reminders", "places").forEach { t.features.context.user.set(it, false) } }
        app(off, lang) { assertFalse(all().toString(), has(heading)) }
        app(tick(three, lang), lang) {
            assertFalse("not at the row Notifications too: ${all()}", has(s(R.string.nat_notify_refused)))
            assertTrue("this phone: only what is on the page", has(s(R.string.nat_about_phone)))
        }
        app(tick(ALLOWED.copy(location = false, locationAlways = false, calendar = false), lang, empty = true), lang) { assertFalse("no place in use: ${all()}", has(heading)) }
    }

    @Test fun `not while searching, and back when the search ends`() {
        app(tick(three)) {
            type(s(R.string.nat_set_search), "night")
            assertFalse(all().toString(), has(heading) || has(notices))
            type(s(R.string.nat_set_search), "")
            assertTrue(all().toString(), has(heading) && has(notices))
        }
    }

    @Test fun `on a tablet it stands above the list in the left column`() {
        app(tick(three), width = 1280, height = 1000) {
            val row = place(s(R.string.set_notifications))
            assertTrue("${spot(notices)} $row", spot(notices).bottom < row.top && spot(slow).left >= row.left && spot(slow).right <= row.right)
            assertTrue(canTap(allow(notices)))
        }
    }

    @Test fun `with large letters on a narrow phone nothing is cut off`() = both { lang ->
        app(tick(three, lang), lang, width = 360, height = 1600, fontScale = 1.5f) { assertEquals(emptyList<String>(), cut()) }
    }

    // ---------- the buttons ----------

    @Test fun `each button does its one thing, and Settings stays`() {
        app(tick(three)) { stack ->
            click(allow(notices))
            assertEquals(listOf(Manifest.permission.POST_NOTIFICATIONS), shadowOf(activity).lastRequestedPermission.requestedPermissions.toList())
            assertEquals(settings, stack.current)
        }
        app(tick(three)) {
            click(open(late))
            assertEquals(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, shadowOf(activity).nextStartedActivity.action)
        }
        app(tick(ALLOWED.copy(location = false, locationAlways = false))) {
            click(allow(places))
            assertTrue("Tick explains first: ${all()}", has(s(R.string.nat_pair_loc_title)))
        }
        app(tick(ALLOWED.copy(notifications = false, notificationPermission = false, refused = setOf(PhoneCheck.NOTIFICATIONS)))) {
            assertFalse(all().toString(), has(allow(notices)))
            click(open(notices))
            assertEquals(Settings.ACTION_APP_NOTIFICATION_SETTINGS, shadowOf(activity).nextStartedActivity.action)
        }
    }

    /** The list of all permissions has the same words on its buttons. Robolectric's phone allows nothing by itself. */
    @Test fun `the page Permissions says Allow only when Android asks`() = both { lang ->
        app(tick(null, lang), lang, today, Screen.Destination(LegacyPhone.SCREEN)) {
            val said = all()
            fun button(check: Int) = said.drop(said.indexOf(s(check))).first { it == s(R.string.nat_phone_perm_allow) || it == s(R.string.nat_need_open) }
            assertEquals(s(R.string.nat_phone_perm_allow), button(R.string.nat_phone_perm_notifications))
            assertEquals(s(R.string.nat_need_open), button(R.string.nat_phone_perm_exact))
            assertEquals(s(R.string.nat_phone_perm_allow), button(R.string.nat_phone_perm_location))
            assertEquals("the Google Play app may not ask for it", s(if (BuildConfig.PLAY_STORE) R.string.nat_need_open else R.string.nat_phone_perm_allow), button(R.string.nat_phone_perm_battery))
        }
    }

    // ---------- nothing moves ----------

    private fun rights(vararg checks: PhoneCheck): List<NeededRight> = NeededRights.list(
        setOf("reminders", "places", "battery"), false,
        ALLOWED.copy(
            notifications = PhoneCheck.NOTIFICATIONS !in checks, exactAlarms = PhoneCheck.EXACT_ALARMS !in checks, battery = PhoneCheck.BATTERY !in checks,
            location = PhoneCheck.LOCATION !in checks, locationAlways = PhoneCheck.LOCATION_ALWAYS !in checks,
        ),
        placesInUse = true, batteryLeft = false,
    )

    @Test fun `while somebody looks a row may go but not come`() {
        val look = RightsGroupLook()
        fun shown(opening: Int, complete: Boolean, vararg now: PhoneCheck) = look.rows(opening, complete, rights(*now)).map { it.check }
        assertEquals("not all is known yet", listOf(PhoneCheck.BATTERY), shown(0, false, PhoneCheck.BATTERY))
        assertEquals(listOf(PhoneCheck.BATTERY, PhoneCheck.LOCATION), shown(0, true, PhoneCheck.BATTERY, PhoneCheck.LOCATION))
        assertEquals("nothing comes in between", listOf(PhoneCheck.BATTERY, PhoneCheck.LOCATION), shown(0, true, PhoneCheck.NOTIFICATIONS, PhoneCheck.BATTERY, PhoneCheck.LOCATION))
        assertEquals("location is one row", listOf(PhoneCheck.LOCATION_ALWAYS), shown(0, true, PhoneCheck.LOCATION_ALWAYS))
        assertEquals("gone is gone", listOf(PhoneCheck.LOCATION_ALWAYS), shown(0, true, PhoneCheck.BATTERY, PhoneCheck.LOCATION_ALWAYS))
        assertEquals("looked anew", listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.BATTERY), shown(1, true, PhoneCheck.NOTIFICATIONS, PhoneCheck.BATTERY))
    }

    /** What comes has its room at once; only what goes slides away. The line below the group shows how high it is. */
    @Test fun `a row that comes is not cut off, and one that goes slides shut`() {
        val three = rights(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY)
        val four = rights(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.BATTERY, PhoneCheck.LOCATION)
        val now = mutableStateOf(three)
        appStage(tick(ALLOWED), "en", content = { TickTheme { Column { RightsGroupContent(now.value, {}, {}, {}); Text("below") } } }) {
            val low = spot("below").top
            now.value = four
            val seen = frames(12) { if (has(more)) spot("below").top else null }.filterNotNull()
            settle()
            val high = spot("below").top
            assertTrue("$high under $low", high > low + 40)
            assertEquals("whole from the first picture", setOf(high), seen.toSet())
            now.value = three
            val shut = frames(40) { if (has(more)) null else spot("below").top }.filterNotNull()
            assertTrue("slides: $shut", shut.any { it < high - 1 && it > low + 1 } && shut.zipWithNext().all { (a, b) -> b <= a })
            settle()
            assertEquals(low, spot("below").top)
        }
    }

    /** From a shortcut the app may open right here, before the shell has looked at the phone. */
    @Test fun `the first picture of Settings has it`() {
        val sample = tick(three)
        var on by mutableStateOf(false)
        val stack = BackStack(listOf(today, settings))
        appStage(sample, "en", content = { if (on) Shell(sample.features, stack) }) {
            on = true
            val display = s(SettingsBlocks.look(SettingsGroup.Display).title)
            val seen = frames(30) { if (has(display)) spot(display).top to has(heading) else null }.filterNotNull()
            assertTrue(seen.isNotEmpty())
            assertEquals("$seen", 1, seen.toSet().size)
            assertTrue(seen.first().second)
        }
    }
}
