package nl.detussenpartij.tick.logic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.lang.reflect.Modifier
import java.util.regex.Pattern

/**
 * Android reads regular expressions with another engine (ICU) than the JVM these tests run on, and refuses some
 * patterns the JVM takes. A pattern in a `val` of an `object` then stops that whole object on a phone, while every
 * unit test is green: a closing brace without a backslash in `Js` made the Calendar, a repeating task and the
 * new-task sheet stop the app.
 *
 * [refused] knows what Android refuses and the JVM takes. It was measured, not read from a manual: every text of up
 * to four characters from `a1{}[]()-&^$\|?*+.,:<=!pd# ` was given to both engines (Android 16), and the 41 178 the
 * JVM took and Android refused are all refused here, but for an empty `(?)`.
 */
class AndroidRegexTest {
    @Test fun `what Android refuses and the JVM takes is known`() {
        for (p in listOf("}", "a}", "\\{[0-9]+(,[0-9]*)?}", "{1}", "|{1}", "({2})", "[--]", "[+--]", "\\1", "(a)\\2", "x{2}}")) {
            Pattern.compile(p) // the JVM takes it: that is why a unit test does not see it
            assertNotNull(p, AndroidRegex.refused(p))
        }
        for (p in listOf(
            "a{2}", "a{2,}", "a{2,5}", "[}]", "[{}]", "\\}", "\\{[0-9]+(,[0-9]*)?\\}", "\\p{L}+", "[\\p{L}\\p{N}]", "(a)\\1", "[a\\-]", "#{1,3} x",
            "^(\\[[0-9a-f:.]+]|[a-z0-9._-]+)(?::([0-9]{1,5}))?$", "[a-z&&[^b]]", "[a[b]]", "\\Qa}b\\E", "(?<=a)b{2}", "(?:a|b){2}",
        )) assertNull(p, AndroidRegex.refused(p))
    }

    @Test fun `a closing brace on its own in a JavaScript pattern is written so that Android takes it`() {
        val re = Js.regex("^a}b{2}[}]$")
        assertNull(re.pattern, AndroidRegex.refused(re.pattern))
        assertTrue(re.containsMatchIn("a}bb}"))
        assertEquals("x}", Js.regex("x}").find("ax}b")?.value)
    }

    /** Every pattern the objects of this module hold once they are made: also those put together from parts. */
    @Test fun `no pattern this module makes is one Android refuses`() {
        val found = AndroidRegex.heldBy(Js::class.java)
        // Those of the two ports that read JavaScript's own patterns are among them.
        val holders = found.groupingBy { it.first.substringAfterLast('.').substringBefore('$') }.eachCount()
        assertTrue("found: $holders", (holders["QuickDate"] ?: 0) >= 10 && (holders["Markdown"] ?: 0) >= 4)
        assertEquals(emptyList<String>(), found.mapNotNull { (where, p) -> AndroidRegex.refused(p)?.let { "$where: $p ($it)" } })
    }

    /** Every pattern written out in the code of the three modules of the app, the copied Java classes included. */
    @Test fun `no pattern written in the code of the app is one Android refuses`() {
        val found = listOf("../logic/src/main", "../core/src/main", "../tick/src/main").flatMap { AndroidRegex.writtenIn(File(it)) }
        assertTrue("found only ${found.size} patterns", found.size > 40)
        assertEquals(emptyList<String>(), found.mapNotNull { (where, p) -> AndroidRegex.refused(p)?.let { "$where: $p ($it)" } })
    }

    @Test fun `the patterns written in the code are found`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "regex-scan-" + System.nanoTime()).apply { mkdirs() }
        try {
            File(dir, "A.kt").writeText(
                "val a = Regex(\"\"\"\\{[0-9]+(,[0-9]*)?}\"\"\")\nval b = Regex(\"^\\\\d{2}\\\"x$\")\nval c = \"a\".split(\",\")\nval d = Regex(\"[a-z]+\", RegexOption.IGNORE_CASE)\n",
            )
            File(dir, "B.java").writeText("class B { String f(String s) { return s.replaceAll(\"\\\\s+\", \" \").matches(\"#[0-9a-f]{6}\") ? Pattern.compile(\"a}\").pattern() : s.split(\"\\\\.\")[0]; } }\n")
            assertEquals(
                listOf("\\{[0-9]+(,[0-9]*)?}", "^\\d{2}\"x$", "[a-z]+", "\\s+", "#[0-9a-f]{6}", "a}", "\\."),
                AndroidRegex.writtenIn(dir).map { it.second },
            )
        } finally {
            dir.deleteRecursively()
        }
    }
}

/** What Android's regular expressions refuse where the JVM's do not, and where the app's patterns are. */
internal object AndroidRegex {
    /**
     * Why Android refuses [pattern] although the JVM takes it, or null. Rather once too often than once too few: a
     * pattern this refuses is written with a backslash more and means the same on both.
     */
    fun refused(pattern: String): String? {
        var i = 0
        var groups = 0
        var depth = 0 // how deep in a character class
        var classFrom = -1
        var repeatable = false // does something stand before this place that a count can repeat
        val references = ArrayList<Int>()
        while (i < pattern.length) {
            val c = pattern[i]
            if (c == '\\') {
                val e = pattern.getOrNull(i + 1) ?: return null
                when {
                    // A name in braces belongs to its backslash: \p{L}, \x{1F600}, \N{...}.
                    e in "pPxN" && pattern.getOrNull(i + 2) == '{' -> i = (pattern.indexOf('}', i).takeIf { it >= 0 } ?: return null) + 1
                    e == 'Q' -> i = pattern.indexOf("\\E", i + 2).let { if (it < 0) pattern.length else it + 2 }
                    else -> {
                        if (depth == 0 && e in '1'..'9') references += e - '0'
                        i += 2
                    }
                }
                repeatable = true
                continue
            }
            if (depth > 0) {
                when {
                    c == '[' -> depth++
                    c == ']' && i > classFrom -> depth--
                    c == '-' && pattern.getOrNull(i + 1) == '-' -> return "two hyphens in a class are an operator on Android: write \\-"
                }
                if (depth == 0) repeatable = true
                i++
                continue
            }
            when (c) {
                '[' -> {
                    depth = 1
                    if (pattern.getOrNull(i + 1) == '^') i++
                    classFrom = i + 1
                }
                '(' -> {
                    val named = pattern.startsWith("(?<", i) && pattern.getOrNull(i + 3)?.isLetter() == true
                    if (pattern.getOrNull(i + 1) != '?' || named) groups++
                    repeatable = false
                }
                '|' -> repeatable = false
                '{' -> {
                    val count = COUNT.matchAt(pattern, i) ?: return "an opening brace that is not a count: write \\{"
                    if (!repeatable) return "a count with nothing before it to repeat"
                    i += count.value.length - 1
                }
                '}' -> return "a closing brace on its own: write \\}"
                else -> repeatable = true
            }
            i++
        }
        return if (references.any { it > groups }) "a reference to a group that is not there" else null
    }

    private val COUNT = Regex("""\{[0-9]+(,[0-9]*)?\}""")

    /**
     * The patterns the objects and files of the module of [anchor] hold in their own (static) fields, straight or
     * in a list, a map, an array or one object deep, with the name of the class. Making the classes runs what
     * builds their patterns, so those put together from parts are here too.
     */
    fun heldBy(anchor: Class<*>): List<Pair<String, String>> {
        val root = File(anchor.protectionDomain.codeSource.location.toURI())
        val names = if (root.isDirectory) {
            root.walkTopDown().filter { it.isFile && it.extension == "class" }.map { it.relativeTo(root).path.removeSuffix(".class").replace(File.separatorChar, '.') }.toList()
        } else {
            java.util.zip.ZipFile(root).use { zip -> zip.entries().toList().map { it.name }.filter { it.endsWith(".class") }.map { it.removeSuffix(".class").replace('/', '.') } }
        }
        val out = ArrayList<Pair<String, String>>()
        for (name in names.sorted()) {
            val type = Class.forName(name, true, anchor.classLoader)
            for (field in type.declaredFields) {
                if (!Modifier.isStatic(field.modifiers)) continue
                field.isAccessible = true
                collect(field.get(null), 0, name, out)
            }
        }
        return out
    }

    private fun collect(value: Any?, deep: Int, where: String, out: MutableList<Pair<String, String>>) {
        when (value) {
            null -> Unit
            is Regex -> out += where to value.pattern
            is Pattern -> out += where to value.pattern()
            is Iterable<*> -> if (deep < 4) value.forEach { collect(it, deep + 1, where, out) }
            is Map<*, *> -> if (deep < 4) value.values.forEach { collect(it, deep + 1, where, out) }
            is Array<*> -> if (deep < 4) value.forEach { collect(it, deep + 1, where, out) }
            else -> {
                val type = value.javaClass
                if (deep >= 4 || type.name.startsWith("nl.detussenpartij.tick.").not() || type.isEnum) return
                for (field in type.declaredFields) {
                    if (Modifier.isStatic(field.modifiers)) continue
                    field.isAccessible = true
                    collect(field.get(value), deep + 1, where, out)
                }
            }
        }
    }

    /**
     * The patterns written out in the Kotlin and Java files under [dir], with the file they are in: what is given
     * to `Regex(…)`, `Pattern.compile(…)` and, in Java, to `matches`, `replaceAll`, `replaceFirst` and `split`.
     */
    fun writtenIn(dir: File): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        for (file in dir.walkTopDown().filter { it.isFile && (it.extension == "kt" || it.extension == "java") }.sortedBy { it.path }) {
            val text = file.readText()
            val calls = if (file.extension == "kt") KOTLIN else JAVA
            val found = ArrayList<Pair<Int, String>>()
            if (file.extension == "kt") for (m in RAW.findAll(text)) found += m.range.first to m.groupValues[1]
            for (m in calls.findAll(text)) found += m.range.first to unescape(m.groupValues[1])
            for ((_, pattern) in found.sortedBy { it.first }) out += file.name to pattern
        }
        return out
    }

    private val RAW = Regex("Regex\\(\\s*\"\"\"(.*?)\"\"\"")
    private const val QUOTED = "\\s*\"((?:[^\"\\\\\\n]|\\\\.)*)\""
    private val KOTLIN = Regex("(?:Regex\\(|Pattern\\.compile\\()(?!\\s*\"\"\")$QUOTED")
    private val JAVA = Regex("(?:Pattern\\.compile\\(|\\.matches\\(|\\.replaceAll\\(|\\.replaceFirst\\(|\\.split\\()$QUOTED")

    /** The text a quoted string of Kotlin or Java stands for. */
    private fun unescape(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c != '\\' || i + 1 >= s.length) { out.append(c); i++; continue }
            when (val e = s[i + 1]) {
                'n' -> out.append('\n')
                't' -> out.append('\t')
                'r' -> out.append('\r')
                'b' -> out.append('\b')
                'f' -> out.append('\u000C')
                'u' -> { out.append(s.substring(i + 2, i + 6).toInt(16).toChar()); i += 4 }
                else -> out.append(e)
            }
            i += 2
        }
        return out.toString()
    }
}
