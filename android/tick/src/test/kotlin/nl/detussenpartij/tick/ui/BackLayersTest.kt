package nl.detussenpartij.tick.ui

import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.net.TickJson
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.tasklist.LocalListActions
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.manager.ManagerFeature
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.LinesTick
import nl.detussenpartij.tick.screenshots.PlanServer
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/**
 * One back gesture closes one layer: a chooser or a question that is drawn inside a screen goes, and the screen under
 * it stays as it was. Each place is tried with the back button and with the gesture of predictive back, also taken
 * back halfway (then nothing closes). Dialogs in a window of their own (`TickDialog`) get this from Android.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackLayersTest {
    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(tick: SampleTick, vararg over: Screen, act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(listOf<Screen>(tasks) + over)
        appStage(tick, "en", content = { CompositionLocalProvider(LocalListActions provides tick.listActions) { Shell(tick.features, stack) } }) { act(stack) }
    }

    /**
     * [open] puts a layer on the screen that says [layer]; going back closes that and nothing else: the stack is what
     * it was, and what [under] says is there.
     */
    private fun AppStage.oneLayer(stack: BackStack, layer: String, under: () -> String, open: AppStage.() -> Unit) {
        val before = stack.screens
        fun closed(how: String) {
            assertFalse("$how closes \"$layer\"", has(layer))
            assertEquals("$how leaves the screen under \"$layer\"", before, stack.screens)
            assertTrue("$how, under \"$layer\": ${all()}", has(under()))
        }
        open()
        assertTrue("open: ${all()}", has(layer))
        back()
        closed("the back button")
        open()
        swipeBack(cancelled = true)
        assertTrue("a gesture that was taken back closes nothing", has(layer))
        assertEquals(before, stack.screens)
        swipeBack()
        closed("the gesture")
    }

    @Test fun `the lists of a new task`() {
        val tick = SampleTick("en")
        app(tick, Screen.Destination(Dest.ADD, TaskView.All.arg)) { stack ->
            type(s(R.string.ui_new_task), "Water the garden")
            oneLayer(stack, layer = s(R.string.lists_new_list), under = { "In Inbox" }) { click("In Inbox") }
            assertEquals("Water the garden", text(s(R.string.ui_new_task)))
            // The field for a new list belongs to the chooser: it goes with it.
            oneLayer(stack, layer = s(R.string.ui_new_list_name), under = { "In Inbox" }) {
                click("In Inbox")
                click(s(R.string.lists_new_list))
            }
            back()
            assertTrue("with something in it the composer stays, and back leaves the app", left)
        }
    }

    @Test fun `the lists of a task, and the question before a shared one is deleted`() {
        app(SampleTick("en"), task("passport")) { stack ->
            oneLayer(stack, layer = s(R.string.lists_new_list), under = { "In Inbox" }) { click("In Inbox") }
            back()
            assertEquals(listOf<Screen>(tasks), stack.screens)
        }
        val shared = ShareTick("en").tick
        app(shared, task("birthday")) { stack ->
            val question = s(R.string.detail_confirm_delete_shared, shared.task("birthday").title)
            oneLayer(stack, layer = question, under = { s(R.string.detail_delete) }) { click(s(R.string.detail_delete)) }
        }
        assertFalse(runBlocking { shared.repo.task("birthday")!! }.deleted)
    }

    @Test fun `the question before an attachment is deleted, on the task and over the large photo`() {
        val tick = SampleTick("en", wrap = { inner -> AttachServer(inner).also { it.put("parcel", "garden.jpg", "image/jpeg", SamplePictures.jpeg(320, 240), 320, 240) } })
        runBlocking { tick.features.setServerConfig(tick.repo.serverConfig.first()) }
        app(tick, task("parcel")) { stack ->
            val question = s(R.string.att_delete_confirm, "garden.jpg")
            oneLayer(stack, layer = question, under = { "Open garden.jpg" }) { click("Delete garden.jpg") }
            click("Open garden.jpg")
            oneLayer(stack, layer = question, under = { "Download" }) { click("Delete", last = true) }
            oneLayer(stack, layer = "Download", under = { "Open garden.jpg" }) { if (!has("Download")) click("Open garden.jpg") }
        }
    }

    @Test fun `the question about all conditions at once`() {
        app(LinesTick("en").tick, task("passport")) { stack ->
            click(s(R.string.add_place))
            click("Work")
            click(s(R.string.map_use_place))
            val or = s(R.string.condall_conn_label, s(R.string.condall_or))
            oneLayer(stack, layer = s(R.string.condall_dialog_title), under = { or }) { click(or) }
        }
    }

    @Test fun `the question about a favourite place, over the place that is being picked`() {
        app(LinesTick("en").tick, task("passport")) { stack ->
            click(s(R.string.add_place))
            click("Home")
            click(s(R.string.map_on_leave))
            val edit = s(R.string.map_edit_favorite_label, "Work")
            // The dialog is named after what opens it; its field is its own.
            oneLayer(stack, layer = s(R.string.map_favorite_name), under = { s(R.string.map_use_place) }) { click(edit) }
            oneLayer(stack, layer = s(R.string.map_confirm_delete, "Work"), under = { s(R.string.map_use_place) }) {
                click(edit)
                click(s(R.string.map_delete), last = true)
            }
            assertTrue("the choice is still there", canClick(s(R.string.map_use_place)))
            oneLayer(stack, layer = s(R.string.map_use_place), under = { s(R.string.add_place) }) {
                if (!has(s(R.string.map_use_place))) click(s(R.string.add_place))
            }
        }
    }

    @Test fun `what lies under a picker or a question is not there for a screen reader, and what opens is said`() {
        app(SampleTick("en"), Screen.Destination(Dest.ADD, TaskView.All.arg)) {
            type(s(R.string.ui_new_task), "Water the garden")
            for ((line, title) in listOf("Remind me…" to s(R.string.when_title), "Repeat" to s(R.string.rep_repeat), "In Inbox" to s(R.string.lists_pick))) {
                assertTrue(canClick(s(R.string.ui_add)))
                click(line)
                assertEquals("only the picker: ${all()}", listOf(title), panes())
                assertFalse("under $title: ${all()}", has(s(R.string.ui_add)) || has("Water the garden"))
                back()
            }
        }
        app(LinesTick("en").tick, task("passport")) {
            click(s(R.string.add_place))
            assertFalse(all().toString(), has("Renew the passport"))
            click(s(R.string.map_edit_favorite_label, "Home"))
            assertEquals(s(R.string.map_edit_favorite_label, "Home"), panes().last())
            assertFalse(all().toString(), has(s(R.string.map_use_place)))
            back()
            assertTrue(has(s(R.string.map_use_place)))
            back()
            assertTrue(has("Renew the passport"))
        }
    }

    @Test fun `a sideways swipe opens the menu from a list, and not over an open task`() {
        for ((over, opens) in listOf(emptyList<Screen>() to true, listOf(task("passport")) to false)) {
            val tick = SampleTick("en")
            val drawer = DrawerState(DrawerValue.Closed)
            val stack = BackStack(listOf<Screen>(tasks) + over)
            appStage(tick, "en", content = { Shell(tick.features, stack, drawer) }) {
                drag(y = 40f, from = 30f, to = 380f)
                assertEquals("over ${stack.screens.last()}", if (opens) DrawerValue.Open else DrawerValue.Closed, drawer.currentValue)
            }
        }
    }

    @Test fun `what can be taken back is said by a screen reader`() {
        app(SampleTick("en")) {
            click(s(R.string.render_check_named, "Pay the energy bill"))
            assertTrue(all().toString(), isSaid("Pay the energy bill") && canClick(s(R.string.render_undo_named, "Pay the energy bill")))
        }
        app(SampleTick("en"), task("passport")) {
            click(s(R.string.detail_delete))
            assertTrue(all().toString(), said().contains(s(R.string.swipe_deleted)))
        }
    }

    @Test fun `the question in a round of Tidy up`() {
        // The first card of the round is a task Alex is on too.
        val shared = """{"mine":true,"owner":{"id":"u1","name":"Sam"},"members":[{"id":"s1","name":"Alex","status":"accepted"}]}"""
        val tick = SampleTick("en", wrap = { inner ->
            val plan = PlanServer(inner)
            object : HttpTransport {
                override fun send(request: HttpRequest): HttpResponse {
                    val res = plan.send(request)
                    val list = (if (request.method == "GET" && "/api/tasks" in request.url && res.status == 200) TickJson.parseToJsonElement(res.body) as? JsonArray else null) ?: return res
                    return HttpResponse(200, JsonArray(list.map { t ->
                        (t as JsonObject).let { if (it.text("id") == "birthday") JsonObject(it + ("share" to TickJson.parseToJsonElement(shared))) else it }
                    }).toString())
                }
            }
        })
        app(tick, Screen.Destination(ManagerFeature.DEST), Screen.Destination(ManagerFeature.ROUND)) { stack ->
            val title = tick.task("birthday").title
            assertTrue("the first card: ${all()}", has(title))
            val question = s(R.string.detail_confirm_delete_shared, title)
            oneLayer(stack, layer = question, under = { s(R.string.mgr_keep) }) { click(s(R.string.mgr_delete)) }
        }
    }

    // ---------- every sheet, also the next one ----------

    @Test fun `a sheet and a question drawn in a screen close by themselves`() {
        val tick = SampleTick("en")
        var sheet by mutableStateOf(false)
        var question by mutableStateOf(false)
        appStage(tick, "en", content = {
            if (sheet) TickSheet(onDismiss = { sheet = false }) { }
            if (question) TickDialogInScreen(onDismiss = { question = false }, title = "Sure?") { }
        }) {
            sheet = true
            settle()
            question = true
            settle()
            back()
            assertEquals("the one on top first", true to false, sheet to question)
            back()
            assertEquals(false to false, sheet to question)
        }
    }

    /**
     * What lies over a screen has the veil of the theme (`colors.scrim`) behind it. Whoever draws that veil also has to
     * say what going back does, or back closes the screen under it. A new sheet: use `TickSheet`, `TickDialogInScreen`
     * or `PickerFrame`, which do.
     */
    @Test fun `whatever draws a veil handles going back itself`() {
        // A destination of its own, so the back stack of the shell closes it.
        val onTheStack = setOf("DetailScreen")
        val function = Regex("""(?m)^(?:@\w+.*\n)*(?:(?:private|internal|public) )?fun (?:<[^>]*> )?(\w+)""")
        val drawing = sortedSetOf<String>()
        for (root in listOf(File("src/main/kotlin"), File("../core/src/main/kotlin"))) for (file in root.walkTopDown().filter { it.extension == "kt" }) {
            val source = file.readText()
            val starts = function.findAll(source).toList()
            for ((i, start) in starts.withIndex()) {
                val body = source.substring(start.range.first, starts.getOrNull(i + 1)?.range?.first ?: source.length)
                val name = start.groupValues[1]
                if ("colors.scrim" !in body || name in onTheStack) continue
                drawing += name
                assertTrue("$name in ${file.name} draws a veil without a BackHandler", "BackHandler(" in body)
            }
        }
        assertEquals("the four frames of the app", setOf("AgendaFrame", "PickerFrame", "TickDialogInScreen", "TickSheet"), drawing)
    }
}
