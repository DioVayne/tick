package nl.detussenpartij.tick.feature.calendar

import android.content.Context
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import java.time.LocalDate
import java.time.YearMonth

/**
 * Where the Calendar is and how its buttons move it (`goToday`, `step` and `setMode` in public/calendarview.js). A
 * month, a chosen day or a first day that is today's own is kept as "today", so the screen goes along when it gets
 * midnight.
 */
@Stable
internal class CalendarPlace(view: CalendarView) {
    var view by mutableStateOf(view)
        private set

    fun month(today: LocalDate): YearMonth = view.month(today)
    fun day(today: LocalDate): LocalDate = view.day(today)
    fun from(today: LocalDate): LocalDate = view.from(today)

    /** "Today": this month with today chosen, or the agenda from today; Month or Agenda stays as it is. */
    fun today() {
        view = CalendarView(view.mode)
    }

    /** ‹ and ›: a month, or the agenda so many days on as it shows at first. */
    fun step(by: Int, today: LocalDate) {
        if (view.mode == CalendarMode.Month) showMonth(month(today).plusMonths(by.toLong()), today)
        else view = view.copy(from = from(today).plusDays(by.toLong() * CalendarRules.STEP).takeIf { it != today })
    }

    /** Another month, with today chosen when it is in it and else its first day. The month that is there already keeps its day. */
    fun showMonth(month: YearMonth, today: LocalDate) {
        if (month != month(today)) view = view.copy(month = month.takeIf { it != YearMonth.from(today) }, day = null)
    }

    fun show(mode: CalendarMode) {
        view = view.copy(mode = mode)
    }

    /** A tap on a day of the month: that day is chosen, and for a grey one its month comes with it. */
    fun choose(day: LocalDate, today: LocalDate) {
        view = view.copy(month = YearMonth.from(day).takeIf { it != YearMonth.from(today) }, day = day.takeIf { it != today })
    }

    /** "Show 30 more days". */
    fun more() {
        view = view.copy(days = view.days + CalendarRules.STEP)
    }

    companion object {
        /** The chosen day is last: what a version without it saved (four texts) comes back with none chosen. */
        val Saver: Saver<CalendarPlace, Any> = listSaver(
            save = { p -> listOf(p.view.mode.name, p.view.month?.toString().orEmpty(), p.view.from?.toString().orEmpty(), p.view.days.toString(), p.view.day?.toString().orEmpty()) },
            restore = { saved ->
                val (mode, month, from, days) = saved
                fun day(text: String?): LocalDate? = text?.takeIf { it.isNotEmpty() }?.let(LocalDate::parse)
                CalendarPlace(CalendarView(CalendarMode.valueOf(mode), month.takeIf { it.isNotEmpty() }?.let(YearMonth::parse), day(from), days.toInt(), day(saved.getOrNull(4))))
            },
        )
    }
}

/** What the Calendar keeps on this phone: Month or Agenda (`tick.calMode`), and the tip that was hidden (`tick.calLinkTipOff`). */
internal data class CalendarKept(val mode: CalendarMode, val tipHidden: Boolean) {
    companion object {
        private const val PREFS = "tick.calendar"
        private const val MODE = "mode"
        private const val AGENDA = "agenda"
        private const val TIP_HIDDEN = "linkTipHidden"

        private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        /** Reads the disk: not on the main thread. */
        fun read(context: Context): CalendarKept = prefs(context).let { CalendarKept(if (it.getString(MODE, null) == AGENDA) CalendarMode.Agenda else CalendarMode.Month, it.getBoolean(TIP_HIDDEN, false)) }

        fun mode(context: Context, mode: CalendarMode) = prefs(context).edit().putString(MODE, if (mode == CalendarMode.Agenda) AGENDA else "month").apply()

        fun hideTip(context: Context) = prefs(context).edit().putBoolean(TIP_HIDDEN, true).apply()
    }
}
