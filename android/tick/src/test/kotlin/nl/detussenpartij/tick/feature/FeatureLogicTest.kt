package nl.detussenpartij.tick.feature

import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.account.AddressCheck
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.net.ServerError
import nl.detussenpartij.tick.core.store.OpType
import nl.detussenpartij.tick.core.sync.AsideChange
import nl.detussenpartij.tick.core.data.FirstUse
import nl.detussenpartij.tick.core.tasklist.TaskView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import nl.detussenpartij.tick.feature.account.LoginText
import nl.detussenpartij.tick.feature.account.Message
import nl.detussenpartij.tick.feature.settings.SettingsText
import nl.detussenpartij.tick.feature.tasks.Empty

/** The small decisions inside the features: which text goes with which answer. */
class FeatureLogicTest {
    @Test fun `an empty list says what kind of empty it is`() {
        val home = TaskView.OneList("Home")
        for (view in listOf(TaskView.All, home, TaskView.Inbox)) {
            assertEquals("emptied: the party", R.string.render_nothing_to_do, Empty.open(view, FirstUse.KNOWN))
            assertEquals(R.string.render_nothing_to_do, Empty.open(view, FirstUse.TIP))
            assertEquals("nothing known yet", R.string.render_list_empty, Empty.open(view, FirstUse.UNKNOWN))
        }
        assertEquals(R.string.render_first_task, Empty.open(TaskView.All, FirstUse.BEGINNER))
        assertEquals(R.string.render_list_empty, Empty.open(home, FirstUse.BEGINNER))
        assertEquals(R.string.render_nothing_done, Empty.done(synced = true, offline = true))
        assertEquals(R.string.render_done_offline, Empty.done(synced = false, offline = true))
        assertEquals(R.string.render_loading, Empty.done(synced = false, offline = false))
    }

    // ---------- logging in ----------

    @Test fun `an address that does not work says why, with the address`() {
        assertNull(LoginText.address(AddressCheck.Ok("https://tick.example.com")))
        assertEquals(Message(R.string.nat_address_invalid), LoginText.address(AddressCheck.Invalid))
        assertEquals(Message(R.string.nat_address_not_tick, listOf("tick.example.com")), LoginText.address(AddressCheck.NotTick("https://tick.example.com")))
        assertEquals(Message(R.string.nat_address_unreachable, listOf("tick.example.com:8443")), LoginText.address(AddressCheck.Unreachable("https://tick.example.com:8443")))
    }

    @Test fun `the server's error keys become the app's texts, and an unknown one the general text`() {
        fun refused(key: String?, vars: Map<String, String> = emptyMap(), status: Int = 401) = LoginResult.Refused(status, ServerError(key, vars, "the server's own words"))
        assertNull(LoginText.login(LoginResult.Ok(Account("https://tick.example.com", "tick_x", "u1")), withKey = false))
        assertEquals(Message(R.string.err_login_failed), LoginText.login(refused("err.login_failed"), withKey = false))
        assertEquals(Message(R.string.err_too_many_attempts), LoginText.login(refused("err.too_many_attempts", status = 429), withKey = false))
        assertEquals(Message(R.string.err_account_suspended, listOf("help@example.com")), LoginText.login(refused("err.account_suspended", mapOf("email" to "help@example.com"), 403), withKey = false))
        assertEquals(Message(R.string.err_account_suspended_plain), LoginText.login(refused("err.account_suspended", status = 403), withKey = false))
        assertEquals(Message(R.string.err_account_suspended_plain), LoginText.login(refused("err.account_suspended_plain", status = 403), withKey = true))
        assertEquals(Message(R.string.nat_login_error), LoginText.login(refused("err.something_new"), withKey = false))
        assertEquals(Message(R.string.nat_login_error), LoginText.login(refused(null), withKey = false))
        assertEquals("a key the server does not know", Message(R.string.nat_key_wrong), LoginText.login(refused("err.unauthorized"), withKey = true))
        assertEquals(Message(R.string.nat_login_offline), LoginText.login(LoginResult.Offline, withKey = false))
        assertEquals(Message(R.string.nat_login_error), LoginText.login(LoginResult.Failed(500, ServerError.NONE), withKey = true))
    }

    // ---------- Settings ----------

    @Test fun `a change that was not saved says why in the app's words, the server's, or with the number of the answer`() {
        fun change(key: String?, message: String?, status: Int = 400) = AsideChange(1, OpType.UPDATE, "a", "Call Sam", status, key, message, 0)
        assertEquals(R.string.err_forbidden, SettingsText.known("err.forbidden"))
        assertEquals(R.string.err_not_found, SettingsText.known("err.not_found"))
        assertNull(SettingsText.known("err.too_long"))
        assertNull(SettingsText.known(null))
        assertEquals("title is longer than 500 characters", SettingsText.reason(change("err.too_long", " title is longer than 500 characters ")))
        assertEquals("502", SettingsText.reason(change(null, null, 502)))
        assertEquals("400", SettingsText.reason(change(null, "  ")))
    }
}
