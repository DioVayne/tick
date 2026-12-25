package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import nl.detussenpartij.tick.logic.CustomRepeat
import nl.detussenpartij.tick.logic.InvalidRepeatRule
import nl.detussenpartij.tick.logic.MonthMode
import nl.detussenpartij.tick.logic.Repeat
import nl.detussenpartij.tick.logic.RepeatRule
import nl.detussenpartij.tick.logic.RepeatUnit
import nl.detussenpartij.tick.logic.Rhythm
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekStart
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The two faces of a [RepeatPicker]: the list of quick choices, and the "Custom…" panel. */
enum class RepeatPage { LIST, CUSTOM }

/** The part of the end of a rule that is being picked, in the place of the page. */
enum class UntilPart { DATE, TIME }

/**
 * A quick choice in the list of a [RepeatPicker].
 *
 * @property rule the rule this choice gives; it keeps the end of the rule the task has now.
 * @property label what its text is made of (`RepeatText.rhythm(label, longDays = true)`).
 * @property on this is the rule the task has now.
 */
data class RepeatChoice(val rule: String, val label: Rhythm, val on: Boolean)

/**
 * What a [RepeatPicker] shows and what is chosen in it, as `openRepeatPicker` in public/repeatpicker.js keeps it:
 * the quick choices for the day of [start], the choices of the "Custom…" panel, and the end of the rule ("until").
 * The rules themselves come from `logic.Repeat` (`quickRules`, `customState`, `buildRule`) and `logic.RepeatRule`
 * (`withUntil`, `untilOf`).
 *
 * @param current the rule the task has now, or null when it does not repeat.
 * @param start what the rhythm counts from: a reminder that was picked but not saved yet, else the task's reminder,
 *   else the start of its repeat, else now (the order of the web app).
 * @param now the moment the picker opens: only to mark today in the calendar of the end date.
 * @param zone Tick's time zone (not the phone's).
 */
@Stable
class RepeatPickerState(current: String?, val start: Instant, val now: Instant, val zone: ZoneId, val weekStart: WeekStart) {
    /** The rule the task has now, or null. */
    val current: String? = current?.takeIf { it.isNotEmpty() }

    private val wall = WallClock.parts(start, zone)

    /** The day of [start]: the end of a rule cannot lie before it. */
    val firstDay: LocalDate = wall.toLocalDate()

    /** The day it is now. */
    val today: LocalDate = WallClock.parts(now, zone).toLocalDate()

    /** "Does not repeat" is what the task has now. */
    val noneOn: Boolean get() = current == null

    /** The quick choices, in the order of the list. */
    val choices: List<RepeatChoice> = Repeat.quickRules(start, zone).map { quick ->
        val rule = keepUntil(quick.rule)
        RepeatChoice(rule, quick.label, rule == this.current)
    }

    var page: RepeatPage by mutableStateOf(RepeatPage.LIST)
        private set

    /** The end date or end time is being picked: its picker stands in the place of [page]. */
    var editing: UntilPart? by mutableStateOf(null)
        private set

    // ── The "Custom…" panel ──

    /** The text of the number field ("2" in "every 2 weeks"): digits, at most two. */
    var interval: String by mutableStateOf("1")
        private set

    /** The number in [interval]; 0 while the field is empty. The rule takes 1 to 99. */
    val count: Int get() = interval.toIntOrNull() ?: 0

    var unit: RepeatUnit by mutableStateOf(RepeatUnit.WEEK)
        private set

    /** The weekdays of a rule per week; never empty. */
    var days: Set<DayOfWeek> by mutableStateOf(setOf(wall.dayOfWeek))
        private set

    var monthMode: MonthMode by mutableStateOf(MonthMode.DAY)
        private set

    /** The day of the month of [start]: "on the 15th". */
    val monthDay: Int get() = wall.dayOfMonth

    /** Which weekday of its month [start] is: 1 to 4, and from the 29th -1, the last ("on the 3rd Tue"). */
    val monthNth: Int get() = if (wall.dayOfMonth > 28) -1 else (wall.dayOfMonth + 6) / 7

    /** The weekday of [start]. */
    val startWeekday: DayOfWeek get() = wall.dayOfWeek

    // ── The end ──

    /** The last day of the rule, or null: it keeps repeating. */
    var untilDay: LocalDate? by mutableStateOf(null)
        private set

    /** The last time on [untilDay], for a rule per hour or minute. */
    var untilTime: LocalTime? by mutableStateOf(null)
        private set

    /** Does the rule in the list (the one the task has now) end at a time? */
    private val listTimed: Boolean = RepeatRule.isSubDay(this.current) || RepeatRule.untilOf(this.current).contains('T')

    /** Does the end take a time too? In the list when the task's rule is per hour or minute, in the panel by its unit. */
    val timed: Boolean get() = if (page == RepeatPage.CUSTOM) unit.freq.isSubDay else listTimed

    /** In the list: was the end changed and not saved yet? (Only a rule that ends at a time waits for Done.) */
    val untilChanged: Boolean get() = current != null && untilValue() != RepeatRule.untilOf(current)

    init {
        loadUntil()
    }

    /** "Custom…": the panel, filled from the rule the task has now (`customState`). */
    fun openCustom() {
        val custom = Repeat.customState(current, start, zone)
        interval = custom.interval.toString()
        unit = custom.unit
        days = custom.days.toSet()
        monthMode = custom.monthMode
        page = RepeatPage.CUSTOM
        editing = null
        loadUntil()
    }

    /**
     * Back: from the picker of the end to the page it belongs to, from the panel to the list. False when there is
     * nothing to go back to (the list itself).
     */
    fun back(): Boolean {
        if (editing != null) {
            editing = null
            return true
        }
        if (page == RepeatPage.CUSTOM) {
            page = RepeatPage.LIST
            loadUntil()
            return true
        }
        return false
    }

    /** The number field changed: only digits are kept, two at most. */
    fun typeInterval(text: String) {
        interval = text.filter { it in '0'..'9' }.take(2)
    }

    fun pickUnit(unit: RepeatUnit) {
        this.unit = unit
        fillEnd()
    }

    /** A weekday chip was tapped; the last day that is on stays on (at least one day). */
    fun toggleDay(day: DayOfWeek) {
        if (day in days && days.size == 1) return
        days = if (day in days) days - day else days + day
    }

    fun pickMonthMode(mode: MonthMode) {
        monthMode = mode
    }

    /** Opens the picker of the end date or the end time. */
    fun editUntil(part: UntilPart) {
        editing = part
    }

    /** An end date was picked, or taken away (null: the rule keeps repeating; that also takes the time away). */
    fun pickUntilDay(day: LocalDate?) {
        untilDay = day?.let { maxOf(it, firstDay) }
        if (day == null) untilTime = null
        fillEnd()
        editing = null
    }

    /** An end time was picked. A time without a date ends on the first day. */
    fun pickUntilTime(time: LocalTime) {
        untilTime = LocalTime.of(time.hour, time.minute)
        fillEnd()
        editing = null
    }

    /**
     * The end as `RepeatRule.withUntil` takes it: "YYYY-MM-DD", for a rule per hour or minute "YYYY-MM-DDTHH:MM",
     * or "" for no end.
     */
    fun untilValue(): String {
        val day = untilDay
        if (!timed) return day?.toString().orEmpty()
        if (day == null && untilTime == null) return ""
        val time = untilTime ?: END_OF_DAY
        return "${day ?: firstDay}T${RepeatText.clock(time.hour, time.minute)}"
    }

    /** The rule the task has now with the end as it stands in the list; null when the task does not repeat. */
    fun ruleWithEnd(): String? = current?.let { withUntil(it, untilValue()) }

    /** Done in the panel: the rule of its choices (`buildRule`), with the end. */
    fun build(): String = withUntil(Repeat.buildRule(CustomRepeat(count, unit, days.toList(), monthMode), start, zone), untilValue())

    /** A quick choice keeps the end of the rule the task has now. */
    private fun keepUntil(rule: String): String = if (current == null) rule else withUntil(rule, RepeatRule.untilOf(current))

    /** A rule that is not one (the server should never send it) keeps the picker working: the rule without an end. */
    private fun withUntil(rule: String, until: String): String = try { RepeatRule.withUntil(rule, until) } catch (_: InvalidRepeatRule) { rule }

    /** The end of the rule the task has now, into the fields. */
    private fun loadUntil() {
        val value = RepeatRule.untilOf(current)
        untilDay = value.take(10).takeIf { it.length == 10 }?.let(LocalDate::parse)
        untilTime = value.drop(11).takeIf { it.length == 5 }?.let(LocalTime::parse)
        fillEnd()
    }

    /** An end with a time has both a day and a time: the first day, and the end of the day. */
    private fun fillEnd() {
        if (!timed || (untilDay == null && untilTime == null)) return
        if (untilDay == null) untilDay = firstDay
        if (untilTime == null) untilTime = END_OF_DAY
    }

    companion object {
        private val END_OF_DAY: LocalTime = LocalTime.of(23, 59)

        /** Keeps the page and what was chosen across a rotation; the rule, the moments and the zone come from the caller again. */
        fun saver(current: String?, start: Instant, now: Instant, zone: ZoneId, weekStart: WeekStart): Saver<RepeatPickerState, Any> = Saver(
            save = {
                arrayListOf(
                    it.page.ordinal, it.editing?.ordinal ?: -1, it.interval, it.unit.ordinal, ArrayList(it.days.map { d -> d.value }), it.monthMode.ordinal,
                    it.untilDay?.toEpochDay(), it.untilTime?.toSecondOfDay(),
                )
            },
            restore = { saved ->
                val list = saved as List<*>
                RepeatPickerState(current, start, now, zone, weekStart).apply {
                    page = RepeatPage.entries[list[0] as Int]
                    editing = UntilPart.entries.getOrNull(list[1] as Int)
                    interval = list[2] as String
                    unit = RepeatUnit.entries[list[3] as Int]
                    days = (list[4] as List<*>).map { DayOfWeek.of(it as Int) }.toSet()
                    monthMode = MonthMode.entries[list[5] as Int]
                    untilDay = (list[6] as Long?)?.let(LocalDate::ofEpochDay)
                    untilTime = (list[7] as Int?)?.let { LocalTime.ofSecondOfDay(it.toLong()) }
                }
            },
        )
    }
}

/**
 * A [RepeatPickerState] that survives a rotation and the system stopping the app. [now] is read when the picker is
 * made; another rule, start or zone starts it over.
 */
@Composable
fun rememberRepeatPickerState(current: String?, start: Instant, now: Instant, zone: ZoneId, weekStart: WeekStart): RepeatPickerState =
    rememberSaveable(current, start, zone, weekStart, saver = RepeatPickerState.saver(current, start, now, zone, weekStart)) {
        RepeatPickerState(current, start, now, zone, weekStart)
    }
