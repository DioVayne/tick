package nl.detussenpartij.tick.feature.settings

import android.Manifest
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.os.PowerManager
import android.provider.Settings
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

/** Rows that used to explain or do nothing and now do something: each permission, the refresh row and the widget. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PermissionRowsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private fun s(id: Int): String = context.getString(id)

    private val today = Screen.Destination(Dest.TODAY)
    private fun group(group: SettingsGroup) = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(group))

    private fun app(lang: String, group: SettingsGroup, act: AppStage.(SettingsTick, BackStack) -> Unit) {
        val sample = SettingsTick(lang)
        sample.tick.phone = null // the phone itself is asked
        val stack = BackStack(listOf(today, group(group)))
        appStage(sample.tick, lang, dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(sample, stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    private fun allow(battery: Boolean) {
        shadowOf(context).grantPermissions(
            Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
            Manifest.permission.ACCESS_BACKGROUND_LOCATION, Manifest.permission.ACTIVITY_RECOGNITION, Manifest.permission.READ_CALENDAR,
        )
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(true)
        ShadowAlarmManager.setCanScheduleExactAlarms(true)
        shadowOf(context.getSystemService(PowerManager::class.java)).setIgnoringBatteryOptimizations(context.packageName, battery)
    }

    @Test fun `with everything allowed each row opens the place to change it`() = both { lang ->
        allow(battery = true)
        app(lang, SettingsGroup.Phone) { _, stack ->
            assertTrue(all().toString(), isHeading(s(R.string.nat_phone_perm_ok)) && !has(s(R.string.nat_phone_perm_missing)))
            for ((row, screen) in listOf(
                R.string.nat_phone_perm_notifications to Settings.ACTION_APP_NOTIFICATION_SETTINGS,
                R.string.nat_phone_perm_exact to Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                R.string.nat_phone_perm_location to Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            )) {
                assertTrue("$lang ${s(row)} is a button", isButton(s(row)))
                click(s(row))
                assertEquals(s(row), screen, shadowOf(activity).nextStartedActivity?.action)
            }
            click(s(R.string.nat_phone_perm_battery))
            assertEquals(Screen.Destination(Dest.SETTINGS, "battery"), stack.current)
        }
    }

    @Test fun `while the battery is held back there are the question and the steps`() = both { lang ->
        allow(battery = false)
        app(lang, SettingsGroup.Phone) { _, stack ->
            assertTrue(all().toString(), isHeading(s(R.string.nat_phone_perm_missing)) && isHeading(s(R.string.nat_phone_perm_ok)))
            click(s(R.string.nat_battery_show))
            assertEquals(Screen.Destination(Dest.SETTINGS, "battery"), stack.current)
        }
    }

    @Test fun `the row that refreshes stands with the account and does it`() = both { lang ->
        app(lang, SettingsGroup.Account) { sample, _ ->
            assertTrue(all().toString(), isButton(s(R.string.nat_phone_refresh)))
            sample.tick.server.offline = true
            click(s(R.string.nat_phone_refresh))
            until("it says why it did not work: ${all()}") { all().any { s(R.string.nat_error_offline) in it } }
        }
    }

    @Test fun `the widget is added from Settings where the home screen can do that, else it is explained`() = both { lang ->
        val widgets = shadowOf(AppWidgetManager.getInstance(context))
        widgets.setRequestPinAppWidgetSupported(true)
        app(lang, SettingsGroup.Widget) { _, _ -> assertTrue(all().toString(), isButton(s(R.string.nat_widget_add)) && has(s(R.string.nat_now_widget_none))) }
        widgets.setRequestPinAppWidgetSupported(false)
        app(lang, SettingsGroup.Widget) { _, _ ->
            assertFalse(all().toString(), has(s(R.string.nat_widget_add)))
            assertTrue(all().toString(), has(s(R.string.nat_info_widget)))
        }
    }
}
