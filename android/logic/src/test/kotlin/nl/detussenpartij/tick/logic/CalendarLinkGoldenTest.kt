package nl.detussenpartij.tick.logic

import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import org.junit.Assert.assertEquals
import org.junit.Test

/** [CalendarLink] against public/ics.js (golden/ics.json). */
class CalendarLinkGoldenTest {
    private val golden = Golden.load("ics")

    @Test fun `an appointment without a duration lasts as long as in the web app`() {
        assertEquals(golden.value("eventMinutes"), JsonPrimitive(CalendarLink.EVENT_MINUTES))
    }

    @Test fun `how long an appointment lasts and its Google Calendar link`() = golden.each("events") { c ->
        val duration = c.json["duration_min"].takeUnless { it == null || it is JsonNull }?.let { (it as JsonPrimitive).doubleOrNull }
        val event = CalendarLink.event(c.string("title"), c.instant("remind_at"), duration)
        c.expect(mapOf(
            "minutes" to minutes(event),
            "url" to CalendarLink.googleUrl(event),
        ))
    }

    /** The length in minutes as JSON writes a number: 30, not 30.0. */
    private fun minutes(event: CalendarLink.Event): Number {
        val m = (event.end.toEpochMilli() - event.start.toEpochMilli()) / 60_000.0
        return if (m == Math.floor(m)) m.toInt() else m
    }
}
