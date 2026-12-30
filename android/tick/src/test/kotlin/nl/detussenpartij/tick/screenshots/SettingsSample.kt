package nl.detussenpartij.tick.screenshots

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.settings.AccountSettings
import java.io.IOException
import java.net.URI

/**
 * What the settings of the account ask of a Tick server, in front of the [SampleServer] (which answers the rest):
 * `GET` and `PATCH /api/settings`, the same values in `/config.js`, `appSettings` in `GET /api/config`, and the
 * devices of the account. Answers as src/settings-api.ts and src/devices.ts do for the plain cases.
 *
 * @param lang "nl" for Dutch names of devices, anything else for English. Names of people: Sam, Alex and Sanne only.
 */
internal class SettingsServer(private val inner: SampleServer, lang: String = "en") : HttpTransport {
    private val nl = lang == "nl"

    /** False: a Tick from before the app could change settings (`GET /api/config` does not say `appSettings`). */
    @Volatile var appSettings = true

    /** True: the server refuses a change of the settings (403), as for a key that is not the app's own. */
    @Volatile var refuseChange = false

    @Volatile var timeZone = "Europe/Amsterdam"
    @Volatile var reminderTime = "09:00"
    @Volatile var dayReset = "04:00"
    @Volatile var weekStart = "mon"

    /** When the daily reminder of overdue tasks comes; null: off. */
    @Volatile var overdueTime: String? = "09:00"

    /** How a tick is celebrated: `confetti`, `animals`, `pixel` or `off`. */
    @Volatile var celebration = "confetti"
    @Volatile var driveMode = true
    @Volatile var tickmanager = true

    /** After how many days a task is old for Tidy up: a new one, and one that was looked at. */
    @Volatile var newDays = 30
    @Volatile var seenDays = 90

    /** What was used of the day's budget for AI, and how much there is; null: this server does not say. */
    @Volatile var aiUsage: Pair<Int, Int>? = null

    /** The day the account saw "What's new" up to; null: never (then `/config.js` says the day the account was made). */
    @Volatile var newsSeen: String? = null

    /** How often the app asked for the settings (`GET /api/settings`). */
    @Volatile var reads = 0

    /** What the app asked of this server besides reading, as "PATCH /api/settings {…}". */
    val asked: MutableList<String> = ArrayList()

    /** The addresses of the browsers that get notifications. */
    val browsers: MutableList<Pair<String, String>> = arrayListOf(
        "https://push.example/firefox" to "Mozilla/5.0 (X11; Linux x86_64; rv:140.0) Gecko/20100101 Firefox/140.0",
        "https://push.example/safari" to "Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1",
    )

    /** The favourite places (`GET /api/places`), as name to radius; null: this server has none, as the [SampleServer]. */
    @Volatile var places: List<Pair<String, Int>>? = null

    /** False: an account without any phone (it cannot be, with the app asking; for the empty line of the screen). */
    @Volatile var phones = true

    private fun settings() = buildJsonObject {
        put("timeZone", timeZone)
        put("reminderTime", reminderTime)
        put("overdueTime", overdueTime?.let(::JsonPrimitive) ?: JsonNull)
        put("dayReset", dayReset)
        put("weekStart", weekStart)
        put("defaultLocale", "en")
        put("fallbackWebhook", JsonNull)
        put("driveMode", driveMode)
        put("tickmanager", tickmanager)
        put("reviewNewDays", newDays)
        put("reviewSeenDays", seenDays)
        put("celebration", celebration)
        put("newsSeen", newsSeen?.let(::JsonPrimitive) ?: JsonNull)
    }

    private fun config() = buildJsonObject {
        put("timeZone", timeZone)
        put("reminderTime", reminderTime)
        put("dayReset", dayReset)
        put("weekStart", weekStart)
        put("userId", "u1")
        put("userName", "Sam")
        put("driveMode", driveMode)
        put("tickmanager", tickmanager)
        put("celebration", celebration)
        put("newsSeen", newsSeen ?: "2029-06-01")
        put("reviewNewDays", newDays)
        put("reviewSeenDays", seenDays)
    }

    private fun devices() = buildJsonObject {
        put("browsers", buildJsonArray {
            for ((endpoint, agent) in browsers) add(buildJsonObject { put("endpoint", endpoint); put("user_agent", agent); put("created_at", "2029-11-18T09:30:00.000Z") })
        })
        put("phones", buildJsonArray {
            if (phones) {
                add(buildJsonObject {
                    put("key_id", "k-old")
                    put("name", if (nl) "Telefoon van Alex" else "Alex's phone")
                    put("created_at", "2029-06-01T08:00:00.000Z")
                    put("last_used_at", "2029-12-24T18:00:00.000Z")
                    put("status", buildJsonObject {
                        put("name", "Galaxy A55"); put("notifications", false); put("location", "foreground"); put("app_version", "1.15.22"); put("seen_at", "2030-01-08T19:42:00.000Z")
                    })
                })
                add(buildJsonObject {
                    put("key_id", "k-mine")
                    put("name", "Pixel 9 (Tick Next)")
                    put("created_at", "2029-12-01T08:00:00.000Z")
                    put("last_used_at", "2030-01-09T10:10:00.000Z")
                    put("current", true)
                    put("status", buildJsonObject {
                        put("name", "Pixel 9"); put("notifications", true); put("location", "always"); put("app_version", "2.0.0"); put("seen_at", "2030-01-09T10:10:00.000Z")
                    })
                })
                add(buildJsonObject {
                    put("key_id", "k-setup")
                    put("name", JsonNull)
                    put("created_at", "2029-01-01T08:00:00.000Z")
                    put("last_used_at", JsonNull)
                    put("status", JsonNull)
                })
            }
        })
    }

    private val forbidden = HttpResponse(403, """{"error":"Not allowed with this sign-in","key":"err.forbidden","vars":{}}""")

    @Synchronized
    override fun send(request: HttpRequest): HttpResponse {
        if (inner.offline) throw IOException("no network")
        val path = URI(request.url).rawPath
        if (request.method != "GET") asked += request.method + " " + path + " " + request.body.orEmpty()
        return when {
            request.method == "GET" && path == "/api/config" ->
                HttpResponse(200, if (appSettings) """{"vapidPublicKey":"x","testFeatures":[],"appSettings":true}""" else """{"vapidPublicKey":"x","testFeatures":[]}""")
            request.method == "GET" && path == "/config.js" -> HttpResponse(200, "export default " + config() + ";\n")
            request.method == "GET" && path == "/api/settings" -> {
                reads++
                if (appSettings) HttpResponse(200, settings().toString()) else forbidden
            }
            request.method == "PATCH" && path == "/api/settings" -> {
                if (!appSettings || refuseChange) return forbidden
                val body = TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject
                body.text("timeZone")?.let { timeZone = it }
                body.text("reminderTime")?.let { reminderTime = it }
                body.text("dayReset")?.let { dayReset = it }
                body.text("weekStart")?.let { weekStart = it }
                if ("overdueTime" in body) overdueTime = body.text("overdueTime")
                body.text("celebration")?.let { celebration = it }
                (body["driveMode"] as? JsonPrimitive)?.let { driveMode = it.content == "true" }
                (body["tickmanager"] as? JsonPrimitive)?.let { tickmanager = it.content == "true" }
                (body["reviewNewDays"] as? JsonPrimitive)?.let { newDays = it.content.toInt() }
                (body["reviewSeenDays"] as? JsonPrimitive)?.let { seenDays = it.content.toInt() }
                body.text("newsSeen")?.let { newsSeen = it }
                HttpResponse(200, settings().toString())
            }
            aiUsage != null && request.method == "GET" && path == "/api/ai/usage" ->
                HttpResponse(200, """{"used":${aiUsage!!.first},"budget":${aiUsage!!.second},"reset_at":"2030-01-09T23:00:00.000Z"}""")
            places != null && request.method == "GET" && path == "/api/places" -> HttpResponse(200, places.orEmpty().mapIndexed { at, (name, radius) ->
                """{"id":"p$at","name":"$name","lat":52.09,"lng":5.12,"radius":$radius}"""
            }.joinToString(",", "[", "]"))
            request.method == "GET" && path == "/api/devices" -> if (appSettings) HttpResponse(200, devices().toString()) else forbidden
            request.method == "DELETE" && path == "/api/push/subscribe" -> {
                if (refuseChange) return forbidden
                val endpoint = (TickJson.parseToJsonElement(request.body ?: "{}") as JsonObject).text("endpoint")
                browsers.removeAll { it.first == endpoint }
                HttpResponse(200, """{"ok":true}""")
            }
            else -> inner.send(request)
        }
    }
}

/**
 * A [SampleTick] with a [SettingsServer] in front of it: the Tick of the blocks "Time" and "Devices" and the overdue
 * reminder.
 *
 * @param app the login is the key of the app itself; false: an older login, which must log in again to change settings.
 * @param setup what this server is like, before the app asks it anything.
 */
internal class SettingsTick(lang: String = "en", app: Boolean = true, setup: SettingsServer.() -> Unit = {}) {
    lateinit var server: SettingsServer
        private set
    val tick = SampleTick(lang, wrap = { inner -> SettingsServer(inner, lang).also { it.setup(); server = it } }, kind = if (app) Account.KIND_APP else "")

    init {
        // What the app does when the server's answer arrives (TickApp): the features hear what this Tick offers.
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
    }
}

/** The name of the setting [id] that [feature] brings, as its card or row in Settings has it. */
@Composable
internal fun settingTitle(feature: Feature, id: String = feature.id): String =
    stringResource(feature.settings(ServerConfig(flags = mapOf(AccountSettings.SERVER_FLAG to true))).first { it.id == id }.title)
