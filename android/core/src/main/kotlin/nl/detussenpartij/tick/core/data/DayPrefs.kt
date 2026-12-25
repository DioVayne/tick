package nl.detussenpartij.tick.core.data

import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.logic.DefaultTime
import nl.detussenpartij.tick.logic.WeekStart
import java.time.LocalTime

/**
 * The two settings of the server a date needs, as the web app reads them from `/config.js` (`setWeekStart` and
 * `setDefaultTime` in public/settings.js): where a week starts ("next week", the columns of the calendar) and the
 * time a date without a time gets ("tomorrow" is tomorrow 09:00).
 */
data class DayPrefs(val weekStart: WeekStart = WeekStart.MON, val defaultTime: LocalTime = DefaultTime.FALLBACK) {
    companion object {
        /** The settings in the stored `/config.js` (`weekStart`, `reminderTime`); what is missing gets the default. */
        fun of(webConfig: String?): DayPrefs {
            val config = try {
                webConfig?.let { TickJson.parseToJsonElement(it) as? JsonObject }
            } catch (_: Exception) {
                null
            } ?: return DayPrefs()
            return DayPrefs(WeekStart.of(config.text("weekStart")), DefaultTime.parse(config.text("reminderTime")))
        }
    }
}
