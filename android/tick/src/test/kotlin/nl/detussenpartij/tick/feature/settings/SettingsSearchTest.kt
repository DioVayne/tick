package nl.detussenpartij.tick.feature.settings

import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.ui.FeatureList
import nl.detussenpartij.tick.core.feature.FeatureRegistry
import nl.detussenpartij.tick.core.feature.MemoryUserSwitches
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.feature.updates.UpdatesFeature
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The search of Settings on the app's real sections and texts: by name and by everyday words, in both languages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SettingsSearchTest {
    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "driveMode", "isAdmin").associateWith { true },
    )

    private fun entries(lang: String, server: ServerConfig = everything, off: Set<String> = emptySet(), playStore: Boolean = BuildConfig.PLAY_STORE): List<SettingsEntry> {
        RuntimeEnvironment.setQualifiers("+$lang")
        val context = RuntimeEnvironment.getApplication()
        val registry = FeatureRegistry(FeatureList.all, FeatureList.buildFlags(playStore), MemoryUserSwitches(off)).also { it.setServerConfig(server) }
        val features = registry.enabled() + listOfNotNull(UpdatesFeature.takeIf { !playStore })
        return SettingsSearch.entries(SettingsBlocks.of(features, server), emptyList(), context::getString, SettingsSearch.everyLanguage(context))
    }

    private fun List<SettingsEntry>.ids(query: String) = SettingsSearch.find(query, this).map { it.id }

    @Test fun `everything is found by the name it has, in either language, whatever language the app is in`() {
        val names = listOf("en", "nl").associateWith { lang -> entries(lang).associate { it.id to it.name } }
        for (lang in listOf("en", "nl")) {
            val entries = entries(lang)
            for (from in listOf("en", "nl")) for ((id, name) in names.getValue(from)) assertTrue("$lang app, \"$name\" ($from) finds $id: ${entries.ids(name)}", id in entries.ids(name))
        }
    }

    @Test fun `every setting has everyday words in both languages`() {
        for (lang in listOf("en", "nl")) {
            RuntimeEnvironment.setQualifiers("+$lang")
            val context = RuntimeEnvironment.getApplication()
            for (find in SettingsBlocks.of(FeatureList.all, everything).flatMap { it.finds }) {
                val words = context.getString(find.words)
                assertTrue("${find.id} ($lang): \"$words\"", words.split(' ').size >= 2 && SettingsSearch.plain(words).isNotEmpty())
            }
        }
    }

    /** What a person might type, and where it must lead. */
    private val words = listOf(
        "dark" to "display.theme", "donker" to "display.theme", "nachtmodus" to "display.theme", "retro" to "display.palette",
        "bigger" to "display.font", "bril" to "display.font", "lettergrootte" to "display.font", "dutch" to "display.language", "vertalen" to "display.language",
        "geluid" to "reminders", "test notification" to "reminders", "te laat" to "overdue", "standaard tijd" to "remindertime",
        "gps" to "places", "aankomen" to "places", "car" to "drive", "fiets" to "road", "werkt niet" to "nonotice", "missing" to "nonotice",
        "confetti" to "celebrate", "microphone" to "voice", "inspreken" to "voice", "delen" to "quickadd", "beginscherm" to "widget", "tickmanager" to "manager",
        "outlook" to "phonecal", "ics" to "web.calendar", "zondag" to "timeprefs.week", "clock" to "timeprefs.zone", "middernacht" to "timeprefs.reset",
        "wachtwoord" to "web.account", "password" to "web.account", "backup" to "web.data", "back-up" to "web.data", "verhuizen" to "web.data", "tablet" to "devices",
        "uitloggen" to "logout", "sign out" to "logout", "version" to "about", "nieuws" to "news", "handleiding" to "help",
        "permission" to "phone", "toestemming" to "phone", "accu" to "battery", "logboek" to "geolog", "synchroniseren" to "sync", "proef" to "placecheck",
        "smart home" to "web.hatrigger", "zapier" to "web.advanced", "claude" to "web.advanced", "tegoed" to "ai", "functies" to "features", "bijwerken" to "updates", "beheerder" to "web.admin",
    )

    @Test fun `everyday words lead there, in both languages of the app`() {
        for (lang in listOf("en", "nl")) {
            val entries = entries(lang)
            for ((query, id) in words) {
                if (BuildConfig.PLAY_STORE && id in listOf("road", "voice", "ai", "updates")) continue
                assertTrue("$lang: \"$query\" finds $id: ${entries.ids(query)}", id in entries.ids(query))
            }
        }
    }

    @Test fun `capitals, accents and half a word do not matter, and every word counts`() {
        val entries = entries("nl")
        assertEquals("display.theme", entries.ids("DÓNKER").first())
        assertTrue("display.font" in entries.ids("  letterg "))
        assertTrue("web.calendar" in entries.ids("agenda adres"))
        assertFalse("not every word is there", "phonecal" in entries.ids("agenda wachtwoord"))
        assertTrue("agenda's and agendas are the same", "phonecal" in entries.ids("agendas"))
        assertEquals(emptyList<String>(), entries.ids("   "))
        assertEquals(emptyList<String>(), entries.ids("xyzzy"))
        assertEquals(emptyList<String>(), entries.ids("'"))
    }

    @Test fun `what has it in its name comes before what is found by another word, and groups are found too`() {
        val entries = entries("nl")
        assertEquals("devices", entries.ids("apparaten").first { it != "group-account" })
        val battery = entries.ids("batterij")
        assertEquals(battery.toString(), "battery", battery.first())
        assertEquals("group-advanced", entries.ids("geavanceerd").first())
    }

    @Test fun `a setting that is not on this Tick, or was switched off, is not found`() {
        val plain = entries("nl", ServerConfig(flags = mapOf("webLogin" to true)))
        for (query in listOf("beheerder", "tegoed", "outlook", "proef", "zondag", "tablet")) assertEquals(query, emptyList<String>(), plain.ids(query).filterNot { it == "help" })
        assertFalse("places" in entries("nl", off = setOf("places")).ids("gps"))
    }

    @Test fun `what is not in the Google Play build is not found there`() {
        val play = entries("nl", playStore = true)
        assertFalse("voice" in play.ids("inspreken") || "road" in play.ids("fiets") || "updates" in play.ids("bijwerken"))
        assumeFalse(BuildConfig.PLAY_STORE)
        val general = entries("nl")
        assertTrue("voice" in general.ids("inspreken") && "road" in general.ids("fiets") && "updates" in general.ids("bijwerken"))
    }
}
