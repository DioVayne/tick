package nl.detussenpartij.tick.ui

import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.SoftwareKeyboardController
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.design.ThemeMode
import nl.detussenpartij.tick.core.design.TickPalette
import nl.detussenpartij.tick.core.design.TickPalettes
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.lists.ListPickerSheet
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.core.web.WebPage
import nl.detussenpartij.tick.core.web.WebPageFrame
import nl.detussenpartij.tick.core.web.WebPhase
import nl.detussenpartij.tick.feature.places.PlaceChooser
import nl.detussenpartij.tick.feature.webpages.WebPageTexts
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What only showed with a real page on Android: the room a page of the Tick gets inside the app. A page host paints
 * outside its own room until the page is there, gives a page no window height without layout parameters, and leaves a
 * keyboard that was open where it was. A test on the JVM has no real page host, so these hold what the app does about it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class WebPageHostTest {
    private class Keyboard : SoftwareKeyboardController {
        var hidden = 0
        var shown = 0
        override fun show() { shown++ }
        override fun hide() { hidden++ }
    }

    /** The top bar around a page that paints [far] pixels outside its room. */
    private fun closeButton(far: Float): IntArray {
        var pixels = IntArray(0)
        appStage(SampleTick("en"), content = {
            WebPageFrame("Page", WebPageTexts, WebPhase.SHOWN, onBack = {}, onClose = {}, onRetry = {}, onLogin = {}) {
                Box(Modifier.fillMaxSize().drawBehind { drawRect(Color.Magenta, Offset(-far, -far), Size(size.width + 2 * far, size.height + 2 * far)) })
            }
        }) { pixels = pixels("Close") }
        return pixels
    }

    @Test fun `a page that paints outside its room does not paint over the app's top bar`() {
        assertArrayEquals(closeButton(far = 0f), closeButton(far = 2000f))
    }

    @Test fun `a page gets a room with a height, so what it measures by the window is right`() {
        val tick = SampleTick("en")
        appStage(tick, content = { WebPage("/?settings=data", "Page", WebPageTexts, onDone = {  }, onLogin = {}) }) {
            val params = checkNotNull(view(WebView::class.java)) { "no page host on the screen: ${all()}" }.layoutParams
            assertEquals("WRAP_CONTENT makes vh 0 in the page", ViewGroup.LayoutParams.MATCH_PARENT, params.height)
            assertEquals(ViewGroup.LayoutParams.MATCH_PARENT, params.width)
        }
    }

    @Test fun `opening a page puts away the keyboard of the screen below`() {
        val keyboard = Keyboard()
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) {
                WebPageFrame("Page", WebPageTexts, WebPhase.LOADING, onBack = {}, onClose = {}, onRetry = {}, onLogin = {}) {}
            }
        }) { assertTrue("the keyboard is asked to go", keyboard.hidden > 0) }
    }

    @Test fun `opening the place chooser puts away the keyboard of the new task`() {
        val keyboard = Keyboard()
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { PlaceChooser(null, null, {}, {}) }
        }) { assertTrue("the keyboard is asked to go", keyboard.hidden > 0) }
    }

    /** As the other pickers of the card, and as the web app, where the list of lists takes the focus. */
    @Test fun `choosing a list puts away the keyboard of the new task, and afterwards it is there again`() {
        val keyboard = Keyboard()
        val tick = SampleTick("en")
        val stack = BackStack(Screen.Destination(Dest.TASKS, TaskView.All.arg))
        appStage(tick, content = { CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { Shell(tick.features, stack) } }) {
            click("New task", last = true)
            type("New task", "Sort the shed")
            val before = keyboard.hidden
            click("In Inbox")
            assertTrue("the keyboard is asked to go", keyboard.hidden > before)
            val shown = keyboard.shown
            click("Home", menu = false)
            assertTrue(all().toString(), has("In Home"))
            assertTrue("and to come back for the title", keyboard.shown > shown)
        }
    }

    /** The phone was turned while the name of a new list was typed: that field keeps its keyboard. */
    @Test fun `the name of a new list keeps its keyboard`() {
        val keyboard = Keyboard()
        appStage(SampleTick("en"), content = {
            CompositionLocalProvider(LocalSoftwareKeyboardController provides keyboard) { ListPickerSheet(listOf("Inbox", "Home"), "Home", {}, {}, {}, naming = true) }
        }) { assertEquals(0, keyboard.hidden) }
    }

    @Test fun `a page gets the colour theme of the app`() {
        page(TickPalettes.Retro) { web, _, _ -> assertTrue("r.palette='retro'" in shadowOf(web).lastEvaluatedJavascript) }
        page { web, _, _ -> assertTrue("and loses it again", "delete r.palette" in shadowOf(web).lastEvaluatedJavascript) }
    }

    // ---------- the drawer of the app ----------

    @Test fun `a swipe over a page does not pull the drawer open`() {
        val drawer = DrawerState(DrawerValue.Closed)
        fun swipe(content: @Composable () -> Unit): Boolean {
            appStage(SampleTick("en"), content = { ModalNavigationDrawer({ ModalDrawerSheet(drawer) { Text("Menu") } }, drawerState = drawer, content = content) }) {
                val root = checkNotNull(view(ViewGroup::class.java))
                val y = place("Close").center.y
                fun touch(action: Int, x: Float, at: Long) = MotionEvent.obtain(0, at, action, x, y, 0).let { root.dispatchTouchEvent(it); it.recycle(); settle() }
                touch(MotionEvent.ACTION_DOWN, 100f, 0)
                for (i in 1..8) touch(MotionEvent.ACTION_MOVE, 100f + 25 * i, 16L * i)
                touch(MotionEvent.ACTION_UP, 300f, 144)
                rest(1000)
            }
            return drawer.isOpen || drawer.targetValue == DrawerValue.Open
        }
        assertFalse(swipe { WebPageFrame("Page", WebPageTexts, WebPhase.LOADING, onBack = {}, onClose = {}, onRetry = {}, onLogin = {}) { } })
        assertTrue("the same swipe does open it over a screen", swipe { Box(Modifier.fillMaxSize()) { Text("Close", Modifier.clickable { }) } })
    }

    // ---------- back while the page asks something ----------

    /** A page that is on the screen, with what the page answers when the app asks for an open question. */
    private fun page(palette: TickPalette = TickPalettes.Standard, act: AppStage.(web: WebView, answer: (Boolean) -> Unit, closed: () -> Boolean) -> Unit) {
        var closed = false
        val link = "/app-login/" + "a".repeat(43)
        val tick = SampleTick("en", kind = Account.KIND_APP, wrap = { inner ->
            HttpTransport { request -> if (request.url.endsWith("/api/app/weblogin")) HttpResponse(201, """{"link":"$link"}""") else inner.send(request) }
        })
        appStage(tick, content = {
            TickTheme(ThemeMode.Light, palette) { WebPage("/?settings=data", "Page", WebPageTexts, onDone = { closed = true }, onLogin = {}) }
        }) {
            val web = checkNotNull(view(WebView::class.java)) { "no page host on the screen: ${all()}" }
            assertEquals("the link was opened", SampleTick.BASE + link, shadowOf(web).lastLoadedUrl)
            shadowOf(web).webViewClient.onPageCommitVisible(web, SampleTick.BASE + "/?settings=data")
            settle()
            act(web, { yes -> shadowOf(web).lastEvaluatedJavascriptCallback.onReceiveValue(yes.toString()); settle() }, { closed })
        }
    }

    @Test fun `back closes the question the page has open, and only then the page`() = page { web, answer, closed ->
        back()
        assertTrue("the page is asked first", "dialog[open]" in shadowOf(web).lastEvaluatedJavascript)
        answer(true)
        assertFalse("the question closed, the page stays", closed())
        back()
        answer(false)
        assertTrue("nothing open any more: the page closes", closed())
    }

    @Test fun `a page that does not answer does not hold the back button`() = page { _, _, closed ->
        back()
        assertFalse(closed())
        back()
        assertTrue("the second time the page closes all the same", closed())
    }

    @Test fun `a page that stays silent closes by itself after a moment`() = page { _, _, closed ->
        back()
        assertFalse(closed())
        rest(1500)
        assertTrue(closed())
    }

    @Test fun `without a question back goes back inside the page first`() = page { web, answer, closed ->
        shadowOf(web).pushEntryToHistory(SampleTick.BASE + "/?settings=data")
        shadowOf(web).pushEntryToHistory(SampleTick.BASE + "/?settings=data#further")
        assertTrue(web.canGoBack())
        back()
        answer(false)
        assertEquals(1, shadowOf(web).goBackInvocations)
        assertFalse(closed())
    }
}
