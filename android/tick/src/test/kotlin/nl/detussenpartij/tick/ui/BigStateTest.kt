package nl.detussenpartij.tick.ui

import android.content.Context
import android.os.Binder
import android.os.Bundle
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

/** What the screens keep for later, when it is more than Android takes over in one piece ([BigState]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BigStateTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val dir get() = File(context.noBackupFilesDir, "state")
    private fun files(): Int = dir.listFiles()?.size ?: 0
    private fun state(chars: Int) = Bundle().apply {
        putString("text", "x".repeat(chars))
        putBundle("screen", Bundle().apply { putStringArrayList("steps", arrayListOf("one", "two")) })
    }

    /** What a screen of the app hands over, as Android gives it back. */
    private fun kept(by: BigState, chars: Int): Bundle = state(chars).also(by::save)

    @After fun clean() = BigState.wipe(context)

    @Test fun `an ordinary state goes to Android as it is, and nothing is written`() {
        val out = kept(BigState(context), 20_000)
        assertEquals(20_000, out.getString("text")?.length)
        assertEquals(0, files())
        assertSame(out, BigState(context).restore(out))
    }

    @Test fun `a large one comes back whole, also twice and after the process was stopped`() {
        val out = kept(BigState(context), 3_000_000)
        assertEquals(1, out.size())
        assertEquals(1, files())
        fun check(back: Bundle?) {
            assertEquals(3_000_000, back?.getString("text")?.length)
            assertEquals(listOf("one", "two"), back?.getBundle("screen")?.getStringArrayList("steps"))
        }
        check(BigState(context).restore(out))
        // Android may use the same state once more: the activity was stopped again before it kept a new one.
        check(BigState(context).restore(out))
        BigState.forget()
        check(BigState(context).restore(out))
    }

    @Test fun `the file goes with the next state, and when the activity ends`() {
        val first = BigState(context)
        kept(first, 1_000_000)
        kept(first, 1_000_000)
        assertEquals("the older one is gone", 1, files())
        val next = BigState(context)
        next.restore(kept(first, 1_000_000))
        kept(next, 10)
        assertEquals(0, files())
        kept(next, 1_000_000)
        next.end()
        assertEquals(0, files())
    }

    @Test fun `when the account leaves the phone nothing of its screens is left`() {
        val out = kept(BigState(context), 1_000_000)
        BigState.wipe(context)
        assertEquals(0, files())
        assertNull(BigState(context).restore(out))
    }

    @Test fun `a fresh start clears what a swiped-away app left, and not what an open screen still needs`() {
        kept(BigState(context), 1_000_000)
        BigState.forget()
        val out = kept(BigState(context), 1_000_000)
        assertEquals(2, files())
        assertNull(BigState(context).restore(null))
        val until = System.currentTimeMillis() + 3_000
        while (files() > 1 && System.currentTimeMillis() < until) Thread.sleep(10)
        assertEquals(1, files())
        BigState.forget()
        assertEquals(1_000_000, BigState(context).restore(out)?.getString("text")?.length)
    }

    @Test fun `a file that cannot be read, or is of another version, gives an empty start and no crash`() {
        for (spoil in listOf<(File) -> Unit>({ it.writeBytes(byteArrayOf()) }, { it.writeText("9999 other\n{}") }, { f -> f.writeBytes(f.readBytes().copyOf(500)) }, { it.delete() })) {
            val out = kept(BigState(context), 1_000_000)
            BigState.forget()
            dir.listFiles()!!.forEach(spoil)
            assertNull(BigState(context).restore(out))
            BigState.wipe(context)
        }
    }

    @Test fun `something that only lives in memory does not stop the app`() {
        val big = state(1_000_000).apply { putBinder("binder", Binder()) }
        BigState(context).save(big)
        assertEquals(1, big.size())
        assertTrue(BigState(context).restore(big)?.getBinder("binder") != null)
    }
}
