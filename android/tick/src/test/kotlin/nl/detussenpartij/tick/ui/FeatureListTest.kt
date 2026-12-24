package nl.detussenpartij.tick.ui

import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.NavPlace
import nl.detussenpartij.tick.feature.today.TodayFeature
import org.junit.Assert.assertEquals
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

    @Test fun `screen ids are unique across features`() {
        val ids = FeatureRegistry.destinations(FeatureList.all).map { it.id }
        assertEquals(ids.distinct(), ids)
    }

    @Test fun `a feature the user switched off contributes no screen`() {
        val r = registry(off = setOf(TodayFeature.id))
        assertEquals(emptyList<String>(), r.destinations(NavPlace.BottomBar).map { it.id })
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
