package nl.detussenpartij.tick.feature

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.feature.manager.ListLine
import nl.detussenpartij.tick.feature.manager.ManagerRules
import nl.detussenpartij.tick.feature.manager.ManagerText
import nl.detussenpartij.tick.feature.manager.Words
import nl.detussenpartij.tick.logic.ReviewAge
import nl.detussenpartij.tick.logic.ReviewPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/**
 * What Tidy up shows, without a screen ([ManagerRules], [ManagerText]): the start page (`buildPage` in
 * public/manager.js), a card (`showCard`, `ageText`) and what it says after saving (`saveDays`). The rule for what is
 * old is `Review` in `:logic`, tested after test/review.test.ts; the round itself is `ReviewRound` (ReviewRoundTest).
 */
class ManagerLogicTest {
    private val now = Instant.parse("2030-01-09T10:15:00Z")
    private val prefs = ReviewPrefs(on = true, newDays = 30, seenDays = 90)
    private var position = 0

    private fun task(id: String, list: String, created: String?, vararg more: Pair<String, JsonElement>): Task = Task.fromJson(buildJsonObject {
        put("id", id)
        put("title", "Task $id")
        put("list", list)
        put("position", ++position)
        if (created != null) put("created_at", created)
        for ((k, v) in more) put(k, v)
    })!!

    private fun list(name: String, id: String? = "list-$name", review: Boolean? = null) =
        TaskList.fromJson(buildJsonObject { put("name", name); if (id != null) put("id", id); put("open", 0); if (review != null) put("review", review) })!!

    private val open = listOf(
        task("old", "Home", "2029-08-30T09:00:00.000Z"),
        task("older-seen", "Home", "2029-01-01T09:00:00.000Z", "reviewed_at" to JsonPrimitive("2029-10-01T09:00:00.000Z")), // 100 days ago
        task("seen", "Home", "2029-01-01T09:00:00.000Z", "reviewed_at" to JsonPrimitive("2029-12-01T09:00:00.000Z")), // 39 days: not old again
        task("fresh", "Work", "2029-12-20T09:00:00.000Z"),
        task("work", "Work", "2029-11-01T09:00:00.000Z"),
        task("hobby", "Hobby", "2029-06-01T09:00:00.000Z"),
        task("new-here", "Draft", null), // made on this phone a moment ago
        task("pinned", "Home", "2029-01-01T09:00:00.000Z", "pinned" to JsonPrimitive(true)),
        task("sub", "Home", "2029-01-01T09:00:00.000Z", "parent_id" to JsonPrimitive("old")),
        task("planned", "Home", "2029-01-01T09:00:00.000Z", "remind_at" to JsonPrimitive("2030-02-01T09:00:00.000Z")),
    )
    private val lists = listOf(list("Home"), list("Work"), list("Hobby", review = false), list("Draft", id = null))

    /** `buildPage`: the old tasks without the lists that are left alone; per list the number as if it were included. */
    @Test fun `the page counts the old tasks, and per list what including it would bring`() {
        val page = ManagerRules.page(open, lists, prefs, now)
        // The one seen longest ago first (made in August, the other looked at in October): the order of the cards.
        assertEquals(listOf("old", "older-seen", "work"), page.stale)
        assertEquals(30, page.newDays)
        assertEquals(90, page.seenDays)
        assertEquals(
            listOf(ListLine("Home", "list-Home", 2, true), ListLine("Work", "list-Work", 1, true), ListLine("Hobby", "list-Hobby", 1, false), ListLine("Draft", null, 0, true)),
            page.lists,
        )
    }

    @Test fun `other day settings, and nothing old`() {
        val strict = ManagerRules.page(open, lists, ReviewPrefs(on = true, newDays = 10, seenDays = 30), now)
        assertEquals(listOf("old", "older-seen", "work", "seen", "fresh"), strict.stale)
        assertEquals(emptyList<String>(), ManagerRules.page(open.filter { it.id == "fresh" || it.id == "new-here" }, lists, prefs, now).stale)
        assertEquals(emptyList<String>(), ManagerRules.page(emptyList(), emptyList(), prefs, now).stale)
    }

    /** `showCard`: title, list, the age from when it was last looked at, and the notes cut off at 140. */
    @Test fun `a card says how long the task was not looked at`() {
        val card = ManagerRules.card(open[0], now)
        assertEquals("Task old", card.title)
        assertEquals("Home", card.list)
        assertEquals(ReviewAge(ReviewAge.Unit.MONTHS, 4), card.age)
        assertNull(card.notes)
        // Looked at 100 days ago: three months, whatever its age.
        assertEquals(ReviewAge(ReviewAge.Unit.MONTHS, 3), ManagerRules.card(open[1], now).age)
        val long = task("n", "Home", "2029-12-01T09:00:00.000Z", "description" to JsonPrimitive("  " + "word ".repeat(40)))
        val notes = ManagerRules.card(long, now).notes!!
        // 140 characters, without the space it would end on, and the dots.
        assertEquals("word ".repeat(28).trimEnd() + "…", notes)
        assertEquals(ReviewAge(ReviewAge.Unit.WEEKS, 5), ManagerRules.card(long, now).age)
    }

    /** `topOf`: above the other open tasks of its list; nothing to do when it is there already. */
    @Test fun `move to top puts the task above the others of its list`() {
        val work = open.first { it.id == "work" }
        val top = ManagerRules.top(work, open, now)!!
        assertEquals(true, top < open.filter { it.list == "Work" }.minOf { it.position })
        val first = open.first { it.id == "old" }
        assertNull("the highest of its list already", ManagerRules.top(first, open, now))
        assertNull("alone in its list", ManagerRules.top(open.first { it.id == "hobby" }, open, now))
    }

    /** `plural(...)` in manager.js: mgr.count, and `ageText`. */
    @Test fun `the sentences with a number have their own word for one`() {
        assertEquals(Words(R.string.mgr_count_one), ManagerText.count(1))
        assertEquals(Words(R.string.mgr_count, listOf(7)), ManagerText.count(7))
        assertEquals(Words(R.string.mgr_age_days_one), ManagerText.age(ReviewAge(ReviewAge.Unit.DAYS, 1)))
        assertEquals(Words(R.string.mgr_age_days, listOf(13L)), ManagerText.age(ReviewAge(ReviewAge.Unit.DAYS, 13)))
        assertEquals(Words(R.string.mgr_age_weeks_one), ManagerText.age(ReviewAge(ReviewAge.Unit.WEEKS, 1)))
        assertEquals(Words(R.string.mgr_age_weeks, listOf(8L)), ManagerText.age(ReviewAge(ReviewAge.Unit.WEEKS, 8)))
        assertEquals(Words(R.string.mgr_age_months_one), ManagerText.age(ReviewAge(ReviewAge.Unit.MONTHS, 1)))
        assertEquals(Words(R.string.mgr_age_months, listOf(4L)), ManagerText.age(ReviewAge(ReviewAge.Unit.MONTHS, 4)))
    }

    /** `saveDays`: set.saved, or set.save_failed with the reason (set.online_only without a connection). */
    @Test fun `what the app says after saving the days or a list`() {
        assertEquals(Words(R.string.set_saved), ManagerText.saved(Online.Ok()))
        assertNull(ManagerText.failed(Online.Ok()))
        val offline = Words(R.string.set_save_failed, listOf(Words(R.string.set_online_only)))
        assertEquals(offline, ManagerText.saved(Online.Offline))
        assertEquals(offline, ManagerText.failed(Online.Offline))
        // The server of today takes settings from the web app only.
        assertEquals(Words(R.string.nat_web_only), ManagerText.saved(Online.Refused("err.forbidden", "Forbidden")))
        assertEquals(Words(R.string.set_save_failed, listOf("Too many")), ManagerText.failed(Online.Refused("err.rate", "Too many")))
        assertEquals(Words(R.string.set_save_failed, listOf(Words(R.string.err_invalid_review_days))), ManagerText.INVALID)
    }
}
