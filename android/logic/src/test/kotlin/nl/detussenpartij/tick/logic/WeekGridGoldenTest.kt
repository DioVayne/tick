package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Test
import java.time.Instant

/** [WeekGrid] against public/agendagrid.js and public/planner.js (golden/weekgrid.json). */
class WeekGridGoldenTest {
    private val golden = Golden.load("weekgrid")

    private fun iso(ms: Long) = Golden.iso(Instant.ofEpochMilli(ms))
    private fun JsonObject.text(key: String) = (getValue(key) as JsonPrimitive).content
    private fun JsonObject.ms(key: String) = Instant.parse(text(key)).toEpochMilli()

    private fun appointment(e: JsonObject) =
        Appointment("a", e.text("title"), Instant.parse(e.text("start")), Instant.parse(e.text("end")), Golden.truthy(e["allDay"]), Golden.truthy(e["free"]), info = Golden.truthy(e["info"]))

    /** `gridDays`. */
    @Test fun days() = golden.each("days") { c ->
        c.expect(WeekGrid.days(c.instant("now").toEpochMilli(), c.int("count"), c.zone()).map { listOf(it.date.toString(), it.weekend, iso(it.start), iso(it.end)) })
    }

    /** `openHour`, and how many days the picker starts with. */
    @Test fun opens() = golden.each("opens") { c ->
        val now = c.instant("now").toEpochMilli()
        val picked = c.stringOrNull("picked")?.let { Instant.parse(it).toEpochMilli() }
        c.expect(mapOf("hour" to WeekGrid.openHour(picked, now, c.zone()), "count" to WeekGrid.countFor(picked, now, c.zone())))
    }

    /** `daySlots`, `dayEvents`, `allDayTitles` and `tipSet`. */
    @Test fun grids() = golden.each("grids") { c ->
        val now = c.instant("now").toEpochMilli()
        val zone = c.zone()
        val busy = c.objects("events").map(::appointment)
        val tasks = c.objects("tasks").map { WeekGrid.TaskAt(it.ms("at"), it.text("title")) }
        val tips = WeekGrid.tips(busy, now, zone)
        c.expect(
            mapOf(
                "tips" to tips.sorted().map(::iso),
                "days" to WeekGrid.days(now, 5, zone).map { day ->
                    val slots = WeekGrid.slots(day, busy, tasks, tips, zone)
                    mapOf(
                        "past" to slots.count { it.past(now) },
                        "from" to iso(slots[0].at),
                        "slots" to slots.filter { it.busy != null || it.tip || it.task != null }.map { listOf(it.row, it.busy?.title, it.tip, it.task) },
                        "events" to WeekGrid.events(day, busy, zone).map {
                            listOf(it.appointment.title, Math.round(it.top * WeekGrid.BLOCK_MS), Math.round(it.len * WeekGrid.BLOCK_MS), it.lane, it.lanes, it.appointment.info)
                        },
                        "above" to WeekGrid.above(day, busy).map { it.title },
                    )
                },
            ),
        )
    }

    /** `todayAgenda`: the appointments of today beside a list. */
    @Test fun todays() = golden.each("todays") { c ->
        val today = TodayAgenda.of(c.objects("events").map(::appointment), c.instant("now").toEpochMilli(), c.zone())
        c.expect(
            mapOf(
                "date" to today.day.date.toString(),
                "from" to today.from,
                "to" to today.to,
                "now" to today.now?.let { Math.round(it * WeekGrid.BLOCK_MS) },
                "notes" to today.notes,
                "events" to today.events.map {
                    listOf(it.appointment.title, Math.round(it.top * WeekGrid.BLOCK_MS), Math.round(it.len * WeekGrid.BLOCK_MS), it.lane, it.lanes, it.appointment.info, today.past(it))
                },
            ),
        )
    }

    /** The night the clock goes forward. */
    @Test fun spring() = golden.each("spring") { c ->
        c.expect(WeekGrid.days(c.instant("now").toEpochMilli(), 3, c.zone()).map { d -> WeekGrid.slots(d, null, emptyList(), emptySet(), c.zone()).map { iso(it.at) } })
    }

    /** Without a linked calendar nothing is suggested. */
    @Test fun none() = golden.each("none") { c -> c.expect(WeekGrid.tips(null, c.instant("now").toEpochMilli(), c.zone()).toList()) }
}
