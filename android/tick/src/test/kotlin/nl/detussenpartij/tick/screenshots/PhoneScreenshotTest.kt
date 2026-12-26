package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.PhoneCalRow
import nl.detussenpartij.tick.LegacyPhone.PhoneCalState
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.PhoneCheckRow
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskTimes
import nl.detussenpartij.tick.feature.phone.PhoneFeature
import nl.detussenpartij.tick.feature.phone.PhoneNoticeContent
import nl.detussenpartij.tick.feature.phone.PhoneScreenContent
import nl.detussenpartij.tick.feature.phone.SyncSettingsContent
import nl.detussenpartij.tick.feature.phonecal.PhoneCalFeature
import nl.detussenpartij.tick.feature.phonecal.PhoneCalSettingsContent
import nl.detussenpartij.tick.feature.updates.UpdatesFeature
import nl.detussenpartij.tick.feature.updates.UpdatesSettingsContent
import nl.detussenpartij.tick.feature.voice.VoiceFeature
import nl.detussenpartij.tick.ui.Screen
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Instant
import java.time.ZoneId

/**
 * Milestone 4C drawn to PNG files: the screen "What the phone must allow" (in the app's shell as it opens, and whole, in a
 * state where every kind of line is to be seen), the block "Calendars on this phone" of Settings in its states, and
 * the small blocks of the phone, voice add and the update check. For people to look at; see [ScreenshotTest] for how
 * to run it.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class PhoneScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val shots = ScreenshotTest()
    private val looks = listOf("en" to false, "en" to true, "nl" to false, "nl" to true)

    // ---------- what the phone must allow, and refreshing ----------

    @Test fun `the phone screen in the app, as the shortcut opens it`() {
        val stack = arrayOf(Screen.Destination(Dest.TODAY), Screen.Destination(Dest.SETTINGS), Screen.Destination(LegacyPhone.SCREEN))
        shots.shell("phone-shell", "nl", false, *stack)
        shots.shell("phone-shell", "en", true, *stack)
    }

    private val checks = listOf(
        PhoneCheckRow(PhoneCheck.NOTIFICATIONS, true),
        PhoneCheckRow(PhoneCheck.EXACT_ALARMS, true),
        PhoneCheckRow(PhoneCheck.LOCATION, true),
        PhoneCheckRow(PhoneCheck.LOCATION_ALWAYS, false),
        PhoneCheckRow(PhoneCheck.ACTIVITY, true),
        PhoneCheckRow(PhoneCheck.CALENDAR, false),
        PhoneCheckRow(PhoneCheck.MICROPHONE, true),
        PhoneCheckRow(PhoneCheck.BATTERY, true),
    )

    @Test fun `the phone screen, whole, with something still to allow`() {
        for ((lang, night) in looks) capture("phone", lang, night, height = 1100) { PhoneScreenContent(checks) {} }
        capture("phone", "nl", false, height = 1700, fontScale = 1.5f) { PhoneScreenContent(checks) {} }
    }

    @Test fun `the phone screen when all is well, in the Google Play app`() {
        val play = listOf(PhoneCheck.NOTIFICATIONS, PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.LOCATION_ALWAYS, PhoneCheck.CALENDAR).map { PhoneCheckRow(it, true) }
        for ((lang, night) in listOf("en" to false, "nl" to true)) capture("phone-ok", lang, night, height = 700) { PhoneScreenContent(play) {} }
    }

    @Test fun `the warning on the start screen of Settings - one thing and more things`() {
        for ((lang, night) in looks) capture("phone-notice", lang, night, height = 620) { Warnings() }
        capture("phone-notice", "nl", false, height = 960, fontScale = 1.5f) { Warnings() }
    }

    @Composable private fun Warnings() {
        Column(Modifier.padding(TickTheme.spacing.page), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.page)) {
            PhoneNoticeContent(listOf(PhoneCheck.LOCATION_ALWAYS), onAllow = {}, onLeave = {}, onOpen = {})
            PhoneNoticeContent(listOf(PhoneCheck.BATTERY), onAllow = {}, onLeave = {}, onOpen = {})
            PhoneNoticeContent(listOf(PhoneCheck.EXACT_ALARMS, PhoneCheck.LOCATION, PhoneCheck.BATTERY), onAllow = {}, onLeave = {}, onOpen = {})
        }
    }

    @Test fun `refreshing - when the last round failed, and when all is sent`() {
        for ((lang, night) in looks) capture("sync", lang, night) {
            val last = TaskTimes(ZoneId.of("Europe/Amsterdam"), lang).full(Instant.ofEpochMilli(NOW))
            Block(settingTitle(PhoneFeature, "sync")) {
                Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) {
                    SyncSettingsContent(last, waiting = 2, problem = stringResource(R.string.nat_sync_failed, stringResource(R.string.nat_error_offline)), onRefresh = {})
                }
            }
            Block(settingTitle(PhoneFeature, "sync")) {
                Column(verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) { SyncSettingsContent(last, waiting = 0, problem = null, onRefresh = {}) }
            }
        }
    }

    // ---------- "Calendars on this phone" ----------

    @Test fun `calendars on this phone, before the phone allows it and with calendars ticked`() {
        for ((lang, night) in looks) capture("phonecal", lang, night) { Calendars(lang) }
        capture("phonecal", "nl", false, height = 1500, fontScale = 1.5f) { Calendars("nl") }
    }

    @Composable private fun Calendars(lang: String) {
        val nl = lang == "nl"
        val title = settingTitle(PhoneCalFeature)
        Block(title) { PhoneCalSettingsContent(PhoneCalState(permitted = false, rows = emptyList(), status = ""), sending = false, onAllow = {}, onToggle = { _, _ -> }) }
        Block(title) {
            PhoneCalSettingsContent(
                state = PhoneCalState(
                    permitted = true,
                    rows = listOf(
                        PhoneCalRow("1", if (nl) "Werk (sam@example.com)" else "Work (sam@example.com)", true),
                        PhoneCalRow("2", if (nl) "Thuis (sam@example.com)" else "Home (sam@example.com)", true),
                        PhoneCalRow("3", if (nl) "Feestdagen in Nederland" else "Holidays in the Netherlands", false),
                        PhoneCalRow("4", if (nl) "Verjaardagen (Samsung-agenda op deze telefoon)" else "Birthdays (Samsung calendar on this phone)", false),
                    ),
                    status = stringResource(R.string.nat_phonecal_status_on_many, "2", if (nl) "wo 10:15" else "Wed 10:15"),
                ),
                sending = false, onAllow = {}, onToggle = { _, _ -> },
            )
        }
    }

    @Test fun `calendars on this phone, while sending, when it failed and without calendars`() {
        for ((lang, night) in listOf("en" to false, "nl" to true)) capture("phonecal-more", lang, night, height = 1300) {
            val title = settingTitle(PhoneCalFeature)
            val one = listOf(PhoneCalRow("1", if (lang == "nl") "Werk (sam@example.com)" else "Work (sam@example.com)", true))
            Block(title) { PhoneCalSettingsContent(PhoneCalState(true, one, ""), sending = true, onAllow = {}, onToggle = { _, _ -> }) }
            Block(title) {
                PhoneCalSettingsContent(
                    PhoneCalState(true, one, stringResource(R.string.nat_phonecal_error_send, stringResource(R.string.nat_error_offline))),
                    sending = false, onAllow = {}, onToggle = { _, _ -> },
                )
            }
            Block(title) { PhoneCalSettingsContent(PhoneCalState(true, emptyList(), ""), sending = false, onAllow = {}, onToggle = { _, _ -> }) }
            Block(title) {
                PhoneCalSettingsContent(PhoneCalState(false, emptyList(), stringResource(R.string.nat_phonecal_error_permission)), sending = false, onAllow = {}, onToggle = { _, _ -> })
            }
        }
    }

    // ---------- the small blocks ----------

    @Test fun `speaking tasks and the update check in Settings`() {
        for ((lang, night) in looks) capture("phone-blocks", lang, night) {
            Block(settingTitle(VoiceFeature)) { VoiceFeature.settings(ServerConfig.NONE).single().content() }
            Block(settingTitle(UpdatesFeature)) { UpdatesSettingsContent(said = stringResource(R.string.nat_update_latest, "2.0.0"), onCheck = {}) }
        }
    }

    // ---------- how these are drawn ----------

    /** A block as the Settings screen draws one: its title, then its content on a card. */
    @Composable private fun Block(title: String, content: @Composable () -> Unit) {
        Column(
            Modifier.fillMaxWidth().padding(TickTheme.spacing.page),
            verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.pad),
        ) {
            Text(title, style = TickTheme.type.heading, color = TickTheme.colors.text)
            Column(Modifier.fillMaxWidth().background(TickTheme.colors.fill, TickTheme.shapes.card).padding(TickTheme.spacing.block)) { content() }
        }
    }

    private fun capture(name: String, lang: String, night: Boolean, height: Int = 891, fontScale: Float = 1f, content: @Composable () -> Unit) {
        dir.mkdirs()
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h${height}dp-${if (night) "night" else "notnight"}-420dpi")
        // With -PlargeText: the largest text, into its own folder (LargeText).
        RuntimeEnvironment.setFontScale(LargeText.fontScale(fontScale))
        val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
        try {
            captureRoboImage(File(LargeText.dir(dir), "$name-$lang-${if (night) "dark" else "light"}$font.png")) {
                TickTheme(textSize = LargeText.size) {
                    Column(Modifier.fillMaxWidth().background(TickTheme.colors.bg)) { content() }
                }
            }
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
