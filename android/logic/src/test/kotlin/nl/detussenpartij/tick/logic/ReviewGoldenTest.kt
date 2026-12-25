package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** [Review] against public/review.js (golden/review.json). */
class ReviewGoldenTest {
    private val golden = Golden.load("review")

    /** `DAY`. */
    @Test fun day() = assertEquals(golden.value("day"), JsonPrimitive(Review.DAY_MS))

    /** `reviewPrefsOf`. */
    @Test fun prefs() = golden.each("prefs") { c ->
        val config = c.obj("config")
        fun number(key: String) = (config[key].takeUnless { it == null || it is JsonNull } as JsonPrimitive?)?.intOrNull
        val got = ReviewPrefs.of((config["tickmanager"].takeUnless { it == null || it is JsonNull } as JsonPrimitive?)?.booleanOrNull, number("reviewNewDays"), number("reviewSeenDays"))
        c.expect(mapOf("on" to got.on, "newDays" to got.newDays, "seenDays" to got.seenDays))
    }

    /** `isStale` and `staleDays` of every task, and `staleTasks` of all of them. */
    @Test fun stale() = golden.each("stale") { c ->
        val p = c.obj("prefs")
        val prefs = ReviewPrefs(Golden.truthy(p["on"]), (p.getValue("newDays") as JsonPrimitive).content.toInt(), (p.getValue("seenDays") as JsonPrimitive).content.toInt())
        val tasks = c.objects("tasks").map(::ApiTask)
        val skipped = c.strings("skipped").toSet()
        val now = c.instant("now")
        c.expect(
            mapOf(
                "order" to Review.staleTasks(tasks, prefs, skipped, now).map { it.id },
                "stale" to tasks.map { Review.isStale(it, prefs, skipped, now) },
                "days" to tasks.map { Review.staleDays(it, now) },
            ),
        )
    }

    /** `topOf`. */
    @Test fun top() = golden.each("top") { c ->
        val got = Review.topOf(ApiTask(c.obj("task")), c.objects("tasks").map(::ApiTask))
        assertEquals(c.label, (c["expect"] as JsonPrimitive).content.toDouble(), got, 0.0)
    }

    /** `nextIndex`. */
    @Test fun next() = golden.each("next") { c -> c.expect(Review.nextIndex(c.strings("ids"), c.int("from"), c.strings("open").toSet())) }
}
