package nl.detussenpartij.tick.feature.reminders

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.notify.NoticeButtonReceiver
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.notify.PushState
import nl.detussenpartij.tick.core.notify.ReminderReceiver
import nl.detussenpartij.tick.ui.FeatureList
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The reminders feature in the app: its texts, its place in Settings, and what the app's manifest ends up with. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RemindersFeatureTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Test fun `the feature gives the notification code its texts, in both languages`() {
        assertEquals("reminders", RemindersFeature.id)
        val texts = Notices.texts!!
        val ids = listOf(texts.channelName, texts.channelDescription, texts.done, texts.snooze, texts.failedOffline, texts.failedAuth)
        for (lang in listOf("en", "nl")) {
            RuntimeEnvironment.setQualifiers("+$lang")
            for (id in ids) assertTrue(context.resources.getResourceEntryName(id), context.getString(id).isNotBlank())
            assertTrue(context.getString(texts.failedServer, "503").contains("503"))
        }
        RuntimeEnvironment.setQualifiers("+en")
        assertEquals("Reminders", context.getString(texts.channelName))
        assertEquals("Done", context.getString(texts.done))
        assertEquals("In 1 hour", context.getString(texts.snooze))
        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals("Herinneringen", context.getString(texts.channelName))
        assertEquals("Klaar", context.getString(texts.done))
        assertEquals("Over 1 uur", context.getString(texts.snooze))
    }

    @Test fun `it adds its settings and no screen`() {
        val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches())
        assertTrue(registry.isEnabled(RemindersFeature.id))
        assertEquals("an older Tick keeps the daily reminder for the browser", listOf("reminders.test"), RemindersFeature.settings(ServerConfig.NONE).map { it.id })
        assertEquals(listOf("reminders.test", "overdue"), RemindersFeature.settings(ServerConfig(flags = mapOf("appSettings" to true))).map { it.id })
        assertEquals(emptyList<String>(), RemindersFeature.destinations().map { it.id })
        // The Play build has reminders too.
        assertTrue(FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = true), MemoryUserSwitches()).isEnabled(RemindersFeature.id))
        // Switched off by the user it contributes nothing.
        assertFalse(FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore = false), MemoryUserSwitches(off = setOf("reminders"))).isEnabled(RemindersFeature.id))
    }

    @Test fun `every state of push has its own line in Settings`() {
        val texts = PushState.entries.map { pushText(it) }
        assertEquals(texts.distinct(), texts)
        assertEquals(R.string.reminders_push_build, pushText(PushState.NOT_IN_BUILD))
        assertEquals(R.string.reminders_push_none, pushText(PushState.NOT_CONFIGURED))
        assertNull("it works: nothing to say", pushText(PushState.ON))
    }

    @Test fun `the app's manifest asks for notifications and exact alarms, and has the receivers`() {
        val info = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_RECEIVERS or PackageManager.GET_PERMISSIONS)
        val asked = info.requestedPermissions!!.toList()
        assertTrue(asked.containsAll(listOf("android.permission.POST_NOTIFICATIONS", "android.permission.SCHEDULE_EXACT_ALARM", "android.permission.RECEIVE_BOOT_COMPLETED")))
        assertFalse("android.permission.USE_EXACT_ALARM" in asked)
        val receivers = info.receivers!!.associateBy { it.name }
        assertFalse(receivers.getValue(ReminderReceiver::class.java.name).exported)
        assertFalse(receivers.getValue(NoticeButtonReceiver::class.java.name).exported)
        val boot = context.packageManager.queryBroadcastReceivers(Intent(Intent.ACTION_BOOT_COMPLETED).setPackage(context.packageName), 0)
        assertNotNull(boot.singleOrNull { it.activityInfo.name == ReminderReceiver::class.java.name })
        val exact = context.packageManager.queryBroadcastReceivers(Intent(AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED).setPackage(context.packageName), 0)
        assertNotNull(exact.singleOrNull { it.activityInfo.name == ReminderReceiver::class.java.name })
    }
}
