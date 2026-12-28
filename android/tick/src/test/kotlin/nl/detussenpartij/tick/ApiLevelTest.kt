package nl.detussenpartij.tick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Nothing in the app calls something the oldest phone it runs on does not have. A call like
 * `URLDecoder.decode(text, Charsets.UTF_8)` compiles, passes every test on a computer and stops the app on Android 12
 * (`NoSuchMethodError`): that overload came with Android 13.
 *
 * This reads the compiled classes of `:logic`, `:core` and `:tick` (what they call is written in them by name) and
 * looks every class, method and field of Java and Android up in the table that comes with the Android SDK
 * (`api-versions.xml`, the one lint uses). Lint does the same from the sources, but not for `:logic`, which is a plain
 * Java module compiled against the JDK of this machine: there a method Android never had goes unnoticed too.
 *
 * What it cannot see: whether a call stands behind a check of `Build.VERSION.SDK_INT` ([BEHIND_A_CHECK] lists those),
 * a constant whose number the compiler copied, anything called by reflection, and what a library does.
 */
class ApiLevelTest {
    private val oldest = property("tick.minSdk").toInt()
    private val api = AndroidApi.read(File(property("tick.apiVersions")))

    private fun property(name: String): String = checkNotNull(System.getProperty(name)) { "$name is not set (tick/build.gradle)" }

    @Test fun `the classes of the app only use what the oldest Android it runs on has`() {
        val classes = compiled()
        // One of each module and language, so that a module that is not found does not pass unseen.
        for (name in listOf("logic/CalendarLink", "core/data/TickCore", "ui/OpenRequests", "TaskWidgetProvider")) {
            assertTrue("$name is not among the ${classes.size} classes", "nl/detussenpartij/tick/$name" in classes)
        }
        val found = classes.values.flatMap { c -> c.uses.mapNotNull { use -> missing(use)?.let { "${c.name.removePrefix(OWN).substringBefore('$')}: $use ($it)" } } }
        assertEquals("newer than Android API $oldest", emptyList<String>(), found.distinct().filter { line -> BEHIND_A_CHECK.none { line.startsWith(it) } }.sorted())
        for (known in BEHIND_A_CHECK) assertTrue("not used any more, take it off the list: $known", found.any { it.startsWith(known) })
    }

    @Test fun `the table knows the call this began with, and the one Kotlin's own names hide`() {
        assertEquals("since 33", missing(Use("java/net/URLDecoder", "decode(Ljava/lang/String;Ljava/nio/charset/Charset;)Ljava/lang/String;")))
        assertEquals(null, missing(Use("java/net/URLDecoder", "decode(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;")))
        assertEquals("inherited from List", "since 35", missing(Use("java/util/ArrayList", "removeLast()Ljava/lang/Object;")))
        assertEquals("only on a computer", "not in Android", missing(Use("java/lang/String", "nothing()V")))
    }

    /** Why the oldest Android does not have [use], or null when it does (or when it is not Java's or Android's). */
    private fun missing(use: Use): String? {
        if (use.owner.startsWith("[") || use in NOT_IN_THE_TABLE) return null
        val since = if (use.member == null) api.type(use.owner) else api.member(use.owner, use.member, ::parents)
        return when {
            since == null -> if (PLATFORM.any { use.owner.startsWith(it) } && BY_THE_BUILD.none { use.owner == it }) "not in Android" else null
            since > oldest -> "since " + since.toString().removeSuffix(".0")
            else -> null
        }
    }

    /** What a class that is not Android's own extends and implements: a call may be of something it inherits. */
    private fun parents(name: String): List<String> =
        javaClass.classLoader!!.getResourceAsStream("$name.class")?.use { ClassFile.read(it).parents }.orEmpty()

    /** The compiled classes of the app's own modules on the class path of this test, without the tests. */
    private fun compiled(): Map<String, ClassFile> {
        val out = HashMap<String, ClassFile>()
        fun take(stream: InputStream) = ClassFile.read(stream).let { out[it.name] = it }
        for (path in property("java.class.path").split(File.pathSeparator)) {
            val entry = File(path)
            if ("UnitTest" in path) continue
            if (entry.isDirectory) entry.resolve(OWN).walkTopDown().filter { it.extension == "class" }.forEach { it.inputStream().use(::take) }
            else if (entry.extension == "jar") ZipFile(entry).use { zip ->
                zip.entries().asSequence().filter { it.name.startsWith(OWN) && it.name.endsWith(".class") }.forEach { zip.getInputStream(it).use(::take) }
            }
        }
        return out
    }

    private companion object {
        const val OWN = "nl/detussenpartij/tick/"
        val PLATFORM = listOf("java/", "javax/", "android/", "dalvik/", "org/json/", "org/xml/", "org/w3c/")

        /** What only the compiler writes and the build of the app replaces (D8). */
        val BY_THE_BUILD = setOf("java/lang/invoke/StringConcatFactory", "java/lang/invoke/LambdaMetafactory", "java/lang/runtime/ObjectMethods")

        /** `<class>: <what it calls>` that stands behind a check of the version of the phone; looked at one by one. */
        val BEHIND_A_CHECK = listOf("core/design/AppLocale: android/app/LocaleManager", "OldWindow: android/app/ActivityManager\$RecentTaskInfo.isVisible")

        /** Always there, but left out of the table: `StringBuilder` has it from a class that is not public. */
        val NOT_IN_THE_TABLE = setOf(Use("java/lang/StringBuilder", "setLength(I)V"))
    }
}

/** One thing a class uses: a class, or with [member] a method (`name(…)…`) or a field (`name`) of it. */
private data class Use(val owner: String, val member: String?) {
    override fun toString() = if (member == null) owner else "$owner.$member"
}

/** What a `.class` file says about itself: its name, what it extends and implements, and everything it uses. */
private class ClassFile(val name: String, val parents: List<String>, val uses: Set<Use>) {
    companion object {
        /** The table at the start of the file (JVM specification 4.4) names every class, method and field it uses. */
        fun read(stream: InputStream): ClassFile {
            val data = DataInputStream(stream.buffered())
            check(data.readInt() == 0xCAFEBABE.toInt()) { "not a class file" }
            data.readInt() // version
            val count = data.readUnsignedShort()
            val texts = arrayOfNulls<String>(count)
            val classes = IntArray(count)
            val pairs = arrayOfNulls<IntArray>(count) // name and type
            val refs = ArrayList<IntArray>()
            var i = 1
            while (i < count) {
                when (val tag = data.readUnsignedByte()) {
                    1 -> texts[i] = data.readUTF()
                    3, 4, 17, 18 -> data.readInt()
                    5, 6 -> { data.readLong(); i++ } // takes two places
                    7 -> classes[i] = data.readUnsignedShort()
                    8, 16, 19, 20 -> data.readUnsignedShort()
                    9, 10, 11 -> refs += intArrayOf(tag, data.readUnsignedShort(), data.readUnsignedShort())
                    12 -> pairs[i] = intArrayOf(data.readUnsignedShort(), data.readUnsignedShort())
                    15 -> { data.readUnsignedByte(); data.readUnsignedShort() }
                    else -> error("unknown entry $tag")
                }
                i++
            }
            fun type(at: Int) = texts[classes[at]]!!
            data.readUnsignedShort() // access
            val name = type(data.readUnsignedShort())
            val parents = listOf(data.readUnsignedShort()).filter { it != 0 }.map(::type) + List(data.readUnsignedShort()) { type(data.readUnsignedShort()) }
            val uses = LinkedHashSet<Use>()
            for (at in classes.indices) if (classes[at] != 0) uses += Use(type(at), null)
            for ((tag, owner, pair) in refs) {
                val (member, descriptor) = pairs[pair]!!.map { texts[it]!! }
                uses += Use(type(owner), if (tag == 9) member else member + descriptor)
            }
            return ClassFile(name, parents, uses)
        }
    }
}

/** `api-versions.xml` of the Android SDK: since which version of Android each class, method and field is there. */
private class AndroidApi(private val types: Map<String, Type>) {
    class Type(val since: Double) {
        val members = HashMap<String, Double>()
        val parents = ArrayList<Pair<String, Double>>()
    }

    fun type(name: String): Double? = types[name]?.since

    /** Since when [member] is there on [owner] or on what it inherits from; null when nothing of Android has it. */
    fun member(owner: String, member: String, parents: (String) -> List<String>): Double? {
        val type = types[owner]
        val above = type?.parents ?: parents(owner).map { it to 1.0 }
        val own = type?.members?.get(member)
        // A constructor is never inherited.
        val inherited = if (member.startsWith("<init>")) emptyList() else above.mapNotNull { (name, since) -> member(name, member, parents)?.let { maxOf(it, since) } }
        return (listOfNotNull(own) + inherited).minOrNull()?.let { maxOf(it, type?.since ?: 1.0) }
    }

    companion object {
        fun read(file: File): AndroidApi {
            val types = HashMap<String, Type>()
            var now = Type(1.0)
            SAXParserFactory.newInstance().newSAXParser().parse(file, object : DefaultHandler() {
                override fun startElement(uri: String?, local: String?, tag: String, a: Attributes) {
                    fun since(otherwise: Double) = a.getValue("since")?.toDouble() ?: otherwise
                    val name = a.getValue("name") ?: return
                    when (tag) {
                        "class" -> now = Type(since(1.0)).also { types[name] = it }
                        "extends", "implements" -> now.parents += name to since(now.since)
                        "method", "field" -> now.members[name] = since(now.since)
                    }
                }
            })
            return AndroidApi(types)
        }
    }
}
