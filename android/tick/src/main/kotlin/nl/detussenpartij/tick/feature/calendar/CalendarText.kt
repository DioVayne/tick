package nl.detussenpartij.tick.feature.calendar

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.LineHeightStyle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.calendar.CalendarLoad
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.logic.BusyChoice
import nl.detussenpartij.tick.logic.CalendarSource

/** A text of the app with what goes into its `{…}` places. */
internal data class Words(@param:StringRes val id: Int, val args: List<Any> = emptyList())

internal fun Context.text(words: Words): String = getString(words.id, *words.args.toTypedArray())

/** The words and colours of the Calendar that take some working out. */
internal object CalendarText {
    /** The explanation in the window a tap on an appointment opens (`openBusy` in public/calendarview.js). */
    @StringRes
    fun explain(choice: BusyChoice): Int = when (choice) {
        BusyChoice.FEED -> R.string.cal_feed_text
        BusyChoice.INFO -> R.string.cal_info_text
        BusyChoice.UNMARK -> R.string.cal_unmark_text
        BusyChoice.MARK -> R.string.cal_mark_text
    }

    /** The button of that window that changes something, or null when it only explains. */
    @StringRes
    fun button(choice: BusyChoice): Int? = when (choice) {
        BusyChoice.MARK -> R.string.cal_mark_free
        BusyChoice.UNMARK -> R.string.cal_unmark_free
        else -> null
    }

    /**
     * What the app says after "doesn't count as busy" (or back) for the appointments called [title]. A server that
     * takes this from the web app only (it refuses the app's key) gets its own plain sentence.
     */
    fun marked(res: Online, title: String, free: Boolean): Words = when (res) {
        is Online.Ok -> Words(if (free) R.string.cal_marked_free else R.string.cal_marked_busy, listOf(title))
        Online.Offline -> Words(R.string.set_online_only)
        is Online.Refused -> if (res.key == "err.forbidden") Words(R.string.nat_web_only) else Words(R.string.store_change_refused, listOf(res.message?.takeIf { it.isNotBlank() } ?: res.key.orEmpty()))
    }

    /** Did fetching the appointments fail, so that what is on the screen may be old? */
    fun old(load: CalendarLoad): Boolean = load == CalendarLoad.OFFLINE || load == CalendarLoad.FAILED

    /** What a calendar is called; "Calendar 2" ([number]) for one without a name (`sourceName` in public/agenda.js). */
    @Composable
    fun name(source: CalendarSource, number: Int): String = source.name.ifEmpty { stringResource(R.string.cal_src_n, number) }

    /** The fixed colours of calendars (`--src-1` … in public/style.css); the first is the app's own accent colour. */
    private val SOURCE = longArrayOf(0, 0xFF2F9E44, 0xFFAE3EC9, 0xFFE8590C, 0xFF0C8599, 0xFFE64980, 0xFFC08A00, 0xFF5C7CFA)

    /** The colour of a calendar: one of the fixed ones, or the person's own; [accent] for the first, [plain] with one calendar. */
    fun color(source: CalendarSource?, accent: Color, plain: Color): Color {
        if (source == null) return plain
        source.hex?.let { hex -> hex.drop(1).toLongOrNull(16)?.let { return Color(0xFF000000 or it) } }
        val n = source.number ?: return plain
        return if (n <= 0 || n >= SOURCE.size) accent else Color(SOURCE[n])
    }
}

/** A line of text as high as in the web app (1.4 times the letters), above the first and under the last line too: Android leaves that out. */
internal fun TextStyle.asWeb(): TextStyle = copy(lineHeight = fontSize * 1.4f, lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None))
