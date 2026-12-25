package nl.detussenpartij.tick.logic

import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth

/** [TaskCalendar] against public/calendar.js (golden/calendar.json and golden/agenda.json). */
class TaskCalendarGoldenTest {
    private val golden = Golden.load("calendar")
    private val agenda = Golden.load("agenda")

    private fun pairs(items: List<TaskMoment<ApiTask>>) = items.map { listOf(it.task.id, Golden.iso(it.at)) }

    /** `dayKey`. */
    @Test fun dayKey() = golden.each("keys") { c -> c.expect(TaskCalendar.dayKey(c.instant("at"), c.zone())) }

    /** `startOfDay`; the day of the month may run outside the month. */
    @Test fun startOfDay() = golden.each("starts") { c ->
        c.expect(Golden.iso(WallClock.startOfDay(LocalDate.of(c.int("y"), c.int("m"), 1).plusDays(c.int("d") - 1L), c.zone())))
    }

    /** `quickDays`. */
    @Test fun quickDays() = golden.each("quick") { c ->
        val got = TaskCalendar.quickDays(LocalDate.parse(c.string("day")), WeekStart.of(c.string("week")))
        c.expect(mapOf("today" to TaskCalendar.key(got.today), "tomorrow" to TaskCalendar.key(got.tomorrow), "nextWeek" to TaskCalendar.key(got.nextWeek)))
    }

    /** `pickerDefault`. */
    @Test fun pickerDefault() = golden.each("picker") { c ->
        val got = TaskCalendar.pickerDefault(LocalDateTime.parse(c.string("now")), LocalTime.parse(c.string("def")))
        c.expect(mapOf("day" to TaskCalendar.key(got.toLocalDate()), "time" to got.toLocalTime().toString()))
    }

    /** `monthGrid`: every cell as "key/weekday/in the month", weekday 0 = Monday. */
    @Test fun monthGrid() = golden.each("grids") { c ->
        val got = TaskCalendar.monthGrid(YearMonth.of(c.int("year"), c.int("month")), WeekStart.of(c.string("week")))
        c.expect(got.map { week -> week.map { "${TaskCalendar.key(it.day)}/${it.day.dayOfWeek.value - 1}/${if (it.inMonth) 1 else 0}" } })
    }

    /** `parseTime`. */
    @Test fun parseTime() = golden.each("times") { c -> c.expect(TaskCalendar.parseTime(c.string("text"))?.toString()) }

    /** `taskMoments`. */
    @Test fun taskMoments() = golden.each("moments") { c ->
        c.expect(TaskCalendar.taskMoments(ApiTask(c.obj("task")), c.instant("from"), c.instant("to"), c.zone()).map(Golden::iso))
    }

    /** `tasksByDay`: the days in the order of the map, per day the tasks in order. */
    @Test fun tasksByDay() = agenda.each("byDay") { c ->
        val got = TaskCalendar.tasksByDay(c.objects("tasks").map(::ApiTask), c.instant("from"), c.instant("to"), c.zone())
        c.expect(got.entries.map { (day, items) -> listOf(TaskCalendar.key(day), pairs(items)) })
    }

    /** `agenda`. */
    @Test fun agenda() = agenda.each("agendas") { c ->
        val got = TaskCalendar.agenda(c.objects("tasks").map(::ApiTask), c.instant("now"), c.int("days"), c.zone())
        c.expect(
            mapOf(
                "overdue" to pairs(got.overdue),
                "days" to got.days.map { mapOf("key" to TaskCalendar.key(it.day), "at" to Golden.iso(it.at), "items" to pairs(it.items)) },
            ),
        )
    }
}
