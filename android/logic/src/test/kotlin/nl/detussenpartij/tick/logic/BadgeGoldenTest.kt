package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

/** [Badge] against public/badge.js (golden/badge.json). */
class BadgeGoldenTest {
    private val golden = Golden.load("badge")

    /** `dueCount` and `dueTasks`. */
    @Test fun due() = golden.each("due") { c ->
        val tasks = c.objects("tasks").map(::ApiTask)
        val count = Badge.dueCount(tasks, c.instant("now"), c.zone())
        val due = Badge.dueTasks(tasks, c.instant("now"), c.zone())
        c.expect(mapOf("count" to count.count, "overdue" to count.overdue, "tasks" to due.tasks.map { it.id }, "today" to Golden.iso(due.today)))
    }

    /** `badgeLabel` and `faviconSvg`. */
    @Test fun labels() = golden.each("labels") { c ->
        c.expect(mapOf("label" to Badge.label(c.int("n")), "svg" to Badge.faviconSvg(c.int("n"), c.bool("late"))))
    }

    /** `BADGE_OFF_KEY`. */
    @Test fun offKey() = assertEquals(golden.value("offKey"), JsonPrimitive(Badge.OFF_KEY))
}
