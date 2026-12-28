package nl.detussenpartij.tick.core.notify

import android.content.Context
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.MemoryAccountStore
import nl.detussenpartij.tick.core.account.Sessions
import nl.detussenpartij.tick.core.testing.PushSeal
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The keys for pushes on the phone: one pair per login, kept over starts of the app, and gone with the login. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PushKeyringTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences(PrefsPushKeyStore.FILE, Context.MODE_PRIVATE)
    private val sam = Account("https://tick.test", "tick_sam", "u1")
    private val alex = Account("https://tick.test", "tick_alex", "u2")
    private var now = 1_900_000_000_000L
    private val sessions = Sessions(MemoryAccountStore(sam))

    // A new one each time, as after a start of the app: what counts is what is stored.
    private val ring get() = PushKeyring(PrefsPushKeyStore(context)) { now }

    @Test fun `made once and kept, also over a start of the app`() {
        assertTrue(prefs.all.isEmpty())
        val mark = sessions.current()!!
        assertNull("nothing is made by looking", ring.open(mark, "x"))
        assertTrue(prefs.all.isEmpty())
        val keys = ring.ofOrNew(mark)!!
        assertArrayEquals(keys.publicKey, ring.ofOrNew(mark)!!.publicKey)
        assertEquals("hello", ring.open(mark, PushSeal.seal("hello", keys)))
        assertEquals("the same person with a new key of the account", "hello", ring.open(Sessions(MemoryAccountStore(sam.copy(token = "tick_new"))).current()!!, PushSeal.seal("hello", keys)))
    }

    @Test fun `of another person or another Tick they are not`() {
        val keys = ring.ofOrNew(sessions.current()!!)!!
        for (other in listOf(alex, sam.copy(base = "https://other.test"), sam.copy(userId = ""))) {
            val mark = Sessions(MemoryAccountStore(other)).current()!!
            assertNull(ring.open(mark, PushSeal.seal("hello", keys)))
        }
        val theirs = ring.ofOrNew(Sessions(MemoryAccountStore(alex)).current()!!)!!
        assertFalse(theirs.publicKey.contentEquals(keys.publicKey))
    }

    @Test fun `work for a login that is over makes, opens and removes nothing`() {
        val old = sessions.current()!!
        val keys = ring.ofOrNew(old)!!
        sessions.end(mayReturn = true)
        assertNull("not between two logins either", ring.open(old, PushSeal.seal("hello", keys)))
        ring.clear()
        assertTrue("nothing stays", prefs.all.isEmpty())
        val mark = sessions.begin(alex)
        val theirs = ring.ofOrNew(mark)!!
        val stored = prefs.all.toMap()
        assertNull(ring.ofOrNew(old))
        assertFalse(ring.renew(old))
        ring.drop(old)
        assertEquals(stored, prefs.all.toMap())
        assertEquals("hello", ring.open(mark, PushSeal.seal("hello", theirs)))
    }

    @Test fun `broken in the file counts as lost, and new ones are made`() {
        val mark = sessions.current()!!
        for (name in listOf("secret", "public", "auth", "owner")) for (value in listOf(null, "", "AA", "not base64!")) {
            val keys = ring.ofOrNew(mark)!!
            prefs.edit().putString(name, value).commit()
            assertNull("$name $value", ring.open(mark, PushSeal.seal("hello", keys)))
            assertFalse("$name $value", ring.ofOrNew(mark)!!.publicKey.contentEquals(keys.publicKey))
        }
    }

    @Test fun `made anew at most once per six hours, also over a start of the app`() {
        val mark = sessions.current()!!
        val first = ring.ofOrNew(mark)!!
        assertTrue(ring.renew(mark))
        val second = ring.ofOrNew(mark)!!
        assertFalse(second.publicKey.contentEquals(first.publicKey))
        assertFalse(second.auth.contentEquals(first.auth))
        now += PushKeyring.RENEW_MS - 1
        assertFalse(ring.renew(mark))
        ring.drop(mark) // the server stopped offering push and began again: that does not start the count anew
        assertNotNull(ring.ofOrNew(mark))
        assertFalse(ring.renew(mark))
        now += 1
        assertTrue(ring.renew(mark))
        now -= 24 * PushKeyring.RENEW_MS
        assertTrue("the clock was set back: not shut for a day", ring.renew(mark))
    }
}
