package nl.detussenpartij.tick

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What must stay exactly as the old app had it for calendars on this phone, the update check and the pairing link
 * ([LegacyInvariants], milestone 4C): where the phone keeps its state, and the names Android remembers. A test that
 * fails here means an installed app would lose something at the switch-over.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyPhoneInvariantsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences(LegacyInvariants.PREFS, Context.MODE_PRIVATE)

    @Test fun `the phone keeps the ticked calendars, the update check and the pairing secret under the same names`() {
        Prefs.setPhoneCals(app, "3,7", true)
        Prefs.setPhoneCalsSent(app, 5)
        Prefs.setPhoneCalsError(app, "no")
        Prefs.setPhoneCalsOffSent(app, true)
        // New in this app; the old one leaves them alone and has no use for them.
        Prefs.setPhoneCalsOwn(app, "{}")
        Prefs.setPhoneCalsLinks(app, "{}")
        Prefs.setPhoneCalsLogin(app, 4)
        Prefs.setUpdateCheckedAt(app, 6)
        Prefs.setUpdateNotified(app, "1.2.3")
        prefs.edit().putString("pairNonce", "abc").putLong("pairNonceAt", 7).commit()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals((LegacyInvariants.PHONE_WIPED + LegacyInvariants.PHONE_KEPT).toSet(), prefs.all.keys)
        assertEquals("as the old app wrote them", "3,7", prefs.getString("phoneCals", null))
        assertEquals(true, prefs.getBoolean("phoneCalsDirty", false))
        assertEquals(5L, prefs.getLong("phoneCalsSent", 0))
        assertEquals("no", prefs.getString("phoneCalsError", null))
        assertEquals(6L, prefs.getLong("updateCheckedAt", 0))
        assertEquals("1.2.3", prefs.getString("updateNotified", null))
        assertEquals("abc", Prefs.pairNonce(app))
        assertEquals(7L, Prefs.pairNonceAt(app))

        Prefs.wipeAccountData(app, false)
        assertEquals("the calendars belong to the account, the rest to the phone", LegacyInvariants.PHONE_KEPT.toSet(), prefs.all.keys)

        Prefs.clearPairNonce(app)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(setOf("updateCheckedAt", "updateNotified"), prefs.all.keys)
    }

    /** The server ended the login: what somebody typed or chose here waits for the same person. */
    @Test fun `a revoked key leaves the draft and the ticked calendars, another login takes them`() {
        Prefs.setPhoneCals(app, "3,7", true)
        Prefs.setPhoneCalsSent(app, 5)
        prefs.edit().putString("quickDraft", "{}").putString("agenda", "[]").commit()
        Prefs.wipeAccountData(app, true)
        assertEquals(setOf("phoneCals", "phoneCalsDirty", "quickDraft"), prefs.all.keys)
        Prefs.wipeAccountData(app, false)
        assertEquals(emptySet<String>(), prefs.all.keys)
    }

    /** The server moved the calendars to the new key, or has none for it: either way they stay ticked and go up again. */
    @Test fun `the same person who logs in again keeps the ticked calendars, and they are sent once more`() {
        Prefs.setPhoneCals(app, "3,7", false)
        Prefs.setPhoneCalsSent(app, 5)
        LegacyLocation.keyReplaced(app)
        assertEquals("3,7", Prefs.phoneCals(app))
        assertTrue(Prefs.phoneCalsDirty(app))
        prefs.edit().clear().commit()
        LegacyLocation.keyReplaced(app)
        assertFalse("nothing ticked, nothing to send", Prefs.phoneCalsDirty(app))
    }

    @Test fun `what is read back is what the old app would have read`() {
        assertEquals("", Prefs.phoneCals(app))
        assertFalse(Prefs.phoneCalsDirty(app))
        assertEquals(0L, Prefs.phoneCalsSent(app))
        assertEquals("", Prefs.phoneCalsError(app))
        assertFalse(Prefs.phoneCalsOffSent(app))
        assertEquals(0L, Prefs.updateCheckedAt(app))
        assertEquals("", Prefs.updateNotified(app))
        assertEquals("", Prefs.pairNonce(app))
        assertEquals(setOf("3", "7"), PhoneCalPlan.split("3,7"))
        assertEquals(14 * 60 * 1000L, PhoneCalPlan.MIN_GAP_MS)
        assertEquals(10, PhoneCalPlan.MAX_CALENDARS)
        assertEquals(500, PhoneCalPlan.MAX_EVENTS)
        assertEquals(24 * 60 * 60 * 1000L, UpdateCheck.INTERVAL_MS)
    }

    @Test fun `the numbers and names the system or another screen knows`() {
        assertEquals("updates", LegacyInvariants.UPDATE_CHANNEL)
        assertEquals(0x7ac0, LegacyInvariants.UPDATE_NOTIFICATION)
        assertEquals(2, LegacyInvariants.REQ_MIC)
        assertEquals(4, LegacyInvariants.REQ_CALENDAR)
        assertEquals(LegacyInvariants.REQ_CALENDAR, PhoneCalView.REQ)
        assertEquals("phonecal", Features.PHONECAL)
        assertEquals("updates", Features.UPDATES)
        assertEquals("voice", Features.VOICE)
        assertEquals("the name the current app's manifest has, so the switch-over only adds the filter", "nl.detussenpartij.tick.PairActivity", PairActivity::class.java.name)
    }

    @Test fun `every build may read the calendar and none may write it`() {
        val asked = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions!!.toList()
        assertTrue(Manifest.permission.READ_CALENDAR in asked)
        assertFalse(Manifest.permission.WRITE_CALENDAR in asked)
        assertFalse(Manifest.permission.REQUEST_INSTALL_PACKAGES in asked)
        assertEquals("the microphone only outside Google Play", !BuildConfig.PLAY_STORE, Manifest.permission.RECORD_AUDIO in asked)
    }
}
