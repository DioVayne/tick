package nl.detussenpartij.tick.core.settings

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.calendar.OnlineCall
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.IsoTime
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.net.child
import nl.detussenpartij.tick.core.net.flag
import nl.detussenpartij.tick.core.net.text
import java.time.Instant

/**
 * A browser that gets notifications of this account (a row of `browsers` in `GET /api/devices`).
 *
 * @property endpoint where its notifications go; also what removes it.
 * @property browser [os] the kind of browser and of device, read from what the browser said of itself; empty when
 *   that does not tell.
 * @property since when it was signed up.
 */
data class BrowserDevice(val endpoint: String, val browser: String, val os: String, val since: Instant?)

/** What a phone last told about itself (`status`): its own name, and what it may do. */
data class PhoneStatus(val name: String, val notifications: Boolean, val location: String, val appVersion: String?) {
    companion object {
        /** The values of [location], as the app reports them (`POST /api/device`). */
        const val ALWAYS = "always"
        const val FOREGROUND = "foreground"
        const val OFF = "off"
    }
}

/**
 * A phone with the app (a row of `phones`): a key of this account.
 *
 * @property name the name of the key; null for the key from the setup of the Tick.
 * @property seen when it was last seen: the moment it told its status, else when its key was last used.
 * @property status what it told; null for an app that is too old to tell.
 * @property current this is the phone that asked.
 */
data class PhoneDevice(val keyId: String, val name: String?, val seen: Instant?, val status: PhoneStatus?, val current: Boolean) {
    /** Does this phone let Tick warn at a place? Only "always" does (`phoneRow` in public/settingsview.js). */
    val locationShort: Boolean get() = status != null && status.location != PhoneStatus.ALWAYS
}

/** The answer to [Devices.load]. */
sealed interface DevicesAnswer {
    data class Ok(val browsers: List<BrowserDevice>, val phones: List<PhoneDevice>) : DevicesAnswer

    /** No connection: the list is only there online, as in the web app. */
    data object Offline : DevicesAnswer

    /** The server said no or failed; [error] is its reason. */
    data class Failed(val error: ServerError) : DevicesAnswer
}

/**
 * The devices of the account (the block "Devices" of the web app's Settings, `paintDevices`): the browsers that get
 * notifications and the phones with the app. Never kept on the phone: asked when the screen opens. Get it with
 * `TickRepository.devices`.
 */
class Devices internal constructor(private val call: OnlineCall) {
    /** Asks the server (`GET /api/devices`). */
    suspend fun load(): DevicesAnswer {
        var answer: DevicesAnswer.Ok? = null
        return when (val res = call("GET", "/api/devices", null) { ok -> ok.obj?.let { answer = parse(it) }; 1 }) {
            is Online.Ok -> answer ?: DevicesAnswer.Failed(ServerError.NONE)
            Online.Offline -> DevicesAnswer.Offline
            is Online.Refused -> DevicesAnswer.Failed(res.error)
        }
    }

    /**
     * Takes a browser off the list: it gets no notifications of this account any more
     * (`DELETE /api/push/subscribe`, as the button in the web app). Only your own browsers can be named.
     */
    suspend fun removeBrowser(endpoint: String): Online = call("DELETE", "/api/push/subscribe", buildJsonObject { put("endpoint", endpoint) }) { 1 }

    companion object {
        /** The server's answer as the screen shows it. Rows that miss what identifies them are left out. */
        fun parse(answer: JsonObject): DevicesAnswer.Ok {
            val browsers = (answer["browsers"] as? JsonArray).orEmpty().mapNotNull { el ->
                val b = el as? JsonObject ?: return@mapNotNull null
                val agent = b.text("user_agent").orEmpty()
                BrowserDevice(b.text("endpoint") ?: return@mapNotNull null, browserOf(agent), osOf(agent), IsoTime.parse(b.text("created_at")))
            }
            val phones = (answer["phones"] as? JsonArray).orEmpty().mapNotNull { el ->
                val p = el as? JsonObject ?: return@mapNotNull null
                val status = p.child("status")
                PhoneDevice(
                    keyId = p.text("key_id") ?: return@mapNotNull null,
                    name = p.text("name")?.takeIf { it.isNotBlank() },
                    seen = IsoTime.parse(status?.text("seen_at") ?: p.text("last_used_at")),
                    status = status?.let {
                        PhoneStatus(it.text("name").orEmpty(), it.flag("notifications") == true, it.text("location").orEmpty(), it.text("app_version")?.takeIf { v -> v.isNotBlank() })
                    },
                    current = p.flag("current") == true,
                )
            }
            return DevicesAnswer.Ok(browsers, phones)
        }

        /** The kind of browser in a user agent (`deviceName` in public/settingsview.js); empty when it does not tell. */
        fun browserOf(agent: String): String = when {
            Regex("Edg(e|A|iOS)?/").containsMatchIn(agent) -> "Edge"
            Regex("OPR/|Opera").containsMatchIn(agent) -> "Opera"
            "SamsungBrowser" in agent -> "Samsung Internet"
            Regex("Firefox/|FxiOS").containsMatchIn(agent) -> "Firefox"
            Regex("Chrome/|CriOS").containsMatchIn(agent) -> "Chrome"
            "Safari/" in agent -> "Safari"
            else -> ""
        }

        /** The kind of device in a user agent; empty when it does not tell. */
        fun osOf(agent: String): String = when {
            "Android" in agent -> "Android"
            Regex("iPhone|iPod").containsMatchIn(agent) -> "iPhone"
            "iPad" in agent -> "iPad"
            "Windows" in agent -> "Windows"
            "CrOS" in agent -> "ChromeOS"
            Regex("Mac OS X|Macintosh").containsMatchIn(agent) -> "macOS"
            "Linux" in agent -> "Linux"
            else -> ""
        }
    }
}
