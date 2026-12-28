package nl.detussenpartij.tick

import android.app.Application
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.os.Looper
import android.text.Spanned
import android.text.style.StrikethroughSpan
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.flag
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowToast
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter
import java.time.Instant
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread

/**
 * The widget on the data layer of `:core`: its rows are the rows the old app made of the same tasks, a ticked row
 * stays in its place with Undo for a moment, the line on top says how the phone and the server stand, and switched
 * off it shows one line and nothing else. The rows are real RemoteViews, inflated as a launcher would.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class LegacyWidgetRowsTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val widget = 7
    private lateinit var rig: LegacyRig
    private val draw = LegacyWidget.redraw
    private val drawThread = WidgetDraw.thread

    @Before fun setUp() {
        rig = LegacyRig()
        LegacyTasks.override = rig.tasks
        LegacyWidget.redraw = {}
        WidgetDraw.thread = InlineWorker
    }

    @After fun tearDown() {
        WidgetAfter.reset() // what still follows a tick goes on for six seconds, into the next test
        LegacyTasks.override = null
        LegacyWidget.redraw = draw
        WidgetDraw.thread = drawThread
    }

    // ---------- the tasks of a household, as the server gives them ----------

    private fun at(days: Long, hour: Int): JsonElement =
        JsonPrimitive(ZonedDateTime.now().truncatedTo(ChronoUnit.DAYS).plusDays(days).withHour(hour).withMinute(if (hour == 23) 59 else 0).toInstant().toString())

    private fun fill() {
        rig.server.put(
            serverTask("pin", more = arrayOf("title" to JsonPrimitive("Passport renewal"), "pinned" to JsonPrimitive(true), "list" to JsonPrimitive("Home"), "position" to JsonPrimitive(1))),
            serverTask(
                "late", lat = 52.1, place = "Shop",
                more = arrayOf(
                    "title" to JsonPrimitive("Buy bread"), "remind_at" to at(-1, 9), "position" to JsonPrimitive(2),
                    "repeat" to buildJsonObject { put("rule", "FREQ=DAILY") },
                ),
            ),
            serverTask("today", more = arrayOf("title" to JsonPrimitive("Call the dentist to move the appointment to next week"), "remind_at" to at(0, 23), "list" to JsonPrimitive("Home"), "position" to JsonPrimitive(3))),
            serverTask("soon", more = arrayOf("title" to JsonPrimitive("Finish the slides"), "remind_at" to at(3, 10), "list" to JsonPrimitive("Work"), "description" to JsonPrimitive("With the new figures"), "position" to JsonPrimitive(4))),
            serverTask("plain", more = arrayOf("title" to JsonPrimitive("Sort the shed"), "list" to JsonPrimitive("Home"), "position" to JsonPrimitive(5))),
            serverTask("sub", more = arrayOf("title" to JsonPrimitive("Throw out old paint"), "parent_id" to JsonPrimitive("plain"), "list" to JsonPrimitive("Home"), "position" to JsonPrimitive(6))),
            serverTask("done", more = arrayOf("done" to JsonPrimitive(true), "position" to JsonPrimitive(7))),
        )
        runBlocking { rig.repo.refresh() }
    }

    /** What the old app kept as its cache: the text of the server's own list of open tasks. */
    private fun serverList(): String = synchronized(rig.server) { JsonArray(rig.server.tasks.values.filter { it.flag("done") != true }).toString() }

    private fun look(mode: Int, view: String = "") {
        Prefs.setWidgetLook(app, widget, WidgetLook.FONT_DEFAULT, WidgetLook.SPACING_DEFAULT, mode)
        Prefs.setWidgetView(app, widget, view)
        shadowOf(Looper.getMainLooper()).idle()
    }

    // ---------- the language ----------

    @Test fun `the fixed words of a row are in the language of the app, not in that of the phone the launcher runs in`() {
        fun speaking(tag: String): Context =
            app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) })
        val task = JSONObject("""{"id":"a","title":"Brood","repeat":{"rule":"FREQ=DAILY"}}""")
        val dutch = WidgetRows(speaking("nl"), WidgetRows.lookOf(app, widget), "", emptyMap(), emptySet(), Instant.now(), "u1")
        val row = dutch.task(task, 1L, false, false).apply(speaking("en"), FrameLayout(app))
        assertEquals("Ongedaan maken", row.findViewById<TextView>(R.id.undo).text.toString())
        for ((view, word) in listOf(R.id.check to R.string.render_check, R.id.repeat to R.string.nat_repeats, R.id.place to R.string.nat_meta_place, R.id.trigger to R.string.render_ha_wait)) {
            assertEquals(speaking("nl").getString(word), row.findViewById<View>(view).contentDescription)
        }
    }

    // ---------- reading rows ----------

    /** One row as a launcher shows it. */
    private class Row(val view: View) {
        /** Every text and description that is visible, top to bottom. */
        val texts: List<String> = ArrayList<String>().also { out ->
            fun walk(v: View) {
                if (v.visibility != View.VISIBLE) return
                v.contentDescription?.takeIf { it.isNotEmpty() }?.let { out += "[$it]" }
                if (v is TextView && v.text.isNotEmpty()) out += v.text.toString()
                if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
            walk(view)
        }
        val title: String get() = view.findViewById<TextView>(R.id.title)?.text?.toString().orEmpty()
        val struck: Boolean get() = (view.findViewById<TextView>(R.id.title)?.text as? Spanned)?.let { it.getSpans(0, it.length, StrikethroughSpan::class.java).isNotEmpty() } ?: false
        val undo: Boolean get() = listOf(R.id.undo, R.id.undo_icon).any { view.findViewById<View>(it)?.visibility == View.VISIBLE }
        override fun toString() = texts.toString()
    }

    private fun row(rv: RemoteViews) = Row(rv.apply(app, FrameLayout(app)))

    /** The rows of the widget as the app makes them now: from the data layer. */
    private fun rows(): List<Row> {
        val factory = TaskListService.Factory(app, widget)
        factory.onDataSetChanged()
        return (0 until factory.count).map { row(factory.getViewAt(it)) }
    }

    /** The rows the old app made of its cache: the same classes, fed the server's list directly. */
    private fun oldRows(cache: String, view: String): List<Row> {
        val arr = JSONArray(cache)
        val items = WidgetFilter.select(arr, view, ZonedDateTime.now())
        val look = WidgetRows.lookOf(app, widget)
        val now = Instant.now()
        val made = WidgetRows(app, look, view, WidgetFilter.openSubtasks(arr), WidgetFilter.listNames(arr), now, "u1")
        return WidgetSections.plan(items, view, now, look.sections()).map { e ->
            row(if (e.header) made.section(e.section) else made.task(items[e.task], 0L, e.groupEnd, e.first))
        }
    }

    // ---------- a tap while the rows are read ----------

    @Test fun `a tick or an undo while the rows are being read does not take the row away`() {
        fill()
        val before = rows().map { it.title }
        val tapped = System.currentTimeMillis()
        // The tap comes when the open tasks have been read, and what is held has not.
        fun during(tap: () -> Unit): List<Row> {
            val once = AtomicBoolean(true)
            rig.onRead = { if (once.getAndSet(false)) thread(block = tap).join() }
            return rows().also { rig.onRead = {} }
        }
        val ticked = during { ActionReceiver.tick(app, "soon", tapped, null) }
        assertEquals("ticked meanwhile", before, ticked.map { it.title })
        assertEquals(listOf("Finish the slides"), ticked.filter { it.struck && it.undo }.map { it.title })
        val undone = during { ActionReceiver.undo(app, "soon", tapped) }
        assertEquals("undone meanwhile", before, undone.map { it.title })
        assertEquals("and it is open again", emptyList<String>(), undone.filter { it.struck || it.undo }.map { it.title })
    }

    // ---------- the same rows as the old app ----------

    @Test fun `the rows are the rows the old app made of the server's list, in every view and both layouts`() {
        fill()
        for (mode in listOf(WidgetLook.COMPACT, WidgetLook.ROOMY)) for (view in listOf("", WidgetFilter.TODAY, "Home", "Work", WidgetFilter.INBOX)) {
            look(mode, view)
            val expected = oldRows(serverList(), view).map { it.texts }
            assertEquals("layout $mode, view '$view'", expected, rows().map { it.texts })
            assertTrue("layout $mode, view '$view' shows tasks", expected.isNotEmpty())
        }
    }

    @Test fun `Compact is one line per task and Roomy has headings and the list of each task`() {
        fill()
        look(WidgetLook.COMPACT)
        val compact = rows()
        assertEquals(listOf("Passport renewal", "Buy bread", "Call the dentist to move the appointment to next week", "Finish the slides", "Sort the shed"), compact.map { it.title })
        assertFalse("the subtask and the finished task are not rows", compact.any { it.title == "Throw out old paint" || it.title == "Task done" })

        look(WidgetLook.ROOMY)
        val roomy = rows()
        assertEquals("the same tasks in the same order", compact.map { it.title }, roomy.map { it.title }.filter { it.isNotEmpty() })
        assertEquals(listOf(app.getString(R.string.nat_widget_section_pinned), app.getString(R.string.nat_widget_section_other)), roomy.filter { it.title.isEmpty() }.flatMap { it.texts })
        assertTrue("the list of a task", roomy.single { it.title == "Finish the slides" }.texts.any { "Work" in it })
        assertTrue("its open subtasks", roomy.single { it.title == "Sort the shed" }.texts.any { it.contains(app.getString(R.string.nat_meta_subtasks_open_one, "1")) })
    }

    @Test fun `a widget of one list shows that list, and Today what is due`() {
        fill()
        look(WidgetLook.COMPACT, "Home")
        assertEquals(listOf("Passport renewal", "Call the dentist to move the appointment to next week", "Sort the shed"), rows().map { it.title })
        look(WidgetLook.COMPACT, WidgetFilter.TODAY)
        assertEquals(listOf("Buy bread", "Call the dentist to move the appointment to next week"), rows().map { it.title })
        look(WidgetLook.ROOMY, WidgetFilter.TODAY)
        assertEquals(listOf(app.getString(R.string.today_late), app.getString(R.string.today_title)), rows().filter { it.title.isEmpty() }.flatMap { it.texts })
    }

    // ---------- ticking and Undo ----------

    @Test fun `a tap on a row that is behind does not tick the next time of a repeating task`() {
        rig.server.put(serverTask("r", more = arrayOf("remind_at" to JsonPrimitive("2030-01-08T09:00:00.000Z"), "repeat" to buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-08T09:00:00.000Z")
        })))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
        val now = System.currentTimeMillis()
        val before = rig.tasks.cache()
        assertFalse(ActionReceiver.tick(app, "r", now, "2030-01-07T09:00:00.000Z"))
        assertEquals(before, rig.tasks.cache())
        assertEquals("nothing struck through", 0, Prefs.pending(app).length())
        assertTrue(ActionReceiver.tick(app, "r", now, "2030-01-08T09:00:00.000Z"))
    }

    @Test fun `a ticked row stays in its place, struck through and with Undo, while the data layer has it done`() {
        fill()
        look(WidgetLook.COMPACT)
        val before = rows().map { it.title }
        val now = System.currentTimeMillis()

        assertTrue(ActionReceiver.tick(app, "today", now, null))
        assertFalse("done in the data layer at once", "today" in ids(rig.tasks.cache()))
        assertEquals(true, rig.server.task("today")!!.flag("done"))

        val held = rows()
        assertEquals("the list does not move under your finger", before, held.map { it.title })
        val ticked = held.single { it.title.startsWith("Call the dentist") }
        assertTrue(ticked.struck)
        assertTrue(ticked.undo)
        assertTrue("only that row", held.filter { it !== ticked }.none { it.struck || it.undo })
        assertEquals(now, Prefs.pending(app).getLong("today"))
    }

    @Test fun `after the moment for Undo the row is gone`() {
        fill()
        look(WidgetLook.COMPACT)
        assertTrue(ActionReceiver.tick(app, "plain", System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS - 1, null))
        val after = rows()
        assertFalse(after.any { it.title == "Sort the shed" })
        assertTrue(after.none { it.struck || it.undo })
        // What the receiver does when the moment has passed: forget the tick.
        assertTrue(Prefs.dropPending(app, null, System.currentTimeMillis()))
        assertEquals(0, Prefs.pending(app).length())
        assertEquals("[]", Prefs.pendingShown(app))
    }

    @Test fun `two rows ticked one after the other both stay where they were`() {
        fill()
        look(WidgetLook.COMPACT)
        val before = rows().map { it.title }
        val now = System.currentTimeMillis()
        assertTrue(ActionReceiver.tick(app, "pin", now - 2_000, null))
        assertTrue(ActionReceiver.tick(app, "plain", now, null))
        val held = rows()
        assertEquals(before, held.map { it.title })
        assertEquals(listOf("Passport renewal", "Sort the shed"), held.filter { it.struck }.map { it.title })
    }

    @Test fun `a second tick on a row that was just ticked does nothing`() {
        fill()
        val now = System.currentTimeMillis()
        assertTrue(ActionReceiver.tick(app, "plain", now, null))
        val sent = rig.server.writes().size
        assertFalse(ActionReceiver.tick(app, "plain", now + 500, null))
        assertEquals(sent, rig.server.writes().size)
        assertEquals(now, Prefs.pending(app).getLong("plain"))
    }

    @Test fun `Undo puts the task back in the data layer and on the server`() {
        fill()
        look(WidgetLook.COMPACT)
        val before = rows().map { it.texts }
        val now = System.currentTimeMillis()
        ActionReceiver.tick(app, "plain", now, null)

        ActionReceiver.undo(app, "plain", now)
        assertTrue("plain" in ids(rig.tasks.cache()))
        assertEquals(false, rig.server.task("plain")!!.flag("done"))
        assertEquals(0, Prefs.pending(app).length())
        assertEquals("open again, as it was", before, rows().map { it.texts })
    }

    @Test fun `ticking and Undo without a connection wait in the data layer's queue and leave the task open`() {
        fill()
        rig.server.offline = true
        val now = System.currentTimeMillis()
        ActionReceiver.tick(app, "plain", now, null)
        assertEquals(1, rig.tasks.widget(rig.now).waiting)
        ActionReceiver.undo(app, "plain", now)
        assertTrue("plain" in ids(rig.tasks.cache()))
        rig.server.offline = false
        rig.server.requests.clear()
        assertTrue(rig.tasks.refresh())
        assertEquals(listOf(true, false), rig.server.writes().map { "\"done\":true" in it })
        assertEquals(false, rig.server.task("plain")!!.flag("done"))
        assertTrue("plain" in ids(rig.tasks.cache()))
    }

    @Test fun `Undo that comes too late says so and changes nothing`() {
        fill()
        val then = System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS - UndoPlan.UNDO_GRACE_MS - 1_000
        ActionReceiver.tick(app, "plain", then, null)
        val sent = rig.server.writes().size

        ActionReceiver.undo(app, "plain", then)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(app.getString(R.string.nat_undo_too_late), ShadowToast.getTextOfLatestToast())
        assertEquals(sent, rig.server.writes().size)
        assertFalse("plain" in ids(rig.tasks.cache()))
    }

    @Test fun `Undo within the extra moment a slow launcher needs still works`() {
        fill()
        val then = System.currentTimeMillis() - UndoPlan.UNDO_WINDOW_MS - 2_000
        ActionReceiver.tick(app, "plain", then, null)
        ActionReceiver.undo(app, "plain", then)
        assertTrue("plain" in ids(rig.tasks.cache()))
        assertNull(ShadowToast.getLatestToast())
    }

    @Test fun `a new task from Quick add is the first row at once`() {
        fill()
        look(WidgetLook.COMPACT, "Home")
        rig.server.offline = true
        rig.tasks.add("Water the plants", "Home", null, "{}")
        // Pinned tasks stay on top; the new one comes first of the rest.
        assertEquals(listOf("Passport renewal", "Water the plants"), rows().map { it.title }.filter { it.isNotEmpty() }.take(2))
    }

    // ---------- the line on top ----------

    private fun status(): List<String> = rows().first().texts.filter { !it.startsWith("[") }

    @Test fun `without a login the widget asks to log in`() {
        rig = LegacyRig(account = null)
        LegacyTasks.override = rig.tasks
        look(WidgetLook.COMPACT)
        assertEquals(listOf(listOf(app.getString(R.string.nat_status_pair))), rows().map { r -> r.texts.filter { !it.startsWith("[") } })
    }

    @Test fun `an empty widget says so and offers to add a task`() {
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
        assertEquals(listOf(app.getString(R.string.nat_widget_empty), app.getString(R.string.nat_status_add)), status())
        look(WidgetLook.COMPACT, WidgetFilter.TODAY)
        assertEquals(app.getString(R.string.nat_widget_empty_today), status().first())
        look(WidgetLook.COMPACT, "Home")
        assertEquals(app.getString(R.string.nat_widget_empty_list), status().first())
    }

    @Test fun `no connection, changes that wait, a failing server and a refused change are each said on top`() {
        fill()
        look(WidgetLook.COMPACT)
        assertTrue("all is well: the first row is a task", rows().first().title.isNotEmpty())

        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertEquals(listOf(app.getString(R.string.nat_status_offline), app.getString(R.string.nat_status_retry)), status())

        rig.tasks.done("plain")
        rig.tasks.done("soon")
        assertEquals(listOf(app.getString(R.string.nat_outbox_waiting_many, "2"), app.getString(R.string.nat_status_retry)), status())

        rig.server.offline = false
        rig.server.answers["GET /api/tasks"] = HttpResponse(500, """{"error":"The database is busy","key":"err.busy","vars":{}}""")
        assertFalse(rig.tasks.refresh())
        assertEquals("in the words of the app", app.getString(R.string.nat_sync_failed, app.getString(R.string.err_busy)), status().first())

        rig.server.answers.clear()
        rig.server.answers["PATCH /api/tasks/pin"] = HttpResponse(403, """{"error":"no","key":"err.forbidden","vars":{}}""")
        rig.now = System.currentTimeMillis() // the note is shown for a few minutes after the refusal
        rig.tasks.done("pin")
        assertTrue("the tap on Try again: also right after a failed round", rig.tasks.refresh())
        assertEquals(listOf(app.getString(R.string.nat_outbox_dropped, "Passport renewal", app.getString(R.string.nat_outbox_gone))), status())
    }

    @Test fun `a list that was fetched long ago says when`() {
        fill() // the rig's clock stands in 2030, the widget reads the real one: for the widget that sync is not stale
        look(WidgetLook.COMPACT)
        rig.now = System.currentTimeMillis() - 2 * WidgetStatus.STALE_MS
        assertTrue(rig.tasks.refresh())
        val first = rows().first()
        assertEquals(listOf(app.getString(R.string.nat_widget_synced_at, TaskWidgetProvider.syncTime(app, rig.now))), first.texts)
    }

    // ---------- the line on top while a row shows Undo ----------

    private fun words(row: Row): List<String> = row.texts.filter { !it.startsWith("[") }

    /** Two tasks, and a widget that was drawn with them. */
    private fun two() {
        rig.server.put(serverTask("a"), serverTask("b", more = arrayOf("position" to JsonPrimitive(1))))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
    }

    /** The time for Undo of the last tick goes by. */
    private fun windowOver(tapped: Long) = Thread.sleep(maxOf(0, tapped + UndoPlan.UNDO_WINDOW_MS + 100 - System.currentTimeMillis()))

    private val waitingOne get() = listOf(app.getString(R.string.nat_outbox_waiting_one, "1"), app.getString(R.string.nat_status_retry))

    @Test fun `without a connection the rows stay where they are after a tick and after Undo, and the line comes when the time is over`() {
        two()
        assertEquals(listOf("Task a", "Task b"), rows().map { it.title })
        rig.server.offline = true
        val tapped = System.currentTimeMillis() - 4_500
        assertTrue(ActionReceiver.tick(app, "a", tapped, null))
        assertEquals("the data layer does say it waits", 1, rig.tasks.widget(rig.now).waiting)
        assertEquals(listOf("Task a", "Task b"), rows().map { it.title })
        assertTrue(rows().first().undo)
        ActionReceiver.undo(app, "a", tapped)
        assertEquals("nor does Undo bring it", listOf("Task a", "Task b"), rows().map { it.title })
        windowOver(tapped)
        assertEquals(listOf(app.getString(R.string.nat_outbox_waiting_many, "2"), app.getString(R.string.nat_status_retry)), words(rows().first()))
        assertEquals(listOf("", "Task a", "Task b"), rows().map { it.title })
    }

    @Test fun `a line that stood there stays as it was until the time for Undo is over`() {
        two()
        rig.server.offline = true
        rig.tasks.add("Buy bread", null, null, "{}")
        assertEquals(waitingOne, words(rows().first()))
        val tapped = System.currentTimeMillis() - 4_500
        assertTrue(ActionReceiver.tick(app, "a", tapped, null))
        assertEquals("the same line, of the same height", waitingOne, words(rows().first()))
        rig.server.offline = false
        assertTrue(rig.tasks.refresh())
        assertEquals("nor does a round that went well take it away", waitingOne, words(rows().first()))
        windowOver(tapped)
        assertTrue("all is well", rows().first().title.isNotEmpty())
    }

    @Test fun `ticking the last row brings no line before the time for Undo is over`() {
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
        assertEquals(listOf("Task a"), rows().map { it.title })
        val tapped = System.currentTimeMillis() - 4_500
        assertTrue(ActionReceiver.tick(app, "a", tapped, null))
        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertEquals(listOf("Task a"), rows().map { it.title })
        rig.server.offline = false
        assertTrue(rig.tasks.refresh())
        windowOver(tapped)
        assertEquals(listOf(listOf(app.getString(R.string.nat_widget_empty), app.getString(R.string.nat_status_add))), rows().map(::words))
    }

    @Test fun `an empty widget that gets a task does not go on saying that it is empty`() {
        rig.server.put(serverTask("a"))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT, "Home")
        assertEquals(app.getString(R.string.nat_widget_empty_list), status().first())
        assertTrue(ActionReceiver.tick(app, "a", System.currentTimeMillis(), null)) // in another widget
        rig.tasks.add("Water the plants", "Home", null, "{}")
        assertEquals(listOf("Water the plants"), rows().map { it.title })
    }

    @Test fun `who keeps ticking sees the line after half a minute all the same`() {
        for (i in 0 until 8) rig.server.put(serverTask("t$i", more = arrayOf("position" to JsonPrimitive(i))))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
        rows()
        rig.server.offline = true
        val now = System.currentTimeMillis()
        // Every four seconds one, the first 21 seconds ago: still kept back.
        for (i in 0..5) assertTrue(ActionReceiver.tick(app, "t$i", now - 21_000 + i * 4_000, null))
        assertEquals("Task t4", rows().first().title)
        // And with the first 31 seconds ago.
        prefs().edit().remove("pending").remove("pendingLine").commit()
        rig.server.offline = false
        assertTrue(rig.tasks.refresh())
        assertEquals("Task t6", rows().first().title)
        for (i in 0..5) rig.server.put(serverTask("t$i", more = arrayOf("position" to JsonPrimitive(i))))
        runBlocking { rig.repo.refresh() }
        rig.server.offline = true
        for (i in 0..5) assertTrue(ActionReceiver.tick(app, "t$i", now - 31_000 + i * 6_000, null))
        assertEquals(app.getString(R.string.nat_status_retry), words(rows().first()).last())
    }

    private fun prefs() = app.getSharedPreferences("tick", Context.MODE_PRIVATE)

    @Test fun `a tap that ticks nothing holds no line back`() {
        rig.server.put(serverTask("r", more = arrayOf("remind_at" to JsonPrimitive("2030-01-08T09:00:00.000Z"), "repeat" to buildJsonObject {
            put("rule", "FREQ=DAILY")
            put("start", "2030-01-07T09:00:00.000Z")
            put("at", "2030-01-08T09:00:00.000Z")
        })))
        runBlocking { rig.repo.refresh() }
        look(WidgetLook.COMPACT)
        rows()
        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertFalse(ActionReceiver.tick(app, "r", System.currentTimeMillis(), "2030-01-07T09:00:00.000Z"))
        assertEquals(app.getString(R.string.nat_status_offline), status().first())
    }

    @Test fun `logged out is said at once, and the next login gets nothing of the line of the last`() {
        two()
        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertEquals(app.getString(R.string.nat_status_offline), status().first())
        assertTrue(ActionReceiver.tick(app, "a", System.currentTimeMillis(), null))
        val sam = LegacyTasks.mark(app)
        assertTrue(runBlocking { rig.repo.logout(1) })
        assertEquals(listOf(listOf(app.getString(R.string.nat_status_pair))), rows().map(::words))
        Prefs.wipeAccountData(app, false) // as the app does when a login ends

        rig = LegacyRig()
        rig.server.put(serverTask("c"))
        runBlocking { rig.repo.refresh() }
        LegacyTasks.override = rig.tasks
        assertEquals(listOf("Task c"), rows().map { it.title })
        // A drawing of Sam's that was still going on keeps nothing for who is there now.
        val before = prefs().getString("pendingLine", null)
        LegacyTasks.pin(sam) { rows() }.run()
        assertEquals(before, prefs().getString("pendingLine", null))
    }

    // ---------- switched off ----------

    private fun switchOff(feature: String) {
        app.getSharedPreferences("tick_features_user", Context.MODE_PRIVATE).edit().putBoolean(feature, false).commit()
    }

    @Test fun `switched off the widget shows one line and reads nothing`() {
        fill()
        look(WidgetLook.ROOMY)
        switchOff(Features.WIDGET)
        rig.server.requests.clear()
        val off = rows()
        assertEquals(1, off.size)
        assertEquals(app.getString(R.string.nat_widget_off), off.single().texts.last())
        assertTrue(off.single().texts.first().contains(app.getString(R.string.nat_widget_off_hint)))
        assertEquals(emptyList<String>(), rig.server.lines())
    }

    @Test fun `switched off a tick from a notification still ticks, without holding a row`() {
        fill()
        switchOff(Features.WIDGET)
        assertTrue(ActionReceiver.tick(app, "plain", System.currentTimeMillis(), null))
        assertEquals(true, rig.server.task("plain")!!.flag("done"))
        assertEquals(0, Prefs.pending(app).length())
    }

    // ---------- the frame of the widget ----------

    private fun place(): View {
        val manager = AppWidgetManager.getInstance(app)
        ReflectionHelpers.callInstanceMethod<Any>(
            manager, "bindAppWidgetId",
            ClassParameter.from(Int::class.javaPrimitiveType, widget), ClassParameter.from(ComponentName::class.java, ComponentName(app, TaskWidgetProvider::class.java)),
        )
        TaskWidgetProvider.updateAll(app)
        return shadowOf(manager).getViewFor(widget)
    }

    @Test fun `the frame has the name of what the widget shows, a plus and a refresh button`() {
        fill()
        look(WidgetLook.ROOMY, "Home")
        var frame = place()
        assertEquals("Home", frame.findViewById<TextView>(R.id.header_title).text.toString())
        assertEquals(View.VISIBLE, frame.findViewById<View>(R.id.btn_add).visibility)
        assertEquals(View.VISIBLE, frame.findViewById<View>(R.id.btn_refresh).visibility)

        look(WidgetLook.COMPACT, WidgetFilter.TODAY)
        frame = place()
        assertEquals(app.getString(R.string.today_title), frame.findViewById<TextView>(R.id.header_title).text.toString())
    }

    @Test fun `switched off the frame has no buttons`() {
        fill()
        look(WidgetLook.COMPACT)
        switchOff(Features.WIDGET)
        val frame = place()
        assertEquals(View.GONE, frame.findViewById<View>(R.id.btn_add).visibility)
        assertEquals(View.GONE, frame.findViewById<View>(R.id.btn_refresh).visibility)
    }

    // ---------- the refresh button ----------

    @Test fun `the refresh button says how it went`() {
        fill()
        assertTrue(rig.tasks.refresh())
        assertEquals(app.getString(R.string.nat_widget_refreshed), TaskWidgetProvider.refreshOutcome(app, rig.tasks))
        rig.server.offline = true
        assertFalse(rig.tasks.refresh())
        assertEquals(app.getString(R.string.nat_sync_failed, app.getString(R.string.nat_error_offline)), TaskWidgetProvider.refreshOutcome(app, rig.tasks))
        val nobody = LegacyRig(account = null)
        assertEquals(app.getString(R.string.nat_sync_failed, app.getString(R.string.nat_error_no_key)), TaskWidgetProvider.refreshOutcome(app, nobody.tasks))
    }

    private fun ids(json: String): List<String> = JSONArray(json).let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).getString("id") } }
}
