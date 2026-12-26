package nl.detussenpartij.tick.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.core.app.ActivityOptionsCompat
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.places.PlaceMapRequest
import nl.detussenpartij.tick.core.web.PublicEnd
import nl.detussenpartij.tick.core.web.PublicWebPage
import nl.detussenpartij.tick.core.web.WebAddress
import nl.detussenpartij.tick.core.web.WebHost
import nl.detussenpartij.tick.feature.webpages.WebMapScreen
import nl.detussenpartij.tick.feature.webpages.WebPageTexts
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowToast
import org.robolectric.shadows.ShadowWebView
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** The WebView of a phone where it is switched off, or being replaced by the store: making one fails. */
@Implements(WebView::class)
class SwitchedOffWebView : ShadowWebView() {
    @RealObject private lateinit var real: WebView

    @Implementation
    @Suppress("FunctionName", "unused")
    fun __constructor__(context: Context) {
        if (gone) throw RuntimeException("Failed to load WebView provider: No WebView installed")
        Shadow.invokeConstructor(WebView::class.java, real, ClassParameter.from(Context::class.java, context))
    }

    companion object {
        var gone = false
    }
}

/** What WebView itself makes of the answer of a file chooser: a JVM test has no WebView to ask. */
@Implements(WebChromeClient.FileChooserParams::class)
class ChosenFiles {
    companion object {
        @JvmStatic
        @Implementation
        fun parseResult(resultCode: Int, data: Intent?): Array<Uri>? = data?.data?.takeIf { resultCode == Activity.RESULT_OK }?.let { arrayOf(it) }
    }
}

/**
 * A page of the Tick inside the app when the phone does not play along: there is no WebView to show it in, or the
 * page that asked for a file is another one by the time the file is chosen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], shadows = [SwitchedOffWebView::class, ChosenFiles::class])
class WebPageTroubleTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private val link = "/app-login/" + "a".repeat(43)
    private fun tick() = SampleTick("en", kind = Account.KIND_APP, wrap = { inner ->
        HttpTransport { request -> if (request.url.endsWith("/api/app/weblogin")) HttpResponse(201, """{"link":"$link"}""") else inner.send(request) }
    })

    /** Is a page host counted as open? Then the mark that there is something to wipe stays after a wipe. */
    private fun counted(): Boolean {
        val app = RuntimeEnvironment.getApplication()
        val prefs = app.getSharedPreferences(WebHost.PREFS, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(WebHost.USED, true).commit()
        WebHost.wipe(app) { }
        return prefs.getBoolean(WebHost.USED, false)
    }

    @After fun restore() {
        SwitchedOffWebView.gone = false
    }

    @Test fun `without a WebView a page says it could not be opened, and works once there is one`() {
        SwitchedOffWebView.gone = true
        var closed = false
        appStage(tick(), content = { WebMapScreen(PlaceMapRequest(null, exit = false, others = emptyList())) { closed = true } }) {
            assertTrue(all().toString(), has(s(R.string.nat_web_failed)))
            assertNull(view(WebView::class.java))
            assertFalse("no page host is open", counted())
            click(s(R.string.render_retry))
            assertTrue("still none: ${all()}", has(s(R.string.nat_web_failed)))
            // The store is done with it.
            SwitchedOffWebView.gone = false
            click(s(R.string.render_retry))
            assertFalse(all().toString(), has(s(R.string.nat_web_failed)))
            assertEquals(SampleTick.BASE + link, shadowOf(checkNotNull(view(WebView::class.java))).lastLoadedUrl)
            assertTrue("now one is", counted())
            back()
            assertTrue(closed)
        }
        assertFalse("and it is closed again", counted())
    }

    @Test fun `making an account without a WebView says so too, and the login is one step back`() {
        SwitchedOffWebView.gone = true
        var end: PublicEnd? = null
        appStage(tick(), content = { PublicWebPage(SampleTick.BASE, WebAddress.SIGNUP_PATH, "Account", WebPageTexts, { end = it }) }) {
            assertTrue(all().toString(), has(s(R.string.nat_web_failed)))
            SwitchedOffWebView.gone = false
            click(s(R.string.render_retry))
            assertFalse(all().toString(), has(s(R.string.nat_web_failed)))
            assertNotNull(shadowOf(checkNotNull(view(WebView::class.java))).lastLoadedUrl)
            back()
        }
        assertEquals(PublicEnd.Closed, end)
        assertFalse(counted())
    }

    // ---------- a file the page asked for ----------

    private class Files : ActivityResultRegistry(), ActivityResultRegistryOwner {
        var asked = 0
        override val activityResultRegistry: ActivityResultRegistry get() = this
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
            asked = requestCode
        }

        fun choose(file: String?) = dispatchResult(asked, if (file == null) Activity.RESULT_CANCELED else Activity.RESULT_OK, file?.let { Intent().setData(Uri.parse(it)) })
    }

    private class Answer : ValueCallback<Array<Uri>> {
        val got = ArrayList<List<String>?>()
        override fun onReceiveValue(value: Array<Uri>?) {
            got += value?.map { it.toString() }
        }
    }

    private object Params : WebChromeClient.FileChooserParams() {
        override fun getMode() = MODE_OPEN
        override fun getAcceptTypes() = arrayOf("application/json")
        override fun isCaptureEnabled() = false
        override fun getTitle(): CharSequence? = null
        override fun getFilenameHint(): String? = null
        override fun createIntent() = Intent(Intent.ACTION_GET_CONTENT)
    }

    /** The map as any page that asks for a file; [turn] makes the screen again, as a rotation does. */
    private fun asking(act: AppStage.(files: Files, answer: Answer, turn: () -> Unit) -> Unit) {
        ShadowToast.reset()
        val files = Files()
        var shown by mutableStateOf(true)
        appStage(tick(), content = {
            val holder = rememberSaveableStateHolder()
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides files) {
                if (shown) holder.SaveableStateProvider("page") { WebMapScreen(PlaceMapRequest(null, exit = false, others = emptyList())) { } }
            }
        }) {
            val answer = Answer()
            val web = checkNotNull(view(WebView::class.java))
            assertTrue(checkNotNull(shadowOf(web).webChromeClient).onShowFileChooser(web, answer, Params))
            act(files, answer) {
                shown = false
                settle()
                shown = true
                settle()
            }
        }
    }

    @Test fun `the page gets the file that was chosen, or hears that none was`() {
        asking { files, answer, _ ->
            files.choose("content://files/backup.json")
            assertEquals(listOf(listOf("content://files/backup.json")), answer.got)
            assertEquals(0, ShadowToast.shownToastCount())
        }
        asking { files, answer, _ ->
            files.choose(null)
            assertEquals(listOf<List<String>?>(null), answer.got)
            assertEquals(0, ShadowToast.shownToastCount())
        }
    }

    @Test fun `a file for a page that is gone does not vanish without a word`() {
        asking { files, answer, turn ->
            turn()
            assertEquals("the page that asked is told that nothing comes", listOf<List<String>?>(null), answer.got)
            files.choose("content://files/backup.json")
            settle()
            assertEquals("The page was opened again while you were choosing. Choose the file once more.", ShadowToast.getTextOfLatestToast())
            assertEquals("the old page hears nothing twice", 1, answer.got.size)
        }
        // Nothing chosen: nothing to say either.
        asking { files, _, turn ->
            turn()
            files.choose(null)
            settle()
            assertEquals(0, ShadowToast.shownToastCount())
        }
    }
}
