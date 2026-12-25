package nl.detussenpartij.tick.core.settings

import java.time.ZoneId

/**
 * The time zones to choose from, as the list of the web app's Settings (`zones` in public/settingsview.js, which asks
 * the browser for `Intl.supportedValuesOf('timeZone')`): the zones of places ("Europe/Amsterdam"), not the technical
 * names of the same clocks ("Etc/GMT-1", "EST5EDT").
 */
object TimeZones {
    /**
     * The zones in [available] (the phone's own list by default) by name, with [current] added when the phone does not
     * list it: the setting on the server is always one of the choices.
     */
    fun all(current: String?, available: Set<String> = ZoneId.getAvailableZoneIds()): List<String> {
        val places = available.filter { id -> id == UTC || ('/' in id && PREFIXES.none { id.startsWith(it) }) }
        return (places + listOfNotNull(current?.takeIf { it.isNotBlank() })).distinct().sorted()
    }

    /**
     * The zones of [zones] that fit what was typed: every word of [query] must be in the name, capitals aside, and a
     * space finds the underscore of a name ("new york" finds "America/New_York"). Nothing typed: all of them.
     */
    fun search(zones: List<String>, query: String): List<String> {
        val words = query.trim().lowercase().split(Regex("[\\s_/]+")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return zones
        return zones.filter { zone ->
            val name = zone.lowercase()
            words.all { it in name }
        }
    }

    /** The zone this phone is in, by its name. */
    fun ofPhone(): String = ZoneId.systemDefault().id

    private const val UTC = "UTC"
    private val PREFIXES = listOf("Etc/", "SystemV/")
}
