package nl.detussenpartij.tick.ui

import androidx.room.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.store.room.RoomStore
import nl.detussenpartij.tick.core.store.room.TickDatabase
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * However many screens, bars and features look at the tasks, one change makes the phone read them once: the counts are
 * of the queries the database gets, on the real screens with the real database (in memory).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OneReadTest {
    private val queries = ConcurrentHashMap<String, AtomicInteger>()
    private val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), TickDatabase::class.java)
        .setQueryCallback({ sql, _ -> queries.getOrPut(sql) { AtomicInteger() }.incrementAndGet() }, Runnable::run).build()

    private fun count(vararg parts: String): Int = queries.filterKeys { sql -> sql.startsWith("SELECT") && parts.all { it in sql } }.values.sumOf { it.get() }
    private val open get() = count("FROM tasks", "done = 0")
    private val done get() = count("FROM tasks", "done = 1")

    /** Until the database was left alone for a while. */
    private fun AppStage.quiet() {
        var before = -1
        var same = 0
        repeat(200) {
            settle()
            Thread.sleep(10)
            val now = queries.values.sumOf { it.get() }
            same = if (now == before) same + 1 else 0
            before = now
            if (same == 12) return
        }
    }

    /** What the database is asked for one tick on [screens], without a connection: one change of the tasks. */
    private fun oneTick(vararg screens: Screen): String {
        val tick = SampleTick("en", store = RoomStore(Dispatchers.IO) { db })
        val stack = BackStack(screens.toList())
        var said = ""
        appStage(tick, content = { Shell(tick.features, stack) }) {
            quiet()
            assertTrue("the screen is there: ${all()}", all().size > 5)
            tick.server.offline = true
            queries.clear()
            runBlocking { tick.repo.setDone("passport", null) }
            quiet()
            said = "open $open, done $done"
        }
        db.close()
        return said
    }

    private val tasks = Screen.Destination(Dest.TASKS, TaskView.All.arg)

    @Test fun `a tick on a list`() = assertEquals("open 1, done 1", oneTick(tasks))

    @Test fun `a tick on Today`() = assertEquals("open 1, done 1", oneTick(Screen.Destination(Dest.TODAY)))

    @Test fun `a tick on the Calendar`() = assertEquals("open 1, done 1", oneTick(tasks, Screen.Destination("calendar")))

    @Test fun `a tick with a task open`() = assertEquals("open 1, done 1", oneTick(tasks, Screen.Destination(Dest.TASK, "birthday")))
}
