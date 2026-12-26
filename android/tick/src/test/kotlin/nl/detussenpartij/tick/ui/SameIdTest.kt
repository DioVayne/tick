package nl.detussenpartij.tick.ui

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.lists.SearchScreen
import nl.detussenpartij.tick.feature.lists.TrashScreen
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * A server that gives the same task twice, or a task with an id that means something to the screen. A list on the
 * phone draws a key once and closes the app at the second, so whatever comes in must not get that far.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class SameIdTest {
    private fun s(id: Int): String = RuntimeEnvironment.getApplication().getString(id)

    private fun task(id: String, title: String, deleted: Boolean = false) = buildJsonObject {
        put("id", id)
        put("user_id", "u1")
        put("title", title)
        put("list", "Inbox")
        put("position", 1)
        put("done", !deleted)
        put("done_at", if (deleted) JsonNull else JsonPrimitive("2030-01-08T10:00:00.000Z"))
        put("deleted_at", if (deleted) JsonPrimitive("2030-01-08T10:00:00.000Z") else JsonNull)
    }

    private fun tick(on: String, vararg tasks: kotlinx.serialization.json.JsonObject) = SampleTick("en", wrap = { inner ->
        HttpTransport { request -> if (on in request.url) HttpResponse(200, JsonArray(tasks.toList()).toString()) else inner.send(request) }
    })

    @Test fun `the trash with a task twice, and one that is called head`() {
        appStage(tick("deleted=1", task("x", "Old bill", true), task("x", "Old bill", true), task("head", "Haircut", true), task("instead", "Spare", true)), content = { TrashScreen() }) {
            for (title in listOf("Old bill", "Haircut", "Spare")) assertTrue("$title: ${all()}", has(title))
        }
    }

    @Test fun `a search with a task twice, and ones that are called as parts of the list`() {
        // A full page, so "More results" stands under it: the part of the screen with the key `note`.
        val page = listOf("x", "x", "note", "head:done", "hint", "top", "empty").mapIndexed { i, id -> task(id, "Rent $i") } + (1..43).map { task("t$it", "Rent t$it") }
        appStage(tick("q=", *page.toTypedArray()), content = { SearchScreen(TaskView.All, "rent") }) {
            for (i in listOf(0, 2, 3, 4)) assertTrue("Rent $i: ${all()}", has("Rent $i"))
            for (i in 1..12) scroll(300f)
            assertTrue(all().toString(), has(s(R.string.render_more_results)))
        }
    }
}
