package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * The Google Play build (`-PtickPreset=play`) has no voice add and no update check: not the classes, not the
 * permission, and nothing the rest of the app could reach them through. Only compiled for that build.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PlayPartsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    private fun exists(name: String) = try {
        Class.forName(name)
        true
    } catch (e: ClassNotFoundException) {
        false
    }

    @Test fun `the classes that record and that look on GitHub are not in the build`() {
        assertTrue(BuildConfig.PLAY_STORE)
        assertFalse(GeneralParts.PRESENT)
        assertFalse(exists("nl.detussenpartij.tick.VoiceAdd"))
        assertFalse(exists("nl.detussenpartij.tick.VoiceAdd\$Hook"))
        assertFalse(exists("nl.detussenpartij.tick.Updates"))
        assertTrue("the rule itself is there, and says no", exists("nl.detussenpartij.tick.UpdateRule"))
    }

    @Test fun `the app asks for no microphone and no install permission`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertFalse(Manifest.permission.RECORD_AUDIO in asked)
        assertFalse(Manifest.permission.REQUEST_INSTALL_PACKAGES in asked)
        assertFalse(Manifest.permission.ACTIVITY_RECOGNITION in asked)
        assertNull("the app does not even name the microphone permission", PhoneChecks.microphonePermission)
        assertFalse(PhoneChecks.read(app).microphone)
        assertTrue("calendars on this phone are in the Play app too", Manifest.permission.READ_CALENDAR in asked)
        assertFalse(Manifest.permission.WRITE_CALENDAR in asked)
    }

    @Test fun `nothing is put on the hook of Quick add, and the update check does nothing`() {
        LegacyPhone.install()
        assertNull(QuickAddActivity.voice)
        assertFalse(LegacyPhone.voiceInBuild())
        assertFalse(LegacyPhone.updatesAvailable())
        assertFalse(LegacyPhone.updatesAvailable(playStore = false, applicationId = "nl.detussenpartij.tick"))
        GeneralParts.updateCheckIfDue(app)
        assertNull(GeneralParts.updateCheckNow(app))
        assertNull(GeneralParts.updateDownload(app))
        assertFalse(LegacyPhone.openUpdateDownload(app))
        assertEquals(LegacyPhone.UpdateAnswer.Latest, runBlocking { LegacyPhone.checkForUpdate(app) })
        assertEquals(0L, Prefs.updateCheckedAt(app))
    }
}
