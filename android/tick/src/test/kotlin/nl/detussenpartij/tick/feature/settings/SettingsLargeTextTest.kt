package nl.detussenpartij.tick.feature.settings

import android.content.res.Configuration
import java.util.Locale
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TextSize
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsPlace
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.screenshots.SettingsTick
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** All of Settings on a small phone (360 dp) with the largest text of the app on top of a phone font of 150%: no text is cut off but the title in the top bar, on purpose (it is on the row that opened the screen, whole). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SettingsLargeTextTest {
    private val everything = ServerConfig(
        testFeatures = setOf("placecheck", "voicetasks"),
        flags = listOf("webLogin", "appSettings", "calendarFeeds", "voiceTasks", "driveMode", "tickmanager", "isAdmin").associateWith { true },
    )

    @Test fun `no text of Settings is cut off with the largest text on a small phone`() {
        val cut = sortedMapOf<String, List<String>>()
        for (lang in listOf("en", "nl")) {
            val tick = SettingsTick(lang).tick
            tick.features.setServerConfig(everything)
            tick.look.change { it.copy(textSize = TextSize.XL) }
            val sections = SettingsBlocks.of(tick.features.enabled(), everything, tick.features.switchedOff())
            val screens = listOf(null) + SettingsBlocks.groups(sections).map(SettingsBlocks::arg) + sections.filter { it.place == SettingsPlace.Page }.map { it.id }
            for (at in screens) {
                val spot = at?.let { SettingsBlocks.find(it, sections) }
                val titles = listOfNotNull(spot?.let { it.section?.takeIf { _ -> it.page }?.title ?: SettingsBlocks.title(it.group) }).map { RuntimeEnvironment.getApplication().createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(lang)) }).getString(it) }
                val stack = BackStack(listOf(Screen.Destination(Dest.SETTINGS, at)))
                appStage(tick, lang, fontScale = 1.5f, width = 360, content = { Shell(tick.features, stack) }) {
                    fun look(name: String) = cut().filterNot { text -> titles.any { text.endsWith(": " + it) } }.let { if (it.isNotEmpty()) cut["$lang $name"] = it }
                    look(at ?: "start")
                    if (at == null) {
                        val search = RuntimeEnvironment.getApplication().getString(R.string.nat_set_search)
                        type(search, "a")
                        look("search")
                        type(search, "xyzzy")
                        look("nothing found")
                    }
                }
            }
        }
        assertEquals(emptyMap<String, List<String>>(), cut)
    }
}
