package nl.detussenpartij.tick.core.agenda

import android.content.res.Resources
import androidx.annotation.StringRes
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import nl.detussenpartij.tick.core.calendar.CalendarState
import nl.detussenpartij.tick.core.pickers.PickerFormats
import nl.detussenpartij.tick.logic.Appointment
import nl.detussenpartij.tick.logic.CalendarSource
import nl.detussenpartij.tick.logic.DayPart
import nl.detussenpartij.tick.logic.WallClock
import nl.detussenpartij.tick.logic.WeekGrid
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * The texts of the week grid ([AgendaPicker]), as string resources of the app (`:core` has none of its own). The names
 * say which key of public/i18n.js each one is; the shell provides them through [LocalAgendaTexts].
 */
@Immutable
class AgendaTexts(
    /** "Close" (apick.close). */
    @param:StringRes val close: Int,
    /** "Previous week" (apick.prev). */
    @param:StringRes val prev: Int,
    /** "Next week" (apick.next). */
    @param:StringRes val next: Int,
    /** "today" (apick.today), above the first day. */
    @param:StringRes val today: Int,
    /** "tomorrow" (apick.tomorrow). */
    @param:StringRes val tomorrow: Int,
    /** "All day" (apick.allday). */
    @param:StringRes val allDay: Int,
    /** "More days" (apick.more). */
    @param:StringRes val more: Int,
    /** "+2 weeks" (apick.more_sub). */
    @param:StringRes val moreSub: Int,
    /** "Free" (apick.free). */
    @param:StringRes val free: Int,
    /** "Appointment" (apick.busy). */
    @param:StringRes val busy: Int,
    /** "Suggestion" (apick.tip). */
    @param:StringRes val tip: Int,
    /** "For info only" (apick.info). */
    @param:StringRes val info: Int,
    /** "task" (apick.task_word), as it stands in the grid. */
    @param:StringRes val taskWord: Int,
    /** "in Tick" (apick.task), behind it in the key. */
    @param:StringRes val task: Int,
    /** "Other date…" (apick.other). */
    @param:StringRes val other: Int,
    /** "Set for {when}" (apick.current). */
    @param:StringRes val current: Int,
    /** "{when}, during {title}" (apick.slot_busy). */
    @param:StringRes val slotBusy: Int,
    /** "for info: {title}" (apick.slot_info). */
    @param:StringRes val slotInfo: Int,
    /** "Pick {time}" (apick.pick_at). */
    @param:StringRes val pickAt: Int,
    /** "today {time}" (planner.when_today). */
    @param:StringRes val whenToday: Int,
    /** "tomorrow {time}" (planner.when_tomorrow). */
    @param:StringRes val whenTomorrow: Int,
    /** "{day} {time}" (planner.when_day). */
    @param:StringRes val whenDay: Int,
    /** "Busy" (cal.busy): an appointment without a title. */
    @param:StringRes val noTitle: Int,
    /** "Calendar {n}" (cal.src_n): a calendar without a name. */
    @param:StringRes val calendarN: Int,
    /** "for info" (cal.info_label). */
    @param:StringRes val infoLabel: Int,
    /** "from {when}" (condall.wait_from): an appointment that goes on the next day. */
    @param:StringRes val from: Int,
    /** "until {when}" (nat.cal_until): one that started the day before. */
    @param:StringRes val until: Int,
    /** "No connection. These are the appointments of {when}." (nat.cal_as_of). */
    @param:StringRes val asOf: Int,
    /** "during {title}" (when.during), behind the reminder of a task. */
    @param:StringRes val during: Int,
)

val LocalAgendaTexts = staticCompositionLocalOf<AgendaTexts> { error("no AgendaTexts: the shell provides them") }

/** What the grid says, in the language of the screen and in Tick's time zone. */
internal class AgendaWords(val texts: AgendaTexts, private val resources: Resources, val zone: ZoneId, language: String) {
    val formats = PickerFormats(language)
    private val month = DateTimeFormatter.ofPattern("MMM", formats.locale)
    private val short = DateTimeFormatter.ofPattern("d MMM", formats.locale)

    fun text(@StringRes id: Int, vararg args: Any): String = if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args)

    /** "14:30". */
    fun time(at: Long): String = formats.time(WallClock.parts(Instant.ofEpochMilli(at), zone).toLocalTime())

    /** "today 14:30", "tomorrow 09:00" or "Sat, 14 Nov 10:00" (`whenText` in planner.js). */
    fun whenText(at: Long, now: Long): String {
        val day = WeekGrid.dateOf(at, zone)
        return when (ChronoUnit.DAYS.between(WeekGrid.dateOf(now, zone), day)) {
            0L -> text(texts.whenToday, time(at))
            1L -> text(texts.whenTomorrow, time(at))
            else -> text(texts.whenDay, formats.summary(day), time(at))
        }
    }

    /** The name above a day: today, tomorrow, or its weekday. */
    fun dayName(index: Int, date: LocalDate): String = when (index) {
        0 -> text(texts.today)
        1 -> text(texts.tomorrow)
        else -> formats.weekday(date.dayOfWeek)
    }

    fun month(date: LocalDate): String = month.format(date).replace(".", "")

    /** "9 Jan – 11 Jan". */
    fun range(from: LocalDate, to: LocalDate): String = "${short.format(from)} – ${short.format(to)}".replace(".", "")

    fun title(ev: Appointment): String = ev.title.ifEmpty { text(texts.noTitle) }

    fun name(source: CalendarSource, calendar: CalendarState): String = source.name.ifEmpty { text(texts.calendarN, calendar.numberOf(source).toString()) }

    /** The time of an appointment as it is on one day: "14:00–15:00", "from 14:00", "All day", "until 11:00". */
    fun span(event: WeekGrid.Event): String {
        val ev = event.appointment
        return when (event.part) {
            DayPart.ALL_DAY -> text(texts.allDay)
            DayPart.FROM -> text(texts.from, time(ev.start.toEpochMilli()))
            DayPart.UNTIL -> text(texts.until, time(ev.end.toEpochMilli()))
            DayPart.BETWEEN -> "${time(ev.start.toEpochMilli())}–${time(ev.end.toEpochMilli())}"
        }
    }

    /** What a screen reader says for a half hour: when, during what, what is there for information, and the task. */
    fun slot(day: AgendaDay, slot: WeekGrid.Slot, calendar: CalendarState, now: Long): String {
        val at = whenText(slot.at, now)
        val during = slot.busy?.let { ev -> text(texts.slotBusy, at, title(ev) + calendar.sourceOf(ev)?.let { " (${name(it, calendar)})" }.orEmpty()) } ?: at
        val infos = day.events.filter { it.appointment.info && it.appointment.start.toEpochMilli() < slot.at + WeekGrid.BLOCK_MS && it.appointment.end.toEpochMilli() > slot.at }
        return buildString {
            append(during)
            if (infos.isNotEmpty()) append(" · ").append(text(texts.slotInfo, infos.joinToString(", ") { title(it.appointment) }))
            if (slot.task != null) append(" · ").append(slot.task)
        }
    }
}
