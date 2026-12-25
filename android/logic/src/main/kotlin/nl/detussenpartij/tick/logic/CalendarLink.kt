package nl.detussenpartij.tick.logic

import java.net.URLEncoder
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * "Add to calendar": a task as an appointment at the time of its reminder, for as long as the task takes (half an
 * hour when nothing is known). A port of the part of public/ics.js the app needs: how long the appointment lasts
 * (`eventMs`) and the link to the "new event" screen of Google Calendar (`googleCalendarUrl`). Only the title goes
 * along. The `.ics` file of the web app comes from the server; the app hands the appointment to the phone's own
 * calendar app instead.
 */
object CalendarLink {
    /** How long an appointment lasts when the task has no duration (`EVENT_MS`), in minutes. */
    const val EVENT_MINUTES = 30

    /** A task as an appointment. */
    data class Event(val title: String, val start: Instant, val end: Instant)

    /**
     * The appointment of a task with this title and reminder.
     *
     * @param durationMin `duration_min` of the task (estimated or set by hand, on a Tick that has that), or null.
     */
    fun event(title: String, remindAt: Instant, durationMin: Double? = null): Event {
        val minutes = durationMin?.takeIf { it > 0 } ?: EVENT_MINUTES.toDouble()
        return Event(title, remindAt, Instant.ofEpochMilli((remindAt.toEpochMilli() + minutes * 60_000).toLong()))
    }

    /** The link that opens Google Calendar's "new event" screen with the title and the times filled in. */
    fun googleUrl(event: Event): String =
        "https://calendar.google.com/calendar/render?action=TEMPLATE&text=${encode(event.title)}&dates=${encode(stamp(event.start) + "/" + stamp(event.end))}"

    /** A moment as a calendar writes it: `20261021T130000Z` (`stamp`). */
    fun stamp(at: Instant): String = STAMP.format(at)

    private val STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)

    /** As `URLSearchParams` writes a value: a space is a plus, and half an emoji becomes the replacement character. */
    private fun encode(text: String): String {
        val whole = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                c.isHighSurrogate() && i + 1 < text.length && text[i + 1].isLowSurrogate() -> {
                    whole.append(c).append(text[i + 1])
                    i++
                }
                c.isSurrogate() -> whole.append('\uFFFD')
                else -> whole.append(c)
            }
            i++
        }
        return URLEncoder.encode(whole.toString(), Charsets.UTF_8)
    }
}
