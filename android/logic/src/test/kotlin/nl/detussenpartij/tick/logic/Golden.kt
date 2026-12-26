package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.fail

/**
 * Golden fixtures: answers the JavaScript originals in public/ gave for a fixed set of inputs, written by
 * tools/golden.mjs to src/test/resources/golden/<module>.json. A Kotlin port must give the same answers.
 *
 * ```
 * Golden.load("today").each("defaults") { c ->
 *     c.expect(Today.defaultTime(c.instant("now"), c.zone()).toString())
 * }
 * ```
 */
class Golden private constructor(private val module: String, private val root: JsonObject) {

    /** Run [check] for every case in the list [group]; all cases run, and every difference is reported together. */
    fun each(group: String, check: (Case) -> Unit) {
        val cases = root[group]?.jsonArray ?: return fail("golden/$module.json has no \"$group\"")
        check(cases.isNotEmpty()) { "golden/$module.json: \"$group\" is empty" }
        val failures = mutableListOf<String>()
        cases.forEachIndexed { i, el ->
            val case = Case("$module.$group[$i]", el.jsonObject)
            try { check(case) } catch (e: AssertionError) { if (!case.ahead) failures += e.message ?: case.label }
        }
        if (failures.isNotEmpty()) fail("${failures.size} of ${cases.size} cases differ from the JavaScript:\n" + failures.joinToString("\n"))
    }

    /**
     * The cases of the list [group] at once, for a test that needs more than one at a time (settings that the cases
     * of another list point to by their place).
     */
    fun cases(group: String): List<Case> {
        val cases = root[group]?.jsonArray ?: throw AssertionError("golden/$module.json has no \"$group\"")
        return cases.mapIndexed { i, el -> Case("$module.$group[$i]", el.jsonObject) }
    }

    /** A value of the file that is not a list of cases: a constant of the JavaScript module. */
    fun value(key: String): JsonElement = root[key] ?: throw AssertionError("golden/$module.json has no \"$key\"")

    /** One case: its inputs by name, and what the JavaScript answered under "expect". */
    class Case(private val where: String, val json: JsonObject) {
        /** Where the case is, with its "name" or else the text it is about ("text", "src" or "url"). */
        val label: String get() = (json["name"] ?: json["text"] ?: json["src"] ?: json["url"])?.let { "$where ${Json.encodeToString(JsonElement.serializer(), it)}" } ?: where

        /** May differ for now, see [AHEAD]. */
        val ahead: Boolean get() = where in AHEAD || (where.startsWith("quickdate.find[") && string("text") in AHEAD_TEXTS)

        operator fun get(key: String): JsonElement = json[key] ?: throw AssertionError("$label has no \"$key\"")
        fun string(key: String): String = (get(key) as JsonPrimitive).content

        /** A text that may be null or left out, as an argument the JavaScript got as null or not at all. */
        fun stringOrNull(key: String): String? = json[key].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).content }
        fun has(key: String): Boolean = key in json
        fun int(key: String): Int = (get(key) as JsonPrimitive).content.toInt()
        fun bool(key: String): Boolean = truthy(get(key))
        fun strings(key: String): List<String> = get(key).jsonArray.map { (it as JsonPrimitive).content }
        fun objects(key: String): List<JsonObject> = get(key).jsonArray.map { it.jsonObject }
        fun obj(key: String): JsonObject = get(key).jsonObject
        fun instant(key: String): java.time.Instant = java.time.Instant.parse(string(key))
        fun zone(key: String = "zone"): java.time.ZoneId = java.time.ZoneId.of(string(key))

        /** Compare [actual] (strings, numbers, booleans, lists and maps of those) with the JavaScript's answer. */
        fun expect(actual: Any?) = assertEquals(label, get("expect"), toJson(actual))
    }

    companion object {
        /**
         * Cases in which the app already follows a new rule of the web app (Q-100: a day without midnight starts at
         * 01:00) while the fixtures still hold the old answer: they may differ. The new answers are in WallClockTest.
         * Take this out once tools/golden.mjs has run with that rule.
         */
        private val AHEAD: Set<String> = setOf(
            "today.sections[18]", "agenda.agendas[13]", "calendar.starts[165]", "calendar.starts[190]",
            "calendar.moments[35]", "calendar.moments[37]", "calendar.moments[985]", "calendar.moments[992]", "calendar.moments[1015]",
        )

        /** The same for "half 1", which is 12:30 now; the new answers are in QuickDateTest. */
        private val AHEAD_TEXTS: Set<String> = setOf("om half 1", "morgen half 1")

        fun load(module: String): Golden {
            val stream = Golden::class.java.getResourceAsStream("/golden/$module.json")
                ?: throw AssertionError("no golden/$module.json; add the module to tools/golden.mjs and run it")
            return Golden(module, Json.parseToJsonElement(stream.bufferedReader().use { it.readText() }).jsonObject)
        }

        /** A moment the way JavaScript writes it (`Date.prototype.toISOString`): always milliseconds and a Z. */
        fun iso(at: java.time.Instant): String = JS_ISO.format(at)

        private val JS_ISO = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC)

        /** JavaScript truthiness for a JSON value: the API gives `done` as 0 or 1 and leaves flags out. */
        fun truthy(el: JsonElement?): Boolean = when (el) {
            null, JsonNull -> false
            is JsonPrimitive -> if (el.isString) el.content.isNotEmpty() else el.booleanOrNull ?: (el.intOrNull != 0)
            else -> true
        }

        /** A Kotlin value (strings, numbers, booleans, lists and maps of those) as JSON, to compare with a fixture. */
        fun json(v: Any?): JsonElement = toJson(v)

        private fun toJson(v: Any?): JsonElement = when (v) {
            null -> JsonNull
            is JsonElement -> v
            is String -> JsonPrimitive(v)
            is Number -> JsonPrimitive(v)
            is Boolean -> JsonPrimitive(v)
            is Map<*, *> -> JsonObject(v.entries.associate { (k, x) -> k.toString() to toJson(x) })
            is Iterable<*> -> JsonArray(v.map(::toJson))
            else -> throw IllegalArgumentException("cannot compare a ${v::class.simpleName} with JSON")
        }
    }
}
