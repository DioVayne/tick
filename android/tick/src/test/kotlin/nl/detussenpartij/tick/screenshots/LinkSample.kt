package nl.detussenpartij.tick.screenshots

import android.Manifest
import android.content.Context
import android.provider.CalendarContract
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.CalendarTick
import nl.detussenpartij.tick.FakeCalendars
import nl.detussenpartij.tick.LegacyTasks
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver
import java.io.IOException

/**
 * A made-up Tick with linked calendars that come and go ([CalendarTick]), and a phone with the calendars Work, Home and
 * Sports. End with [close].
 *
 * @param unlink the server lets the app remove the calendar of a silent device.
 */
internal class LinkSample(lang: String = "en", unlink: Boolean = true, setup: LinkSample.() -> Unit = {}) : AutoCloseable {
    private val app = RuntimeEnvironment.getApplication()
    private val nl = lang == "nl"
    private fun t(en: String, dutch: String) = if (nl) dutch else en

    val here: String = CalendarTick.HERE
    val calendars = CalendarTick { NOW }
    val workName = t("Work", "Werk")
    val homeName = t("Home", "Thuis")
    val sportsName = t("Sports", "Sport")

    private fun at(title: String, days: Int, hour: Int) = (NOW + (days * 24 + hour) * HOUR).let { Triple(title, it, it + HOUR) }
    val work = listOf(at(t("Dentist", "Tandarts"), 0, 3), at(t("Lunch with Alex", "Lunch met Alex"), 1, 2), at(t("Review", "Functioneringsgesprek"), 5, 1), at(t("Garage", "Garage"), 12, 1))
    val home = listOf(at(t("Swimming", "Zwemmen"), 2, 5), at(t("Doctor", "Huisarts"), 3, 1), at(t("Dinner with Sanne", "Eten met Sanne"), 4, 8))
    private val sports = listOf(at(t("Match", "Wedstrijd"), 4, 2))

    val tick: SampleTick

    /** What is ticked on this phone when the page opens. */
    var ticked = ""

    init {
        setup()
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        val phone = FakeCalendars().calendar(1, workName, "sam@example.com").calendar(2, homeName, "sam@example.com").calendar(3, sportsName, "sam@example.com")
        listOf(work, home, sports).forEachIndexed { i, all -> for ((title, start, end) in all) phone.event(i + 1L, title, start, end) }
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, phone)
        prefs().edit().clear().putString("token", "tick_sample").putString("phoneCals", ticked).putLong("phoneCalsSent", System.currentTimeMillis()).commit()
        app.getSharedPreferences("tick.calendar", Context.MODE_PRIVATE).edit().clear().putString("mode", "agenda").commit()
        tick = SampleTick(lang, wrap = { inner ->
            object : HttpTransport {
                val plan = PlanServer(inner, lang)
                override fun send(request: HttpRequest): HttpResponse {
                    if (inner.offline) throw IOException("no network")
                    calendars.answer(request)?.let { return it }
                    val res = plan.send(request)
                    return if (request.url.endsWith("/config.js")) HttpResponse(res.status, res.body.replaceFirst("{", """{"calendarUnlink":$unlink,"webLogin":true,"appSettings":true,""")) else res
                }
            }
        }, kind = Account.KIND_APP)
        LegacyTasks.override = tick.legacy
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        runBlocking { tick.repo.calendars.refresh() }
        calendars.asked.clear()
    }

    fun prefs() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)

    /** This phone sends the calendar [cal] itself already. */
    fun mine(cal: String, name: String, events: List<Triple<String, Long, Long>>) {
        val made = calendars.link(name, events, key = CalendarTick.ME, device = here, id = "own$cal")
        calendars.feeds -= made
        calendars.feeds += CalendarTick.Feed(made.id, made.key, cal, name, here, "", made.created, made.ok, made.events)
        ticked = if (ticked.isEmpty()) cal else "$ticked,$cal"
    }

    override fun close() {
        LegacyTasks.override = null
        prefs().edit().clear().commit()
    }

    companion object {
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
    }
}
