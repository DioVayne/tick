package nl.detussenpartij.tick.core.account

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The login lives where the current app keeps it (`Prefs.java`: file `tick`, keys `base`, `token`, `userId`). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PrefsAccountStoreTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = context.getSharedPreferences("tick", Context.MODE_PRIVATE)

    @Test fun `finds the login the current app stored`() {
        prefs.edit().putString("base", "https://tick.example.com").putString("token", "tick_fromtheoldapp").putString("userId", "u1").commit()
        assertEquals(Account("https://tick.example.com", "tick_fromtheoldapp", "u1"), PrefsAccountStore(context).load())
    }

    @Test fun `stores under the same names, and forgetting keeps the address and what else is in the file`() {
        val store = PrefsAccountStore(context)
        assertNull(store.load())
        assertEquals("", store.base())
        prefs.edit().putString("deviceStatus", "something of the current app").commit()
        store.save(Account("https://tick.example.com", " tick_key ", "u2"))
        assertEquals(mapOf("base" to "https://tick.example.com", "token" to "tick_key", "userId" to "u2", "deviceStatus" to "something of the current app"), prefs.all)

        store.clearLogin()
        assertNull(store.load())
        assertEquals("https://tick.example.com", store.base())
        assertEquals(mapOf("base" to "https://tick.example.com", "deviceStatus" to "something of the current app"), prefs.all)
    }

    @Test fun `the kind of the key is kept under its own name, and goes with the key`() {
        val store = PrefsAccountStore(context)
        store.save(Account("https://tick.example.com", "tick_app", "u1", Account.KIND_APP))
        assertEquals("app", prefs.getString("keyKind", null))
        assertEquals(Account("https://tick.example.com", "tick_app", "u1", "app"), PrefsAccountStore(context).load())
        assertTrue(PrefsAccountStore(context).load()!!.opensWebPages)

        // Another login without a kind (a pasted key, an older server): the kind of the key before it is not inherited.
        store.save(Account("https://tick.example.com", "tick_pasted", "u1"))
        assertFalse(prefs.contains("keyKind"))
        assertFalse(store.load()!!.opensWebPages)

        store.save(Account("https://tick.example.com", "tick_app2", "u1", Account.KIND_APP))
        store.clearLogin()
        assertFalse("logging out forgets it", prefs.contains("keyKind"))
    }

    @Test fun `a login the current app made has no kind, so it opens no web pages`() {
        prefs.edit().putString("base", "https://tick.example.com").putString("token", "tick_fromtheoldapp").putString("userId", "u1").commit()
        val account = PrefsAccountStore(context).load()!!
        assertEquals("", account.kind)
        assertFalse(account.opensWebPages)
        // Only the exact word counts, whatever ended up in the file.
        prefs.edit().putString("keyKind", "full").commit()
        assertFalse(PrefsAccountStore(context).load()!!.opensWebPages)
    }

    @Test fun `a build with a fixed address starts on it, a key from before user ids still counts`() {
        val store = PrefsAccountStore(context, defaultBase = "https://app.example.com")
        assertEquals("https://app.example.com", store.base())
        assertNull("an address alone is no login", store.load())
        prefs.edit().putString("token", "tick_old").commit()
        assertEquals(Account("https://app.example.com", "tick_old", ""), store.load())
        store.setBase("https://other.example.com")
        assertEquals("https://other.example.com", store.base())
    }

    @Test fun `another key the app before this one stored has no kind, the same key keeps it`() {
        val store = PrefsAccountStore(context)
        store.save(Account("https://tick.example.com", "tick_app", "u1", Account.KIND_APP))
        // As `Prefs.setToken` writes it, after a return.
        prefs.edit().putString("token", "tick_app").commit()
        assertTrue(store.load()!!.opensWebPages)
        prefs.edit().putString("token", "tick_other").commit()
        assertFalse(store.load()!!.opensWebPages)
        prefs.edit().remove("keyKindOf").commit()
        assertTrue("stored by an earlier version", store.load()!!.opensWebPages)
    }
}
