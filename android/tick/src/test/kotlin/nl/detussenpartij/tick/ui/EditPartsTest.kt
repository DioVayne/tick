package nl.detussenpartij.tick.ui

import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.design.LocalMotion
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.DatePicker
import nl.detussenpartij.tick.core.pickers.DatePickerState
import nl.detussenpartij.tick.core.pickers.LocalPickerTexts
import nl.detussenpartij.tick.core.pickers.LocalRepeatTexts
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.pickers.RepeatPage
import nl.detussenpartij.tick.core.pickers.RepeatPicker
import nl.detussenpartij.tick.core.pickers.RepeatPickerState
import nl.detussenpartij.tick.core.pickers.RepeatText
import nl.detussenpartij.tick.core.pickers.TimeTab
import nl.detussenpartij.tick.core.pickers.UntilPart
import nl.detussenpartij.tick.core.pickers.WhenPicker
import nl.detussenpartij.tick.core.pickers.WhenPickerState
import nl.detussenpartij.tick.core.tasknotes.LocalNotesTexts
import nl.detussenpartij.tick.core.tasknotes.Notes
import nl.detussenpartij.tick.core.tasknotes.NotesState
import nl.detussenpartij.tick.logic.Repeat
import nl.detussenpartij.tick.logic.WeekStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

/**
 * The building blocks for editing a task on a (Robolectric) screen, with the app's real texts: what a tap and back do
 * in the date, time and repeat pickers and in the notes, and the sentences of a repeat rule in both languages. What
 * the state holders decide is tested without a screen in `:core`; how it all looks in EditScreenshotTest.
 *
 * A tap here is the action a screen reader would do on the element with that name: it finds the element by what it
 * says, so the test also holds the pickers to their labels.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class EditPartsTest {
    private val zone = ZoneId.of("Europe/Amsterdam")

    /** Wednesday 9 January 2030, 11:15 in Amsterdam. */
    private val now = Instant.parse("2030-01-09T10:15:00Z")
    private val today = LocalDate.of(2030, 1, 9)

    // ── The date picker ──

    @Test fun `a tap on a day, a quick day and the arrows`() {
        val state = DatePickerState(today, WeekStart.MON)
        val picked = mutableListOf<LocalDate>()
        stage({ DatePicker(state, onPick = { picked += it }) }) {
            click("Friday 18 January 2030")
            assertEquals(LocalDate.of(2030, 1, 18), state.selected)
            click("Next month")
            click("Next month")
            assertEquals(YearMonth.of(2030, 3), state.month)
            // The pages followed the arrows: the days of March are on the screen, those of January are not.
            assertTrue(has("Sunday 31 March 2030"))
            assertFalse(has("Friday 18 January 2030"))
            click("Previous month")
            assertEquals(YearMonth.of(2030, 2), state.month)
            click("Thursday 28 February 2030")
            click("Tomorrow")
            assertEquals(LocalDate.of(2030, 1, 10), state.selected)
            assertEquals(YearMonth.of(2030, 1), state.month)
            assertTrue(has("Wednesday 9 January 2030, Today"))
        }
        assertEquals(listOf(LocalDate.of(2030, 1, 18), LocalDate.of(2030, 2, 28), LocalDate.of(2030, 1, 10)), picked)
    }

    @Test fun `a day before the first day allowed does nothing`() {
        val state = DatePickerState(today, WeekStart.MON, min = LocalDate.of(2030, 1, 14))
        stage({ DatePicker(state, quick = false) }) {
            assertFalse(canClick("Tuesday 8 January 2030"))
            assertFalse(has("Tomorrow"))
            click("Monday 14 January 2030")
            assertEquals(LocalDate.of(2030, 1, 14), state.selected)
        }
    }

    @Test fun `the date picker speaks Dutch`() {
        val state = DatePickerState(today, WeekStart.MON)
        stage({ DatePicker(state, marked = { it.dayOfMonth == 11 }, markedLabel = "taken") }, lang = "nl") {
            click("Volgende maand")
            assertEquals(YearMonth.of(2030, 2), state.month)
            click("Vorige maand")
            assertTrue(has("woensdag 9 januari 2030, Vandaag"))
            // A day with a dot says so.
            click("vrijdag 11 januari 2030, taken")
            assertEquals(LocalDate.of(2030, 1, 11), state.selected)
            click("Volgende week")
            assertEquals(LocalDate.of(2030, 1, 14), state.selected)
        }
    }

    // ── A day and a time ──

    @Test fun `a day, an hour and the minutes give a moment`() {
        val state = WhenPickerState.of(null, now, zone, WeekStart.MON, LocalTime.of(9, 0))
        val picked = mutableListOf<Instant?>()
        var cancelled = 0
        stage({ WhenPicker(state, onPick = { picked += it }, onCancel = { cancelled++ }) }) {
            // Nothing to clear in a picker that opened without a moment.
            assertFalse(has("Clear"))
            click("Thursday 17 January 2030")
            click("Time")
            assertTrue(state.timeOpen)
            click("18 o’clock")
            assertEquals(TimeTab.MINUTE, state.time.tab)
            click("18:45")
            click("Back to the calendar")
            assertFalse(state.timeOpen)
            click("Done")
            click("Cancel")
        }
        assertEquals(listOf<Instant?>(Instant.parse("2030-01-17T17:45:00Z")), picked)
        assertEquals(1, cancelled)
    }

    @Test fun `back leaves the time grid first, and then the picker`() {
        val state = WhenPickerState.of(Instant.parse("2030-01-22T18:00:00Z"), now, zone, WeekStart.MON, LocalTime.of(9, 0))
        val picked = mutableListOf<Instant?>()
        var dismissed = 0
        stage({ Box(Modifier.fillMaxSize()) { PickerFrame("Pick a date", onDismiss = { dismissed++ }) { WhenPicker(state, onPick = { picked += it }, onCancel = {}) } } }) {
            click("Time")
            assertTrue(state.timeOpen)
            back()
            assertFalse(state.timeOpen)
            assertEquals(0, dismissed)
            back()
            assertEquals(1, dismissed)
            // A quick time, and Clear for a picker that opened with a moment.
            click("09:00")
            assertEquals(LocalTime.of(9, 0), state.time.time)
            click("Clear")
        }
        assertEquals(listOf<Instant?>(null), picked)
    }

    @Test fun `Today with a time that has passed moves to the next whole hour`() {
        val state = WhenPickerState.of(Instant.parse("2030-01-22T07:00:00Z"), now, zone, WeekStart.MON, LocalTime.of(9, 0))
        val picked = mutableListOf<Instant?>()
        stage({ WhenPicker(state, onPick = { picked += it }, onCancel = {}) }) {
            click("Today")
            assertEquals(LocalTime.of(12, 0), state.time.time)
            click("Done")
        }
        assertEquals(listOf<Instant?>(Instant.parse("2030-01-09T11:00:00Z")), picked)
    }

    // ── Repeat ──

    @Test fun `a quick rhythm, and none`() {
        val state = RepeatPickerState("FREQ=DAILY;UNTIL=20301231", now, now, zone, WeekStart.MON)
        val picked = mutableListOf<String?>()
        var cancelled = 0
        stage({ RepeatPicker(state, onPick = { picked += it }, onCancel = { cancelled++ }) }) {
            click("Every 2 weeks on Wednesday")
            click("Every month on the 2nd Wednesday")
            click("Does not repeat")
            click("Cancel")
        }
        // A quick choice keeps the end of the rhythm there is.
        assertEquals(listOf("FREQ=WEEKLY;INTERVAL=2;BYDAY=WE;UNTIL=20301231", "FREQ=MONTHLY;BYDAY=2WE;UNTIL=20301231", null), picked)
        assertEquals(1, cancelled)
    }

    @Test fun `a custom rhythm with weekdays and an end date`() {
        val state = RepeatPickerState(null, now, now, zone, WeekStart.MON)
        val picked = mutableListOf<String?>()
        var dismissed = 0
        stage({ Box(Modifier.fillMaxSize()) { PickerFrame("Repeat", onDismiss = { dismissed++ }) { RepeatPicker(state, onPick = { picked += it }, onCancel = {}) } } }) {
            click("Custom…")
            assertEquals(RepeatPage.CUSTOM, state.page)
            click("Monday")
            click("Friday")
            // The last day that is on stays on.
            click("Wednesday")
            assertEquals(setOf(DayOfWeek.MONDAY, DayOfWeek.FRIDAY), state.days)
            click("Pick a date")
            assertEquals(UntilPart.DATE, state.editing)
            // Back from the end date is back to the panel, not out of the picker.
            back()
            assertNull(state.editing)
            assertEquals(RepeatPage.CUSTOM, state.page)
            click("Pick a date")
            assertFalse(canClick("Tuesday 8 January 2030"))
            click("Thursday 31 January 2030")
            assertNull(state.editing)
            click("Done")
            // And back from the panel is back to the list, then out.
            back()
            assertEquals(RepeatPage.LIST, state.page)
            assertEquals(0, dismissed)
            back()
            assertEquals(1, dismissed)
        }
        assertEquals(listOf<String?>("FREQ=WEEKLY;BYDAY=MO,FR;UNTIL=20300131"), picked)
    }

    @Test fun `the end of the rhythm there is, changed in the list`() {
        val state = RepeatPickerState("FREQ=WEEKLY;BYDAY=WE;UNTIL=20300630", now, now, zone, WeekStart.MON)
        val picked = mutableListOf<String?>()
        stage({ RepeatPicker(state, onPick = { picked += it }, onCancel = {}) }) {
            click("Clear: Until")
        }
        assertEquals(listOf<String?>("FREQ=WEEKLY;BYDAY=WE"), picked)
    }

    // ── Notes ──

    @Test fun `a box ticks its line, a tap opens the field, and Done saves`() {
        val state = NotesState("Pack\n\n- [ ] Passport\n- [x] Tickets")
        val changed = mutableListOf<String>()
        val saved = mutableListOf<String>()
        stage({ Notes(state, onChange = { changed += it }, onCommit = { saved += it }) }) {
            click("Passport")
            assertEquals("Pack\n\n- [x] Passport\n- [x] Tickets", state.text)
            click("Tickets")
            assertFalse(state.editing)
            // Anywhere else on the notes: the field.
            clickAction("Change")
            assertTrue(state.editing)
            assertTrue(has("Description"))
            type("Description", "Pack\n\n- [x] Passport\n- [ ] Tickets\n- [ ] Jumper")
            click("Done")
            assertFalse(state.editing)
        }
        assertEquals(listOf("Pack\n\n- [x] Passport\n- [ ] Tickets\n- [ ] Jumper"), changed)
        assertEquals(listOf("Pack\n\n- [x] Passport\n- [x] Tickets", "Pack\n\n- [x] Passport\n- [ ] Tickets", "Pack\n\n- [x] Passport\n- [ ] Tickets\n- [ ] Jumper"), saved)
    }

    @Test fun `back ends writing and saves, and notes that are read only stay closed`() {
        val state = NotesState("")
        val saved = mutableListOf<String>()
        stage({ Notes(state, onChange = {}, onCommit = { saved += it }) }, lang = "nl") {
            assertTrue(has("Omschrijving toevoegen…"))
            clickAction("Wijzigen")
            type("Omschrijving", "Bel Sam")
            back()
            assertFalse(state.editing)
        }
        assertEquals(listOf("Bel Sam"), saved)
        val closed = NotesState("- [ ] Passport")
        stage({ Notes(closed, onChange = {}, onCommit = { saved += it }, readOnly = true) }) {
            assertFalse(canClick("Passport"))
            assertFalse(hasAction("Change"))
        }
        assertEquals("- [ ] Passport", closed.text)
        assertEquals(1, saved.size)
    }

    // ── The texts ──

    @Test fun `a repeat rule reads the same as in the web app, in both languages`() {
        val rules = listOf(
            "FREQ=DAILY", "FREQ=DAILY;INTERVAL=3", "FREQ=WEEKLY;BYDAY=MO,WE,FR", "FREQ=WEEKLY;INTERVAL=2", "FREQ=MONTHLY;BYMONTHDAY=31",
            "FREQ=MONTHLY;INTERVAL=3;BYDAY=2WE", "FREQ=MONTHLY;BYDAY=-1FR", "FREQ=YEARLY", "FREQ=HOURLY;INTERVAL=2;UNTIL=20300110T180500",
            "FREQ=MINUTELY;INTERVAL=15", "FREQ=DAILY;UNTIL=20301231",
        )
        val en = listOf(
            "Every day", "Every 3 days", "Every week on Mon, Wed, Fri", "Every 2 weeks on Wed", "Every month on the 31st",
            "Every 3 months on the 2nd Wed", "Every month on the last Fri", "Every year on 9 Jan", "Every 2 hours, until 10 Jan 2030 18:05",
            "Every 15 minutes", "Every day, until 31 Dec 2030",
        )
        val nl = listOf(
            "Elke dag", "Elke 3 dagen", "Elke week op ma, wo, vr", "Elke 2 weken op wo", "Elke maand op de 31e",
            "Elke 3 maanden op de 2e wo", "Elke maand op de laatste vr", "Elk jaar op 9 jan", "Elke 2 uur, t/m 10 jan 2030 18:05",
            "Elke 15 minuten", "Elke dag, t/m 31 dec 2030",
        )
        assertEquals(en, rules.map { words("en").describe(it, now, zone) })
        assertEquals(nl, rules.map { words("nl").describe(it, now, zone) })
        assertEquals(
            listOf("Elke dag", "Elke week op woensdag", "Elke 2 weken op woensdag", "Elke maand op de 9e", "Elke maand op de 2e woensdag", "Elk jaar op 9 jan"),
            Repeat.quickRules(now, zone).map { words("nl").quick(it) },
        )
        assertEquals("op de laatste zo", words("nl").onWeekday(-1, DayOfWeek.SUNDAY))
        assertEquals("on the 3rd Tue", words("en").onWeekday(3, DayOfWeek.TUESDAY))
    }

    @Test fun `every text of the pickers and the notes exists in both languages`() {
        val pickers = EditTexts.pickers
        val repeat = EditTexts.repeat
        val notes = EditTexts.notes
        val ids = listOf(
            pickers.title, pickers.prev, pickers.next, pickers.time, pickers.clear, pickers.done, pickers.cancel, pickers.today, pickers.tomorrow,
            pickers.nextWeek, pickers.change, pickers.quick, pickers.quickTimes, pickers.backCalendar, pickers.hour, pickers.minutes, pickers.typeTime,
            pickers.pickGrid, pickers.timePlaceholder, pickers.timeInvalid, pickers.enterNote, pickers.onlyThisTime,
            repeat.none, repeat.custom, repeat.count, repeat.unit, repeat.weekdays, repeat.monthlyOn, repeat.every, repeat.done, repeat.repeat,
            repeat.ends, repeat.endsTime, repeat.endsHint, repeat.last, notes.label, notes.edit, notes.done, notes.placeholder,
        ) + repeat.weekdaysShort + repeat.weekdaysLong + repeat.monthsShort + repeat.units.values.flatMap { listOf(it.one, it.many) }
        val texts = listOf("en", "nl").map { lang ->
            RuntimeEnvironment.setQualifiers("+$lang")
            val resources = RuntimeEnvironment.getApplication().resources
            ids.map { id -> resources.getString(id).also { assertTrue(resources.getResourceEntryName(id), it.isNotBlank()) } }
        }
        // Dutch is not English: nearly every text differs (a few words are the same in both, like "week").
        assertTrue(texts[0].zip(texts[1]).count { (en, nl) -> en != nl } > ids.size * 3 / 4)
        RuntimeEnvironment.setQualifiers("+nl")
        assertEquals("14 uur", RuntimeEnvironment.getApplication().getString(pickers.hourNamed, "14"))
    }

    private fun words(lang: String): RepeatText {
        RuntimeEnvironment.setQualifiers("+$lang")
        val resources = RuntimeEnvironment.getApplication().resources
        return RepeatText(EditTexts.repeat, lang) { id, args -> if (args.isEmpty()) resources.getString(id) else resources.getString(id, *args) }
    }

    /** [content] on a screen, with the app's texts and nothing moving; [act] taps and looks at it. */
    private fun stage(content: @Composable () -> Unit, lang: String = "en", act: Stage.() -> Unit) {
        RuntimeEnvironment.setQualifiers("+$lang-w411dp-h891dp-notnight-420dpi")
        val frames = BroadcastFrameClock()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined + frames)
        val recomposer = Recomposer(scope.coroutineContext)
        scope.launch { recomposer.runRecomposeAndApplyChanges() }
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.setContent(recomposer) {
                TickTheme {
                    CompositionLocalProvider(
                        LocalMotion provides false,
                        LocalPickerTexts provides EditTexts.pickers,
                        LocalRepeatTexts provides EditTexts.repeat,
                        LocalNotesTexts provides EditTexts.notes,
                        content = content,
                    )
                }
            }
            Stage(activity, frames).apply {
                settle()
                act()
            }
        } finally {
            controller.pause().stop().destroy()
            recomposer.cancel()
            scope.cancel()
        }
    }

    /** The screen of one test: its elements by what they say, as a screen reader finds them. */
    private class Stage(private val activity: ComponentActivity, private val frames: BroadcastFrameClock) {
        private var frame = 0L

        /**
         * Lets the screen come to rest: changed state, a frame, what the main thread still has to do, and the layout
         * (nothing draws here, and it is drawing that lays a changed screen out).
         */
        fun settle() = repeat(12) {
            Snapshot.sendApplyNotifications()
            frame += 16_000_000
            frames.sendFrame(frame)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            roots(activity.window.decorView).forEach { it.measureAndLayoutForTest() }
            Thread.sleep(1)
        }

        private fun roots(view: View): List<RootForTest> =
            (if (view is RootForTest) listOf(view) else emptyList()) + ((view as? ViewGroup)?.let { group -> (0 until group.childCount).flatMap { roots(group.getChildAt(it)) } } ?: emptyList())

        private fun nodes(): List<SemanticsNode> = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }

        private fun SemanticsNode.says(): List<String> =
            config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }

        private fun named(name: String): List<SemanticsNode> = nodes().filter { name in it.says() }

        private fun SemanticsNode.clickable(): Boolean = config.getOrNull(SemanticsActions.OnClick) != null && config.getOrNull(SemanticsProperties.Disabled) == null

        /** Is there an element that says [name]? */
        fun has(name: String): Boolean = named(name).isNotEmpty()

        /** Can the element that says [name] be tapped? */
        fun canClick(name: String): Boolean = named(name).any { it.clickable() }

        /** Is there an element whose tap is called [label] ("double tap to …")? */
        fun hasAction(label: String): Boolean = nodes().any { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }

        /** Taps the element that says [name]. */
        fun click(name: String) {
            // The element that says the least is the one meant: a box in the notes, not the notes around it.
            val node = named(name).filter { it.clickable() }.minByOrNull { it.says().size } ?: error("nothing to tap that says \"$name\"; on the screen: ${nodes().flatMap { it.says() }}")
            checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
            settle()
        }

        /** Taps the element whose tap is called [label]. */
        fun clickAction(label: String) {
            val node = nodes().firstOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.label == label } ?: error("no tap called \"$label\"")
            checkNotNull(node.config[SemanticsActions.OnClick].action).invoke()
            settle()
        }

        /** Types [text] into the field that says [name], in the place of what was there. */
        fun type(name: String, text: String) {
            val node = named(name).firstOrNull { it.config.getOrNull(SemanticsActions.SetText) != null } ?: error("no field that says \"$name\"")
            checkNotNull(node.config[SemanticsActions.SetText].action).invoke(AnnotatedString(text))
            settle()
        }

        /** The back button or gesture of the phone. */
        fun back() {
            activity.onBackPressedDispatcher.onBackPressed()
            settle()
        }
    }
}
