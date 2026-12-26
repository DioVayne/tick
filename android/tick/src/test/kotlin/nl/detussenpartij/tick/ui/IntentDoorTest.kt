package nl.detussenpartij.tick.ui

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Recomposer
import androidx.compose.ui.platform.compositionContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.android.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.taskedit.ComposerDrafts
import nl.detussenpartij.tick.feature.welcome.Welcome
import nl.detussenpartij.tick.feature.welcome.WelcomeStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/**
 * The launcher activity as any other app on the phone can start it: the real [NextActivity] in the real [TickApp],
 * logged in to a small Tick on this machine, with a second server beside it that stands for someone else's.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class IntentDoorTest {
    /** Answers every request with an empty Tick, one request per connection, and remembers what was asked. */
    private class Server {
        val asked = CopyOnWriteArrayList<String>()
        private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val base = "http://127.0.0.1:${socket.localPort}"
        private val worker = thread(isDaemon = true) {
            try {
                while (true) socket.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val line = input.readLine() ?: return@use
                    asked += line
                    while (!input.readLine().isNullOrEmpty()) Unit
                    val body = when {
                        "/api/hello" in line -> """{"app":"tick"}"""
                        "/config.js" in line -> "export default {\"timeZone\":\"Europe/Amsterdam\",\"userId\":\"u1\",\"userName\":\"Sam\"};\n"
                        "/api/config" in line -> "{}"
                        else -> "[]"
                    }
                    client.getOutputStream().apply {
                        write("HTTP/1.1 200 OK\r\nContent-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray())
                        flush()
                    }
                }
            } catch (_: SocketException) {
                // closed: the test is over
            }
        }

        fun stop() {
            socket.close()
            worker.join(2_000)
        }
    }

    private val own = Server()
    private val other = Server()
    private val app: TickApp get() = RuntimeEnvironment.getApplication() as TickApp
    private var controller: ActivityController<NextActivity>? = null
    private val frames = BroadcastFrameClock()
    private val scope = CoroutineScope(SupervisorJob() + Handler(Looper.getMainLooper()).asCoroutineDispatcher() + frames)

    @Before fun logIn() = runBlocking {
        newProcess()
        val result = app.data.repository.loginWithKey(own.base, "tick_test")
        assertTrue("$result", result is LoginResult.Ok)
        // The walk past the permissions after a login was done before.
        WelcomeStore(app).done(Welcome.mark(own.base, "u1"))
    }

    @After fun tearDown() {
        controller?.pause()?.stop()?.destroy()
        shadowOf(Looper.getMainLooper()).idle()
        scope.cancel()
        runBlocking { app.data.repository.logout(agreed = Int.MAX_VALUE) }
        OpenRequests.request.value?.let { OpenRequests.done(it) }
        OpenRequests.task.value?.let { OpenRequests.opened(it) }
        own.stop()
        other.stop()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
    }

    /**
     * The core of the app and the draft of the composer are there once per process, and all tests of a run share one:
     * what an earlier test typed and did not send would make the login ask about it first.
     */
    private fun newProcess() {
        ComposerDrafts.clear()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        app.onCreate()
    }

    private fun s(id: Int): String = app.getString(id)

    private fun intent(screen: String, arg: String?) =
        Intent(Intent.ACTION_MAIN).setClass(app, NextActivity::class.java).putExtra(Notices.EXTRA_SCREEN, screen).putExtra(OpenRequests.EXTRA_ARG, arg)

    /** The activity in a window that draws with a recomposer of this test: Compose's own draws nothing after the first test of a run (see [NextActivityTest]). */
    private fun start(intent: Intent): ActivityController<NextActivity> {
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val made = Robolectric.buildActivity(NextActivity::class.java, intent)
        made.get().window.decorView.compositionContext = recomposer
        controller = made
        return made.setup()
    }

    /** Everything on the screen once it came to rest: background work (the store, the servers) gets real time. */
    private fun screen(stage: AppStage, until: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 10_000
        while (true) {
            shadowOf(Looper.getMainLooper()).idle()
            stage.settle()
            val all = stage.all()
            if (until(all) || System.currentTimeMillis() > end) return all
            Thread.sleep(20)
        }
    }

    private fun assertNoLogin(all: List<String>) {
        assertTrue("the app is there: $all", s(R.string.ui_new_task) in all)
        assertFalse("no login screen: $all", s(R.string.login_password) in all || s(R.string.login_email) in all || s(R.string.nat_use_key) in all)
        assertEquals("nothing went to the other server", emptyList<String>(), other.asked)
        assertTrue(app.data.repository.account.value.let { it is AccountState.LoggedIn && it.base == own.base })
    }

    @Test fun `another app cannot open the login screen at its own address, not with a start and not while the app is open`() {
        val start = start(intent(Dest.LOGIN, other.base))
        val stage = AppStage(start, frames)
        assertNoLogin(screen(stage) { s(R.string.set_title) in it })

        start.newIntent(intent(Dest.LOGIN, other.base))
        // A good request after it shows that the app had the time to answer both.
        start.newIntent(intent(TickLinks.PHONE, null))
        val phone = s(R.string.nat_phone_perms_title)
        val all = screen(stage) { phone in it }
        assertTrue("What the phone must allow opens: $all", phone in all)
        assertNoLogin(all)
    }
}
