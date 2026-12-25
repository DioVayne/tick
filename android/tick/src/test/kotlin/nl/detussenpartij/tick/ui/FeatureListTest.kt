package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.feature.calendar.CalendarFeature
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.feature.today.TodayFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The app's own list of features, wired into the registry. */
class FeatureListTest {
    private fun registry(playStore: Boolean = false, off: Set<String> = emptySet()) =
        FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), MemoryUserSwitches(off))

    @Test fun `the list is a valid registry and the start screen exists`() {
        val r = registry()
        assertTrue(r.isEnabled(TodayFeature.id))
        assertEquals(FeatureList.START, r.destination(FeatureList.START)?.id)
        assertTrue(FeatureList.START in r.destinations(NavPlace.BottomBar).map { it.id })
    }

    @Test fun `every screen the shell opens by its id exists`() {
        val r = registry()
        for (id in listOf(Dest.LOGIN, Dest.TODAY, Dest.TASKS, Dest.ADD, Dest.TASK, Dest.SETTINGS)) assertNotNull(id, r.destination(id))
        assertTrue("an open task is drawn over the screen below", r.destination(Dest.TASK)!!.overlay)
        assertTrue("the sheet for a new task is drawn over the screen below", r.destination(Dest.ADD)!!.overlay)
        assertFalse(r.destination(Dest.TASKS)!!.overlay)
    }

    @Test fun `screen ids are unique across features`() {
        val ids = FeatureRegistry.destinations(FeatureList.all).map { it.id }
        assertEquals(ids.distinct(), ids)
    }

    @Test fun `a feature the user switched off contributes no screen`() {
        val r = registry(off = setOf(TodayFeature.id))
        assertNull(r.destination(Dest.TODAY))
        assertEquals("the tasks are still there to start on", Dest.TASKS, r.destinations(NavPlace.BottomBar).first().id)
        assertFalse(Dest.TODAY in r.destinations(NavPlace.BottomBar).map { it.id })
    }

    /** The bar of the web app (public/bottombar.js): the slot, Calendar, "+", Tidy up, More. */
    @Test fun `the Calendar and Tidy up are in the bar, each with its own switch`() {
        val r = registry()
        assertEquals(listOf(Dest.TODAY, Dest.TASKS, CalendarFeature.DEST, ManagerFeature.DEST), r.destinations(NavPlace.BottomBar).map { it.id })
        assertTrue(listOf(CalendarFeature.id, ManagerFeature.id).all { id -> id in r.switchable().map { it.id } })
        // The round of Tidy up covers the app: no bar while it runs.
        val round = r.destination(ManagerFeature.ROUND)!!
        assertTrue(round.overlay && round.covers)
        assertNotNull("the number of old tasks on the entry", r.destination(ManagerFeature.DEST)!!.mark)
        val off = registry(off = setOf(CalendarFeature.id, ManagerFeature.id))
        assertEquals(listOf(Dest.TODAY, Dest.TASKS), off.destinations(NavPlace.BottomBar).map { it.id })
        assertNull(off.destination(ManagerFeature.ROUND))
    }

    /** `openManager`: "uitgezet in de instellingen: de gewone lijst blijft" (`tickmanager` in /config.js). */
    @Test fun `Tidy up follows the Tickmanager setting of the web app, the Calendar is always there`() {
        val r = registry()
        r.setServerConfig(ServerConfig(flags = mapOf("tickmanager" to false, "calendarFeeds" to false)))
        assertFalse(r.isEnabled(ManagerFeature.id))
        assertTrue("without linked calendars it shows the tasks", r.isEnabled(CalendarFeature.id))
        r.setServerConfig(ServerConfig(flags = mapOf("tickmanager" to true)))
        assertTrue(r.isEnabled(ManagerFeature.id))
        // A server that does not say: on, as the web app's default.
        r.setServerConfig(ServerConfig.NONE)
        assertTrue(r.isEnabled(ManagerFeature.id))
    }

    @Test fun `only what the app can do without has a switch`() {
        val switchable = registry().switchable().map { it.id }
        assertTrue("Today can be switched off", TodayFeature.id in switchable)
        assertEquals("the parts the app cannot do without have no switch", emptyList<String>(), switchable.filter { it in setOf("account", "tasks", "detail", "settings") })
        // Switching the others "off" in the stored switches changes nothing: logging in, the tasks and Settings stay.
        val r = registry(off = setOf("account", "tasks", "detail", "settings"))
        for (id in listOf(Dest.LOGIN, Dest.TASKS, Dest.ADD, Dest.TASK, Dest.SETTINGS)) assertNotNull(id, r.destination(id))
    }

    @Test fun `the Play build leaves out what Play does not allow`() {
        assertEquals(FeatureList.PLAY_LEAVES_OUT, FeatureList.buildFlags(playStore = true).compiledOut)
        assertEquals(emptySet<String>(), FeatureList.buildFlags(playStore = false).compiledOut)
        assertTrue(registry(playStore = true).isEnabled(TodayFeature.id))
    }

    @Test fun `every feature lives in its own package, named after its id, and is in the list`() {
        val root = File("src/main/kotlin/nl/detussenpartij/tick/feature")
        assertTrue("run from android/tick: ${root.absolutePath}", root.isDirectory)
        val packages = root.listFiles { f -> f.isDirectory }!!.map { it.name }.sorted()
        assertEquals("feature/<id>/ folders and FeatureList.all must match", packages, FeatureList.all.map { it.id }.sorted())
        for (f in FeatureList.all) assertEquals("nl.detussenpartij.tick.feature.${f.id}", f.javaClass.packageName)
    }

    @Test fun `a feature does not import another feature or the shell`() {
        val root = File("src/main/kotlin/nl/detussenpartij/tick/feature")
        val offenders = root.walkTopDown().filter { it.isFile && it.extension == "kt" }.flatMap { file ->
            val own = file.relativeTo(root).invariantSeparatorsPath.substringBefore('/')
            file.readLines().mapIndexedNotNull { i, line ->
                val m = Regex("""^import nl\.detussenpartij\.tick\.(ui\.|feature\.(\w+))""").find(line)
                if (m != null && m.groupValues[2] != own) "${file.relativeTo(root)}:${i + 1}: ${line.trim()}" else null
            }
        }.toList()
        assertEquals("what features share belongs in :core", emptyList<String>(), offenders)
    }
}
