package nl.detussenpartij.tick.core.net

import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.logic.WallClock
import java.time.ZoneId

/**
 * `/config.js`: the settings module the server makes for the web app, `export default {…};`. With an API key it is the
 * one place a server of today tells an app the time zone setting (`timeZone`) and whose key it is (`userId`):
 * `/api/settings` refuses keys. The object inside is plain JSON (the server writes it with `JSON.stringify`).
 */
object WebConfig {
    /** The object inside the module text, or null when [js] is not that module. */
    fun parse(js: String): JsonObject? {
        val start = js.indexOf('{')
        val end = js.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            TickJson.parseToJsonElement(js.substring(start, end + 1)) as? JsonObject
        } catch (_: Exception) {
            null
        }
    }

    /** The time zone setting in [config] (`timeZone`), or null when it is missing or this phone does not know it. */
    fun zone(config: JsonObject?): ZoneId? = zone(config?.text("timeZone"))

    /**
     * [id] as a time zone, or null. The server keeps a name as it was given and reads it as JavaScript does, so a name
     * written differently ("europe/amsterdam") or an old one ("PST") counts too.
     */
    fun zone(id: String?): ZoneId? = try {
        if (id.isNullOrBlank()) null else ZoneId.of(id)
    } catch (_: Exception) {
        WallClock.zoneOrNull(id)
    }
}
