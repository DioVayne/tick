package nl.detussenpartij.tick.feature.settings

import android.Manifest
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsGroup
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.screenshots.SettingsServer
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.appStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The page "AI features" of Settings: a switch for each, what they need, and the budget of today without tokens. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AiSettingsTest {
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().let { if (args.isEmpty()) it.getString(id) else it.getString(id, *args) }

    private val today = Screen.Destination(Dest.TODAY)
    private val start = Screen.Destination(Dest.SETTINGS)
    private val page = Screen.Destination(Dest.SETTINGS, SettingsBlocks.arg(SettingsGroup.Ai))
    private val flags = listOf("webLogin", "appSettings", "voiceTasks", "makeSmaller", "aiDuration", "aiManager", "tickmanager")
    private val four = if (BuildConfig.PLAY_STORE) 3 else 4

    private fun app(lang: String, vararg screens: Screen, setup: SettingsServer.() -> Unit = {}, off: Set<String> = emptySet(), act: AppStage.(SettingsTick) -> Unit) {
        val sample = SettingsTick(lang, setup = setup)
        for (id in off) sample.tick.features.context.user.set(id, false)
        sample.tick.features.setServerConfig(ServerConfig(testFeatures = setOf("voicetasks"), flags = flags.associateWith { it != "tickmanager" || sample.server.tickmanager }))
        val stack = BackStack(screens.toList())
        appStage(sample.tick, lang, dialogs = true, content = { Shell(sample.tick.features, stack) }) { act(sample) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach(flow)

    @Test fun `the budget is a part of the day, never a number of tokens`() = both { lang ->
        for ((usage, says) in listOf(
            (8_400 to 40_000) to { s(R.string.nat_ai_used, 21) },
            (0 to 40_000) to { s(R.string.nat_ai_used, 0) },
            (10 to 40_000) to { s(R.string.nat_ai_used_little) },
            (40_000 to 40_000) to { s(R.string.nat_ai_used, 100) },
            (90_000 to 40_000) to { s(R.string.nat_ai_used, 100) },
            (10 to 0) to { s(R.string.nat_ai_no_limit) },
        )) app(lang, today, page, setup = { aiUsage = usage }) {
            until("$lang $usage: ${all()}") { has(says()) }
            assertEquals("when it is full again", usage.second > 0, all().any { "00:00" in it })
            assertEquals("used up is said in words", usage.second in 1..usage.first, all().any { s(R.string.ai_used_up) in it })
            assertFalse("${all()}", all().any { "token" in it.lowercase() || "8,400" in it || "8.400" in it })
        }
    }

    @Test fun `without an answer about the budget it says so`() = both { lang ->
        app(lang, today, page) { until("${all()}") { has(s(R.string.ai_usage_unknown)) } }
        app(lang, today, page, setup = { aiUsage = 1 to 2 }) { it.tick.server.offline = true }
    }

    @Test fun `the start screen says how many are on, and each is switched on this phone only`() = both { lang ->
        app(lang, today, start) { sample ->
            assertTrue(all().toString(), has(s(R.string.nat_ai_on, four)))
            click(s(R.string.nat_web_ai))
            click(s(R.string.ai_f_smaller))
            assertFalse(sample.tick.features.isEnabled("makesmaller"))
            assertEquals(false, switchedOn(s(R.string.ai_f_smaller)))
            assertEquals("not on the account", emptyList<String>(), sample.server.asked.filter { it.startsWith("PATCH") })
            back()
            assertTrue(all().toString(), has(s(R.string.nat_ai_on, four - 1)))
        }
        app(lang, today, start, off = setOf("voice", "makesmaller", "aiduration", "aimanager")) {
            val at = all().indexOf(s(R.string.nat_web_ai))
            assertEquals(s(R.string.nat_now_off), all()[at + 1])
            click(s(R.string.nat_web_ai))
            click(s(R.string.ai_f_smaller))
            assertEquals("off can be put on again here", true, switchedOn(s(R.string.ai_f_smaller)))
        }
    }

    @Test fun `tidying up with AI rests while Tidy up is off, for the account or on this phone, and keeps its choice`() = both { lang ->
        for (place in listOf("account", "phone")) app(lang, today, page, setup = { tickmanager = place != "account" }, off = if (place == "phone") setOf("manager") else emptySet()) { sample ->
            val name = s(R.string.ai_f_manager)
            assertTrue("$place: ${all()}", has(s(R.string.nat_ai_needs_tidy)) && !canClick(name))
            assertEquals(false, switchedOn(name))
            assertTrue("what was chosen stays", sample.tick.features.isEnabled("aimanager"))
            back()
        }
        app(lang, today, page) { assertTrue(all().toString(), !has(s(R.string.nat_ai_needs_tidy)) && switchedOn(s(R.string.ai_f_manager)) == true) }
    }

    @Test fun `speaking says when the microphone is not allowed, a tap on that asks, and the switch still turns it off`() {
        assumeFalse("not in the Google Play app", BuildConfig.PLAY_STORE)
        both { lang ->
            app(lang, today, page) { sample ->
                val name = s(R.string.voice_button)
                val needs = s(R.string.nat_feature_needs, s(R.string.nat_phone_perm_microphone))
                assertTrue(all().toString(), has(needs) && canClick(needs))
                click(needs)
                assertTrue("the tap on the words changes nothing", sample.tick.features.isEnabled("voice"))
                click(name, last = true)
                assertFalse(sample.tick.features.isEnabled("voice"))
                assertFalse("off it needs nothing: ${all()}", has(needs))
            }
            shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO)
            app(lang, today, page) { assertTrue(all().toString(), has(s(R.string.ai_f_voice_note)) && !has(s(R.string.nat_feature_needs, s(R.string.nat_phone_perm_microphone)))) }
            shadowOf(RuntimeEnvironment.getApplication()).denyPermissions(Manifest.permission.RECORD_AUDIO)
        }
    }
}
