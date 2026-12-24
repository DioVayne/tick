package nl.detussenpartij.tick.feature.today

import androidx.annotation.StringRes
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.logic.TodayTask
import nl.detussenpartij.tick.logic.WallClock
import java.time.Instant
import java.time.ZoneId

/**
 * Example tasks for the Today screen until the app has its own data. The titles are the demo account's tasks from
 * public/i18n.js, so they follow the language. Goes away when the database is there.
 */
object PreviewData {
    class Task(
        override val id: String,
        @param:StringRes val title: Int,
        override val remindAt: Instant?,
        override val done: Boolean = false,
    ) : TodayTask {
        override val isSubtask get() = false
        override val deleted get() = false
        override val condWait get() = false
    }

    /** A handful of tasks around [now]: one from yesterday, the rest spread over today in [zone], one for tomorrow. */
    fun tasks(now: Instant, zone: ZoneId): List<Task> {
        val today = WallClock.parts(now, zone).toLocalDate()
        fun at(dayOffset: Long, hour: Int, minute: Int = 0) = WallClock.toInstant(today.plusDays(dayOffset).atTime(hour, minute), zone)
        return listOf(
            Task("slides", R.string.demo_t_slides, at(0, 14, 30)),
            Task("dentist", R.string.demo_t_dentist, at(-1, 9)),
            Task("bins", R.string.demo_t_bins, at(0, 7, 30)),
            Task("groceries", R.string.demo_t_groceries, at(0, 17)),
            Task("rent", R.string.demo_t_rent, at(1, 9)),
        )
    }
}
