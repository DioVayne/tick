package nl.detussenpartij.tick

import android.content.Context
import nl.detussenpartij.tick.core.calendar.Via

// What the page Calendars of Settings and the Calendar both say about a linked calendar.

/** Where a calendar comes from, in words: "another Tick app on Pixel 9", "Galaxy Tab", "calendar.google.com (linked by address)". */
internal fun Context.via(via: Via, sameDevice: Boolean): String {
    val device = via.device ?: return getString(R.string.nat_phonecal_via_host, via.host)
    return if (sameDevice) getString(R.string.nat_phonecal_via_app, device) else device
}

/** The name of a calendar; one without a name is "Calendar". */
internal fun Context.nameOf(name: String): String = name.ifEmpty { getString(R.string.nat_phonecal_unnamed) }

/** "Nothing sent for 3 days: new appointments are missing". */
internal fun Context.quiet(via: Via, days: Int): String = getString(if (via.device != null) R.string.nat_phonecal_quiet else R.string.nat_phonecal_quiet_host, days.toString())
