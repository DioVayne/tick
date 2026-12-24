package nl.detussenpartij.tick.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * `:core` is what features and the shell build on, so it never looks up at them: no file under core/src/main may
 * mention a feature package (`nl.detussenpartij.tick.feature.`) or the shell (`nl.detussenpartij.tick.ui.`).
 */
class LayeringTest {
    @Test fun `core does not depend on features or the shell`() {
        val main = File("src/main") // Gradle runs unit tests in the module's folder
        assertTrue("run from android/core: ${main.absolutePath}", main.isDirectory)
        val sources = main.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") }.toList()
        assertTrue("no sources found under ${main.absolutePath}", sources.isNotEmpty())
        val forbidden = Regex("""nl\.detussenpartij\.tick\.(feature|ui)\.""")
        val offenders = sources.flatMap { file ->
            file.readLines().mapIndexedNotNull { i, line ->
                // KDoc may point at where things live; code may not.
                val code = line.trimStart()
                if (forbidden.containsMatchIn(line) && !code.startsWith("*") && !code.startsWith("//")) "${file.relativeTo(main)}:${i + 1}: ${line.trim()}" else null
            }
        }
        assertEquals("core must not import a feature or the shell", emptyList<String>(), offenders)
    }
}
