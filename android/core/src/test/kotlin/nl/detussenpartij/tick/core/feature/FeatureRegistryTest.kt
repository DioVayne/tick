package nl.detussenpartij.tick.core.feature

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

class FeatureRegistryTest {
    /** A feature that records its background work. */
    private class Fake(
        override val id: String,
        override val userSwitchable: Boolean = true,
        private val needs: (FeatureContext) -> Boolean = { true },
        private val handles: String? = null,
        private val screens: List<Destination> = emptyList(),
    ) : Feature {
        val log = mutableListOf<String>()
        override fun available(ctx: FeatureContext) = needs(ctx)
        override fun destinations() = screens
        override fun start(ctx: FeatureContext) { log += "start" }
        override fun stop() { log += "stop" }
        override fun onNotification(event: NotificationEvent): Boolean {
            log += "event ${event.kind}"
            return event.kind == handles
        }

        override fun onLanguageChanged() {
            log += "language"
            if (id == "broken") throw IllegalStateException("cannot")
        }
    }

    private fun ids(r: FeatureRegistry) = r.enabled().map { it.id }

    @Test fun `everything is on by default, in list order`() {
        val r = FeatureRegistry(listOf(Fake("tasks"), Fake("today"), Fake("widget")), BuildFlags(), MemoryUserSwitches())
        assertEquals(listOf("tasks", "today", "widget"), ids(r))
        assertTrue(r.isEnabled("today"))
        assertFalse(r.isEnabled("unknown"))
    }

    @Test fun `layer 1, the build - a feature left out of the build is off, whatever the user wants`() {
        val users = MemoryUserSwitches()
        val r = FeatureRegistry(listOf(Fake("tasks"), Fake("voice")), BuildFlags(compiledOut = setOf("voice")), users)
        assertEquals(listOf("tasks"), ids(r))
        users.set("voice", true)
        assertEquals(listOf("tasks"), ids(r))
        assertEquals(listOf("tasks"), r.switchable().map { it.id })
    }

    @Test fun `layer 1, the build - a feature can refuse the Play build itself`() {
        val features = listOf(Fake("tasks"), Fake("road", needs = { !it.build.playStore }))
        assertEquals(listOf("tasks", "road"), ids(FeatureRegistry(features, BuildFlags(playStore = false), MemoryUserSwitches())))
        assertEquals(listOf("tasks"), ids(FeatureRegistry(features, BuildFlags(playStore = true), MemoryUserSwitches())))
    }

    @Test fun `layer 2, the server - test features and flags, and nothing before the server answered`() {
        val features = listOf(
            Fake("tasks"),
            Fake("placecheck", needs = { it.server.testFeature("placecheck") }),
            Fake("voice", needs = { it.server.flag("voiceTasks") }),
        )
        val r = FeatureRegistry(features, BuildFlags(), MemoryUserSwitches())
        assertEquals(listOf("tasks"), ids(r))

        r.setServerConfig(ServerConfig(testFeatures = setOf("placecheck"), flags = mapOf("voiceTasks" to false)))
        assertEquals(listOf("tasks", "placecheck"), ids(r))

        r.setServerConfig(ServerConfig(testFeatures = setOf("placecheck", "other"), flags = mapOf("voiceTasks" to true)))
        assertEquals(listOf("tasks", "placecheck", "voice"), ids(r))

        r.setServerConfig(ServerConfig.NONE)
        assertEquals(listOf("tasks"), ids(r))
    }

    @Test fun `layer 3, the user - a switch turns a feature off and on again`() {
        val users = MemoryUserSwitches(off = setOf("widget"))
        val r = FeatureRegistry(listOf(Fake("tasks"), Fake("today"), Fake("widget")), BuildFlags(), users)
        assertEquals(listOf("tasks", "today"), ids(r))
        users.set("today", false)
        assertEquals(listOf("tasks"), ids(r))
        users.set("widget", true)
        users.set("today", true)
        assertEquals(listOf("tasks", "today", "widget"), ids(r))
    }

    @Test fun `layer 3, the user - a feature without a switch ignores it`() {
        val users = MemoryUserSwitches(off = setOf("tasks", "today"))
        val r = FeatureRegistry(listOf(Fake("tasks", userSwitchable = false), Fake("today")), BuildFlags(), users)
        assertEquals(listOf("tasks"), ids(r))
        assertEquals(listOf("today"), r.switchable().map { it.id })
    }

    @Test fun `all three layers must agree`() {
        val users = MemoryUserSwitches()
        val voice = Fake("voice", needs = { !it.build.playStore && it.server.flag("voiceTasks") })
        val on = ServerConfig(flags = mapOf("voiceTasks" to true))

        assertEquals(emptyList<String>(), ids(FeatureRegistry(listOf(voice), BuildFlags(playStore = true), users, on)))
        assertEquals(emptyList<String>(), ids(FeatureRegistry(listOf(voice), BuildFlags(), users, ServerConfig.NONE)))
        assertEquals(emptyList<String>(), ids(FeatureRegistry(listOf(voice), BuildFlags(), MemoryUserSwitches(off = setOf("voice")), on)))
        assertEquals(listOf("voice"), ids(FeatureRegistry(listOf(voice), BuildFlags(), users, on)))
    }

    @Test fun `the user only gets switches for features that exist here`() {
        val features = listOf(
            Fake("tasks", userSwitchable = false),
            Fake("today"),
            Fake("voice", needs = { it.server.flag("voiceTasks") }),
            Fake("road"),
        )
        val r = FeatureRegistry(features, BuildFlags(compiledOut = setOf("road")), MemoryUserSwitches(off = setOf("today")))
        assertEquals(listOf("today"), r.switchable().map { it.id })
        r.setServerConfig(ServerConfig(flags = mapOf("voiceTasks" to true)))
        assertEquals(listOf("today", "voice"), r.switchable().map { it.id })
    }

    @Test fun `the flow gives a new list when a switch changes`() {
        val users = MemoryUserSwitches()
        val r = FeatureRegistry(listOf(Fake("tasks"), Fake("voice", needs = { it.server.flag("voiceTasks") })), BuildFlags(), users)
        val flow = r.enabledFlow
        assertEquals(listOf("tasks"), flow.value.map { it.id })
        r.setServerConfig(ServerConfig(flags = mapOf("voiceTasks" to true)))
        assertEquals(listOf("tasks", "voice"), flow.value.map { it.id })
        users.set("tasks", false)
        assertEquals(listOf("voice"), flow.value.map { it.id })
        assertTrue(r.context.server.flag("voiceTasks"))
    }

    @Test fun `background work starts only after startBackground, and follows the switches`() {
        val users = MemoryUserSwitches(off = setOf("widget"))
        val tasks = Fake("tasks")
        val widget = Fake("widget")
        val voice = Fake("voice", needs = { it.server.flag("voiceTasks") })
        val r = FeatureRegistry(listOf(tasks, widget, voice), BuildFlags(), users)
        assertEquals(emptyList<String>(), tasks.log)

        r.startBackground()
        assertEquals(listOf("start"), tasks.log)
        assertEquals("off: what an earlier start of the app left goes", listOf("stop"), widget.log)
        assertEquals(emptyList<String>(), voice.log)
        widget.log.clear()

        users.set("widget", true)
        r.setServerConfig(ServerConfig(flags = mapOf("voiceTasks" to true)))
        assertEquals(listOf("start"), widget.log)
        assertEquals(listOf("start"), voice.log)

        users.set("widget", false)
        r.setServerConfig(ServerConfig.NONE)
        users.set("widget", false) // no change, no second stop
        r.startBackground() // no second start
        assertEquals(listOf("start", "stop"), widget.log)
        assertEquals(listOf("start", "stop"), voice.log)
        assertEquals(listOf("start"), tasks.log)
    }

    /** On a busy phone the first screen asks for the background work before the switches are read; it asks on the main thread. */
    @Test fun `the background work waits for the switches, and who asks for it does not read them`() {
        val tasks = Fake("tasks")
        val places = Fake("places")
        val readers = CopyOnWriteArrayList<Thread>()
        val users = object : UserSwitches by MemoryUserSwitches(off = setOf("places")) {
            @Volatile override var ready = false

            override fun isOn(featureId: String): Boolean {
                readers += Thread.currentThread()
                ready = true
                return featureId != "places"
            }
        }
        val r = FeatureRegistry(listOf(tasks, places), BuildFlags(), users)
        r.startBackground()
        assertEquals("nothing is read", emptyList<Thread>(), readers)
        assertEquals("and nothing starts", emptyList<String>(), tasks.log + places.log)

        thread { r.load() }.join()
        assertEquals(listOf("start"), tasks.log)
        assertEquals(listOf("stop"), places.log)
        assertTrue("on the thread that reads", Thread.currentThread() !in readers)
        r.load()
        r.startBackground()
        assertEquals("once", listOf("start"), tasks.log)
    }

    /** Android brought the app back on Settings and Reminders was switched off there before any background work ran. */
    @Test fun `a feature that was switched off before the work started is stopped once when it starts`() {
        val reminders = Fake("reminders")
        val places = Fake("places")
        val news = Fake("news", userSwitchable = false)
        val voice = Fake("voice")
        val chat = Fake("chat", needs = { it.server.flag("chat") })
        val users = MemoryUserSwitches(off = setOf("places", "news", "voice"))
        val r = FeatureRegistry(listOf(reminders, places, news, voice, chat), BuildFlags(compiledOut = setOf("voice")), users)
        users.set("reminders", false)
        assertEquals("nothing runs before the first screen", emptyList<String>(), reminders.log + places.log)

        r.startBackground()
        assertEquals(listOf("stop"), reminders.log)
        assertEquals("also when it was off all along", listOf("stop"), places.log)
        assertEquals("a feature without a switch cannot be off", listOf("start"), news.log)
        assertEquals("not in this build: nothing to stop", emptyList<String>(), voice.log)
        assertEquals("the server did not answer yet: that is not off", emptyList<String>(), chat.log)

        // The next screen that is drawn, and an answer of the server, stop nothing again.
        r.startBackground()
        r.setServerConfig(ServerConfig(flags = mapOf("chat" to true)))
        assertEquals(listOf("stop"), reminders.log)
        assertEquals(listOf("start"), chat.log)
        users.set("reminders", true)
        assertEquals(listOf("stop", "start"), reminders.log)
    }

    @Test fun `a notification goes to enabled features until one handles it`() {
        val a = Fake("a", handles = "other")
        val b = Fake("b", handles = "push")
        val c = Fake("c", handles = "push")
        val off = Fake("off", handles = "push")
        val r = FeatureRegistry(listOf(off, a, b, c), BuildFlags(), MemoryUserSwitches(off = setOf("off")))
        assertTrue(r.dispatch(NotificationEvent("push", mapOf("task" to "1"))))
        assertEquals(listOf("event push"), a.log)
        assertEquals(listOf("event push"), b.log)
        assertEquals(emptyList<String>(), c.log)
        assertEquals(emptyList<String>(), off.log)
        assertFalse(r.dispatch(NotificationEvent("unknown")))
    }

    @Test fun `screens come from enabled features only, in order`() {
        fun screen(id: String, order: Int, place: NavPlace = NavPlace.BottomBar) = Destination(id = id, label = { id }, place = place, order = order, content = {})
        val users = MemoryUserSwitches()
        val r = FeatureRegistry(
            listOf(
                Fake("calendar", screens = listOf(screen("calendar", 20))),
                Fake("today", screens = listOf(screen("today", 10), screen("today.help", 0, NavPlace.None))),
                Fake("more", screens = listOf(screen("more", 20))),
            ),
            BuildFlags(), users,
        )
        assertEquals(listOf("today", "calendar", "more"), r.destinations(NavPlace.BottomBar).map { it.id })
        assertEquals("today.help", r.destination("today.help")?.id)
        users.set("today", false)
        assertEquals(listOf("calendar", "more"), r.destinations(NavPlace.BottomBar).map { it.id })
        assertEquals(null, r.destination("today.help"))
    }

    /** An answer that turns no feature on or off can still change what a feature shows (a page only an administrator has). */
    @Test fun `what the server says is a flow of its own, also when no feature goes on or off`() {
        val r = FeatureRegistry(listOf(Fake("webpages")), BuildFlags(), MemoryUserSwitches())
        assertEquals(ServerConfig.NONE, r.serverFlow.value)
        val before = r.enabledFlow.value
        r.setServerConfig(ServerConfig(flags = mapOf("isAdmin" to true)))
        assertEquals(before, r.enabledFlow.value)
        assertTrue(r.serverFlow.value.flag("isAdmin"))
    }

    @Test fun `ids are unique and plain`() {
        assertThrows(IllegalArgumentException::class.java) { FeatureRegistry(listOf(Fake("today"), Fake("today")), BuildFlags(), MemoryUserSwitches()) }
        for (bad in listOf("", "Today", "to-day", "to.day", "1day")) {
            assertThrows(bad, IllegalArgumentException::class.java) { FeatureRegistry(listOf(Fake(bad)), BuildFlags(), MemoryUserSwitches()) }
        }
    }

    @Test fun `a change of language reaches every feature that is on, also after one that fails`() {
        val broken = Fake("broken")
        val widget = Fake("widget")
        val off = Fake("voice")
        val r = FeatureRegistry(listOf(broken, widget, off), BuildFlags(), MemoryUserSwitches(setOf("voice")))
        r.languageChanged()
        assertEquals(listOf("language"), broken.log)
        assertEquals(listOf("language"), widget.log)
        assertEquals("a feature that is off made nothing in the old language", emptyList<String>(), off.log)
    }

    /** What a feature of before the names wrote: it still is a feature, and says nothing about itself. */
    @Test fun `a feature that says nothing about itself has no name, line or block`() {
        val plain = object : Feature {
            override val id = "plain"
        }
        assertEquals(null, plain.name)
        assertEquals(null, plain.about)
        assertEquals(null, plain.needsLine)
        assertEquals(emptyList<SettingsSection>(), plain.settings(ServerConfig.NONE))
        assertTrue(plain.userSwitchable)
    }
}
