package nl.detussenpartij.tick.screenshots

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.DatePicker
import nl.detussenpartij.tick.core.pickers.DatePickerState
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.RepeatPicker
import nl.detussenpartij.tick.core.pickers.RepeatPickerState
import nl.detussenpartij.tick.core.pickers.TimePicker
import nl.detussenpartij.tick.core.pickers.TimePickerState
import nl.detussenpartij.tick.core.pickers.UntilPart
import nl.detussenpartij.tick.core.pickers.WhenPicker
import nl.detussenpartij.tick.core.pickers.WhenPickerState
import nl.detussenpartij.tick.core.tasknotes.LocalNotesTexts
import nl.detussenpartij.tick.core.tasknotes.Notes
import nl.detussenpartij.tick.core.tasknotes.NotesState
import nl.detussenpartij.tick.logic.MonthMode
import nl.detussenpartij.tick.logic.RepeatUnit
import nl.detussenpartij.tick.logic.WeekStart
import nl.detussenpartij.tick.ui.EditTexts
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * The building blocks for editing a task (core/pickers and core/tasknotes) in their states: the date picker, the day
 * and time picker with its time grid, the repeat picker with its Custom panel, and the notes; light and dark, in
 * English and Dutch, a few with large text and in a wide window. They have no screen of their own yet, so each stands
 * on an empty page. Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class EditScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))
    private val zone = ZoneId.of("Europe/Amsterdam")

    /** Wednesday 9 January 2030, 11:15 in Amsterdam. */
    private val now = Instant.parse("2030-01-09T10:15:00Z")
    private val today = LocalDate.of(2030, 1, 9)
    private val nine = LocalTime.of(9, 0)

    // ── The date picker ──

    @Test fun `a date with the quick days and dots on days with tasks`() = all("pick-date") {
        val state = DatePickerState(today, WeekStart.MON, LocalDate.of(2030, 1, 14))
        val busy = setOf(9, 11, 14, 22, 23).map { LocalDate.of(2030, 1, it) }.toSet()
        Frame(R.string.dp_title) { DatePicker(state, marked = { it in busy }) }
    }

    @Test fun `a week that starts on Sunday, in a month of six weeks`() = all("pick-date-sunday", nights = listOf(false)) {
        val state = DatePickerState(today, WeekStart.SUN, month = YearMonth.of(2030, 3))
        Frame(R.string.dp_title) { DatePicker(state) }
    }

    // ── A day and a time ──

    @Test fun `a new reminder starts at the next whole hour`() = all("pick-when-new") {
        val state = WhenPickerState.of(null, now, zone, WeekStart.MON, nine)
        Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `a reminder of a repeating task, with its note and Clear`() = all("pick-when-set") {
        val state = WhenPickerState.of(Instant.parse("2030-01-22T18:00:00Z"), now, zone, WeekStart.MON, nine)
        val note = stringResource(EditTexts.pickers.onlyThisTime)
        Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}, note = note) }
    }

    @Test fun `the hours in the place of the month`() = all("pick-when-hours") {
        val state = WhenPickerState.of(Instant.parse("2030-01-22T13:30:00Z"), now, zone, WeekStart.MON, nine).apply { openTime(true) }
        Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `the minutes, with a minute that is not a five`() = all("pick-when-minutes") {
        val state = WhenPickerState.of(Instant.parse("2030-01-22T13:47:00Z"), now, zone, WeekStart.MON, nine).apply {
            openTime(true)
            time.pickHour(14)
        }
        Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `a typed time that is not a time`() = all("pick-when-typed") {
        val state = WhenPickerState.of(null, now, zone, WeekStart.MON, nine).apply {
            openTime(true)
            time.toggleType()
            time.type("25:70")
            time.commit()
        }
        Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `a day and a time with large text`() {
        for (lang in listOf("en", "nl")) shot("pick-when-set", lang, night = false, fontScale = 1.5f) {
            val state = WhenPickerState.of(Instant.parse("2030-01-22T18:00:00Z"), now, zone, WeekStart.MON, nine)
            Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}, note = stringResource(EditTexts.pickers.onlyThisTime)) }
        }
        shot("pick-when-hours", "nl", night = true, fontScale = 1.5f) {
            val state = WhenPickerState.of(null, now, zone, WeekStart.MON, nine).apply { openTime(true) }
            Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
        }
    }

    @Test fun `in a wide window the picker is a dialog`() {
        for (night in listOf(false, true)) shot("pick-when-wide", if (night) "nl" else "en", night, size = "w1280dp-h800dp") {
            val state = WhenPickerState.of(Instant.parse("2030-01-22T18:00:00Z"), now, zone, WeekStart.MON, nine)
            Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
        }
        // A phone on its side: wide but low, so the dialog scrolls.
        shot("pick-when-side", "en", night = false, size = "w891dp-h411dp") {
            val state = WhenPickerState.of(null, now, zone, WeekStart.MON, nine)
            Frame(R.string.dp_title) { WhenPicker(state, onPick = {}, onCancel = {}) }
        }
    }

    @Test fun `the time picker on its own`() = all("pick-time", nights = listOf(false)) {
        Frame(R.string.dp_time) { TimePicker(TimePickerState(LocalTime.of(7, 30))) }
    }

    // ── Repeat ──

    @Test fun `the rhythms of a task that does not repeat`() = all("pick-repeat-none") {
        val state = RepeatPickerState(null, now, now, zone, WeekStart.MON)
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `the rhythm a task has, with its end`() = all("pick-repeat-rule") {
        val state = RepeatPickerState("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE;UNTIL=20300630", now, now, zone, WeekStart.MON)
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `a rhythm per hour whose end time was changed`() = all("pick-repeat-hourly", nights = listOf(false)) {
        val state = RepeatPickerState("FREQ=HOURLY;INTERVAL=2;UNTIL=20300110T180000", now, now, zone, WeekStart.MON).apply { pickUntilTime(LocalTime.of(20, 30)) }
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `custom, every two weeks on three days`() = all("pick-repeat-custom-week") {
        val state = RepeatPickerState("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR", now, now, zone, WeekStart.MON).apply { openCustom() }
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `custom, every month on a weekday until a date`() = all("pick-repeat-custom-month") {
        val state = RepeatPickerState("FREQ=MONTHLY;BYDAY=2WE;UNTIL=20301231", now, now, zone, WeekStart.MON).apply { openCustom() }
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `custom, every half hour until a time`() = all("pick-repeat-custom-minutes", nights = listOf(true)) {
        val state = RepeatPickerState(null, now, now, zone, WeekStart.SUN).apply {
            openCustom()
            pickUnit(RepeatUnit.MINUTE)
            typeInterval("30")
            pickUntilTime(LocalTime.of(17, 30))
        }
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `the end date of a rhythm, not before its first day`() = all("pick-repeat-until", nights = listOf(false)) {
        val state = RepeatPickerState("FREQ=DAILY;UNTIL=20300125", Instant.parse("2030-01-14T08:00:00Z"), now, zone, WeekStart.MON).apply { editUntil(UntilPart.DATE) }
        Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
    }

    @Test fun `repeat with large text`() {
        shot("pick-repeat-rule", "nl", night = false, fontScale = 1.5f) {
            val state = RepeatPickerState("FREQ=MONTHLY;BYDAY=2WE;UNTIL=20300630", now, now, zone, WeekStart.MON)
            Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
        }
        shot("pick-repeat-custom-week", "en", night = true, fontScale = 1.5f) {
            val state = RepeatPickerState("FREQ=WEEKLY;INTERVAL=2;BYDAY=MO,WE,FR;UNTIL=20301231", now, now, zone, WeekStart.MON).apply { openCustom() }
            Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
        }
        shot("pick-repeat-custom-month", "nl", night = false, fontScale = 1.5f) {
            val state = RepeatPickerState(null, now, now, zone, WeekStart.MON).apply {
                openCustom()
                pickUnit(RepeatUnit.MONTH)
                pickMonthMode(MonthMode.WEEKDAY)
            }
            Frame(R.string.rep_repeat) { RepeatPicker(state, onPick = {}, onCancel = {}) }
        }
    }

    // ── Notes ──

    @Test fun `notes with everything in them`() = all("notes-read") {
        Page { Notes(NotesState(NOTES), onChange = {}, onCommit = {}) }
    }

    @Test fun `notes being written`() = all("notes-edit", nights = listOf(false)) {
        Page { Notes(NotesState(RAW).apply { edit() }, onChange = {}, onCommit = {}) }
    }

    @Test fun `no notes yet, and notes that cannot be changed`() = all("notes-empty", nights = listOf(false)) {
        Page {
            Notes(NotesState(""), onChange = {}, onCommit = {})
            Notes(NotesState("- [x] Passport\n- [ ] Tickets\n\nSee [the list](https://example.com)."), onChange = {}, onCommit = {}, readOnly = true)
        }
    }

    @Test fun `notes with large text`() = shot("notes-read", "en", night = true, fontScale = 1.5f) {
        Page { Notes(NotesState(NOTES), onChange = {}, onCommit = {}) }
    }

    /** A picker on an empty page, in the frame it gets in the app: a sheet, or a dialog in a wide window. */
    @Composable
    private fun Frame(title: Int, content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(TickTheme.colors.bg)) {
            PickerFrame(stringResource(title), onDismiss = {}) { content() }
        }
    }

    /** The notes on the card they will stand on in the detail panel, which scrolls: notes longer than the window are not squeezed. */
    @Composable
    private fun Page(content: @Composable () -> Unit) {
        Column(Modifier.fillMaxSize().background(TickTheme.colors.bg).safeDrawingPadding().verticalScroll(rememberScrollState()).padding(TickTheme.spacing.page)) {
            Text(stringResource(R.string.detail_description), style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(bottom = TickTheme.spacing.pad))
            Column(Modifier.fillMaxWidth().clip(TickTheme.shapes.card).background(TickTheme.colors.card).padding(horizontal = 12.dp, vertical = 4.dp)) { content() }
        }
    }

    private fun all(name: String, nights: List<Boolean> = listOf(false, true), content: @Composable () -> Unit) {
        for (lang in listOf("en", "nl")) for (night in nights) shot(name, lang, night, content = content)
    }

    /**
     * One screen to a PNG, as `shot` in ScreenshotTest does it (a recomposer of this test with frames the test sends
     * itself; nothing moves), but without the app's data: these parts only need their texts.
     *
     * @param size the window, as resource qualifiers; a phone by default.
     */
    private fun shot(name: String, lang: String, night: Boolean, fontScale: Float = 1f, size: String = "w411dp-h891dp", content: @Composable () -> Unit) {
        dir.mkdirs()
        RuntimeEnvironment.setQualifiers("+$lang-$size-${if (night) "night" else "notnight"}-420dpi")
        // With -PlargeText: the largest text, into its own folder, with a list of what does not fit (LargeText).
        RuntimeEnvironment.setFontScale(LargeText.fontScale(fontScale))
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        var frame = 0L
        fun settle() = repeat(15) {
            Snapshot.sendApplyNotifications()
            frame += 16_000_000
            frames.sendFrame(frame)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            Thread.sleep(2)
        }
        try {
            val activity = controller.get()
            activity.setContent(recomposer) {
                TickTheme(textSize = LargeText.size) {
                    CompositionLocalProvider(
                        LocalMotion provides false,
                        LocalPickerTexts provides EditTexts.pickers,
                        LocalRepeatTexts provides EditTexts.repeat,
                        LocalNotesTexts provides EditTexts.notes,
                        content = content,
                    )
                }
            }
            settle()
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            val file = "$name-$lang-${if (night) "dark" else "light"}$font.png"
            activity.window.decorView.captureRoboImage(File(LargeText.dir(dir), file))
            if (LargeText.on) LargeText.report(File(LargeText.dir(dir), LargeText.REPORT), file, activity.window.decorView)
        } finally {
            controller.pause().stop().destroy()
            recomposer.cancel()
            scope.cancel()
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    private companion object {
        /** Every element the notes can show. No real names or places. */
        val NOTES = """
            # Trip to the coast
            Leave **before nine**, *weather permitting*. The ~~bus~~ train goes from platform `4b`.
            Book at [the railway site](https://example.com/tickets) or [mail Sam](mailto:sam@example.com).
            Map: https://example.com/map

            ## Pack
            - [x] Passport
            - [ ] Tickets
              - [ ] print them
            - [x] ~~Umbrella~~
            - Sun cream

            ### On the way
            1. Coffee at the station
            2. Call Alex when we arrive

            > Sanne said: bring a jumper,
            > it gets cold in the evening.

            ```
            wifi: guest
            code: 1234 5678
            ```

            ---
            Back on Sunday.
        """.trimIndent()

        /** The same kind of text as it is typed. */
        val RAW = """
            # Trip to the coast
            Leave **before nine**.

            - [x] Passport
            - [ ] Tickets
        """.trimIndent()
    }
}
