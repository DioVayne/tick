package nl.detussenpartij.tick.ui

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.PairActivity
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/**
 * The links with which the web app opens the app (Q-95, milestone 6D): the three addresses the current app answers
 * (`tick://settings`, `tick://sync`, `tick://pair`; its manifest, and public/applink.js and public/places.js that
 * write them), what this app reads in them ([TickLinks]), what its manifest claims, and what [LinkActivity] does.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LinkTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()

    @After fun tearDown() {
        OpenRequests.request.value?.let { OpenRequests.done(it) }
        OpenRequests.task.value?.let { OpenRequests.opened(it) }
    }

    // ---------- reading a link ----------

    @Test fun `the web app writes three links, and these are the ones that are read`() {
        val applink = File("../../public/applink.js").readText()
        val places = File("../../public/places.js").readText()
        assertTrue(applink.contains("intent://pair?code=") && applink.contains("intent://settings") && places.contains("intent://sync"))
        // Every one of them names the app it is for (`package=`): a link never goes to whichever app answers first.
        for (text in listOf(applink, places)) assertTrue(Regex("#Intent;scheme=tick;package=\\$\\{pkg\\};").containsMatchIn(text))
        val hosts = (Regex("intent://([a-z]+)").findAll(applink) + Regex("intent://([a-z]+)").findAll(places)).map { it.groupValues[1] }.toSet()
        // `logout` (Q-111) is not for this app: the web app writes it only with the secret (`unlink=`) that the current
        // app puts on its own address, and here logging out is a button of the app itself (TickRepository.logout).
        assertEquals("every address the web app writes (details is the Play Store's own)", setOf("pair", "settings", "sync", "logout", "details"), hosts)
        for (scheme in listOf("tick", "tick-next")) assertNull(TickLinks.read("$scheme://logout?secret=abcdefgh", scheme))
        // The current app's manifest answers these three, and `logout`.
        val old = File("../app/src/main/AndroidManifest.xml").readText()
        for (host in listOf("pair", "settings", "sync")) assertTrue(host, old.contains("android:host=\"$host\""))
        assertEquals(4, Regex("android:scheme=\"tick\"").findAll(old).count())
    }

    @Test fun `settings opens Tick on this phone, and with show=phonecal the calendars in Settings`() {
        assertEquals(TickLink.Open(TickLinks.PHONE), TickLinks.read("tick://settings", "tick"))
        assertEquals(TickLink.Open(Dest.SETTINGS, TickLinks.PHONECAL), TickLinks.read("tick://settings?show=phonecal", "tick"))
        assertEquals("another show: the screen itself", TickLink.Open(TickLinks.PHONE), TickLinks.read("tick://settings?show=other", "tick"))
        assertEquals(TickLink.Open(TickLinks.PHONE), TickLinks.read("TICK://Settings", "tick"))
        assertEquals("phone", TickLinks.PHONE)
        assertEquals("phonecal", TickLinks.PHONECAL)
    }

    @Test fun `sync carries the task the web app changed, and pair is told apart`() {
        assertEquals(TickLink.Sync(), TickLinks.read("tick://sync", "tick"))
        assertEquals(
            TickLink.Sync("7c0e2d3a-1111-4222-8333-444455556666", "2026-12-01T10:00:00.000Z"),
            TickLinks.read("tick://sync?task=7c0e2d3a-1111-4222-8333-444455556666&since=2026-12-01T10%3A00%3A00.000Z", "tick"),
        )
        assertEquals("an empty task is none", TickLink.Sync(), TickLinks.read("tick://sync?task=&since=", "tick"))
        assertEquals(TickLink.Pair, TickLinks.read("tick://pair?code=abc&base=https%3A%2F%2Ftick.example.com&nonce=n", "tick"))
    }

    @Test fun `anything else is not a link of the app`() {
        assertNull(TickLinks.read(null, "tick"))
        assertNull(TickLinks.read("", "tick"))
        assertNull(TickLinks.read("tick://", "tick"))
        assertNull(TickLinks.read("tick://delete", "tick"))
        assertNull(TickLinks.read("https://tick.example.com/settings", "tick"))
        assertNull(TickLinks.read("not a link at all", "tick"))
        for (broken in listOf("%", "%4", "%zz")) assertNull(broken, TickLinks.read("tick://settings?show=$broken", "tick"))
        // The scheme is that of this build: next to the current app it is not `tick`.
        assertNull(TickLinks.read("tick://settings", "tick-next"))
        assertEquals(TickLink.Open(TickLinks.PHONE), TickLinks.read("tick-next://settings", "tick-next"))
        assertNull(TickLinks.read("tick-next://settings", "tick"))
    }

    // ---------- what the app claims ----------

    private fun answers(uri: String): List<String> {
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(uri)).addCategory(Intent.CATEGORY_BROWSABLE).setPackage(app.packageName)
        return app.packageManager.queryIntentActivities(view, 0).map { it.activityInfo.name }
    }

    @Test fun `next to the current app this app answers tick-next links only, so the two never both answer`() {
        assumeFalse("about Tick Next, not the build of the switch-over (SwitchTest)", BuildConfig.SWITCHED)
        assertTrue("this app lives next to the current one", BuildConfig.APPLICATION_ID.endsWith(".next"))
        assertEquals("tick-next", BuildConfig.LINK_SCHEME)
        val link = LinkActivity::class.java.name
        assertEquals(listOf(link), answers("tick-next://settings"))
        assertEquals(listOf(link), answers("tick-next://settings?show=phonecal"))
        assertEquals(listOf(link), answers("tick-next://sync?task=a&since=b"))
        assertEquals("pairing has no door from outside yet", emptyList<String>(), answers("tick-next://pair?code=abc"))
        assertEquals(emptyList<String>(), answers("tick-next://other"))
        for (uri in listOf("tick://settings", "tick://settings?show=phonecal", "tick://sync", "tick://pair?code=abc")) {
            assertEquals("$uri stays with the current app", emptyList<String>(), answers(uri))
        }
        val activities = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_ACTIVITIES).activities!!
        assertTrue(activities.single { it.name == link }.exported)
        assertFalse(activities.single { it.name == PairActivity::class.java.name }.exported)
    }

    // ---------- what a link does ----------

    private val mine = BuildConfig.LINK_SCHEME
    private val other = if (BuildConfig.SWITCHED) "tick-next" else "tick"

    private fun open(uri: String): LinkActivity =
        Robolectric.buildActivity(LinkActivity::class.java, Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setClass(app, LinkActivity::class.java)).create().get()

    @Test fun `a settings link brings the app to the front on its screen, and the link activity is never seen`() {
        val activity = open("$mine://settings")
        assertTrue("it closes at once", activity.isFinishing)
        val started = shadowOf(app).nextStartedActivity
        assertEquals(NextActivity::class.java.name, started.component?.className)
        assertEquals(TickLinks.PHONE, started.getStringExtra(Notices.EXTRA_SCREEN))
        assertNull(started.getStringExtra(OpenRequests.EXTRA_ARG))
        // The launcher activity reads it as any other request to open a screen.
        assertEquals(OpenRequest(null, TickLinks.PHONE, null, null), OpenRequests.read(started))

        assertTrue(open("$mine://settings?show=phonecal").isFinishing)
        val calendars = shadowOf(app).nextStartedActivity
        assertEquals(Dest.SETTINGS, calendars.getStringExtra(Notices.EXTRA_SCREEN))
        assertEquals(TickLinks.PHONECAL, calendars.getStringExtra(OpenRequests.EXTRA_ARG))
        assertEquals(OpenRequest(null, Dest.SETTINGS, null, TickLinks.PHONECAL), OpenRequests.read(calendars))
    }

    @Test fun `a pairing link, a link of the other scheme and a strange one do nothing at all`() {
        for (uri in listOf("$mine://pair?code=abc&base=https%3A%2F%2Ftick.example.com", "$other://settings", "$mine://delete", "https://tick.example.com/")) {
            assertTrue(uri, open(uri).isFinishing)
            assertNull("$uri starts nothing", shadowOf(app).nextStartedActivity)
        }
        val bare = Robolectric.buildActivity(LinkActivity::class.java, Intent().setClass(app, LinkActivity::class.java)).create().get()
        assertTrue(bare.isFinishing)
        assertNull(shadowOf(app).nextStartedActivity)
    }

    @Test fun `a sync link shows nothing - nobody logged in asks the server nothing either`() {
        assertTrue(open("$mine://sync?task=a&since=2026-12-01T10%3A00%3A00.000Z").isFinishing)
        assertNull("the browser stays where it is", shadowOf(app).nextStartedActivity)
    }

    // ---------- the request in the app ----------

    @Test fun `the block of Settings a link names travels with the request, and is taken out of the intent`() {
        val tap = Intent().putExtra(Notices.EXTRA_SCREEN, Dest.SETTINGS).putExtra(OpenRequests.EXTRA_ARG, TickLinks.PHONECAL)
        assertEquals("tick.open.arg", OpenRequests.EXTRA_ARG)
        OpenRequests.accept(tap)
        assertEquals(OpenRequest(null, Dest.SETTINGS, null, TickLinks.PHONECAL), OpenRequests.request.value)
        assertFalse(tap.hasExtra(OpenRequests.EXTRA_ARG) || tap.hasExtra(Notices.EXTRA_SCREEN))
        // An argument without its screen means nothing.
        assertNull(OpenRequests.read(Intent().putExtra(OpenRequests.EXTRA_ARG, TickLinks.PHONECAL)))
        assertEquals(OpenRequest(null, Dest.SETTINGS, null, null), OpenRequests.read(Intent().putExtra(Notices.EXTRA_SCREEN, Dest.SETTINGS).putExtra(OpenRequests.EXTRA_ARG, " ")))
    }

    @Test fun `in the app the link opens what the phone must allow, or Settings at the calendars`() {
        val sample = SampleTick("en")
        val today = Screen.Destination(Dest.TODAY)
        val stack = BackStack(today)
        appStage(sample, "en", content = { Shell(sample.features, stack) }) {
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_SCREEN, TickLinks.PHONE))
            settle()
            assertEquals("the screen exists in this app: ${all()}", Screen.Destination(TickLinks.PHONE), stack.current)
            assertNull("answered", OpenRequests.request.value)
            back()
            assertEquals(today, stack.current)
            // This Tick has no calendars to link: Settings has no such setting and steps back by itself.
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_SCREEN, Dest.SETTINGS).putExtra(OpenRequests.EXTRA_ARG, TickLinks.PHONECAL))
            settle()
            assertEquals(today, stack.current)
            sample.features.setServerConfig(ServerConfig(flags = mapOf(PhoneCalFeature.SERVER_FLAG to true)))
            settle()
            OpenRequests.accept(Intent().putExtra(Notices.EXTRA_SCREEN, Dest.SETTINGS).putExtra(OpenRequests.EXTRA_ARG, TickLinks.PHONECAL))
            settle()
            assertEquals(Screen.Destination(Dest.SETTINGS, TickLinks.PHONECAL), stack.current)
            val text = RuntimeEnvironment.getApplication().getString(R.string.nat_phonecal_button)
            // Settings scrolls there once its blocks are drawn: on a busy machine that is not within one [settle].
            until("Settings at the calendars") { inView(text) }
        }
    }
}
