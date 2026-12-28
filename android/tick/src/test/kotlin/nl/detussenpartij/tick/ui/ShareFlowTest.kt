package nl.detussenpartij.tick.ui

import android.content.Intent
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.notify.Notices
import nl.detussenpartij.tick.core.model.TaskList
import nl.detussenpartij.tick.core.sharing.Claim
import nl.detussenpartij.tick.core.sharing.ShareRules
import nl.detussenpartij.tick.core.sharing.TaskShare
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.lists.ListMenuRules
import nl.detussenpartij.tick.screenshots.ShareServer
import nl.detussenpartij.tick.screenshots.ShareTick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Sharing in the whole app on a (Robolectric) screen, with the app's real texts, shell, data layer and sync, against
 * a small Tick server in memory ([ShareServer]): what a tap does, on the screen and on the server. The rules are
 * tested without a screen in `:core` (SharingTest); how it looks in ShareScreenshotTest.
 *
 * A tap here is the action a screen reader would do on the element with that name, so the tests also hold the screens
 * to their labels. Each flow runs in English and in Dutch, with the texts the app itself would show.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ShareFlowTest {
    @Before fun fresh() = nothingSaid()

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)

    private fun app(share: ShareTick, lang: String, vararg screens: Screen = arrayOf(tasks()), act: AppStage.(BackStack) -> Unit) {
        val stack = BackStack(screens.toList())
        appStage(share.tick, lang, content = { Shell(share.tick.features, stack) }) { act(stack) }
    }

    private fun both(flow: (lang: String) -> Unit) = listOf("en", "nl").forEach { lang ->
        nothingSaid()
        flow(lang)
    }

    private fun toast(): String? = saidLast()

    private fun ShareTick.shareOf(id: String): TaskShare? = runBlocking { tick.repo.task(id)?.let(TaskShare::of) }

    // ---------- a shared task ----------

    @Test fun `share a task with Alex and remove him again`() = both { lang ->
        val share = ShareTick(lang)
        val title = share.open().first { it.id == "passport" }.title
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            // Nobody yet: the line asks, and a tap opens the window with the people of this Tick and a field.
            click(s(R.string.add_share))
            assertTrue("the window: ${all()}", has(s(R.string.share_title, title)))
            click(s(R.string.share_send))
            assertTrue("nobody is chosen yet: ${all()}", has(s(R.string.nat_share_who_first)))
            assertTrue("the people: ${all()}", has("Alex") && has("Sanne") && has(s(R.string.share_to_placeholder_other)))
            click("Alex")
            assertEquals("choosing is not sending", emptyList<String>(), share.share.asked)
            // The phone is turned: the choice is still there.
            turn(891)
            assertEquals(true, selected("Alex"))
            turn(411)
            click(s(R.string.share_send))
            assertFalse("the window closes", has(s(R.string.share_title, title)))
            assertEquals(listOf("POST /api/shares"), share.share.asked)
            assertEquals(s(R.string.share_sent, "Alex"), toast())
            // The task came back from the server with Alex on it, waiting for his answer.
            assertEquals(listOf("Alex" to false), share.shareOf("passport")!!.members.map { it.name to it.accepted })
            assertTrue("the line: ${all()}", has(s(R.string.add_share_set) + " Alex") && has(s(R.string.share_pending)) && has(s(R.string.share_hint)))

            // Removing asks first; Cancel leaves him on it.
            val remove = "Alex: " + s(R.string.share_remove)
            click(remove)
            assertTrue(has(s(R.string.share_remove_confirm, "Alex", title)))
            click(s(R.string.dialog_cancel))
            assertFalse(has(s(R.string.share_remove_confirm, "Alex", title)))
            click(remove)
            click(s(R.string.share_remove))
            assertEquals("DELETE /api/shares/s101", share.share.asked.last())
            assertNull(share.shareOf("passport"))
            assertTrue("the line asks again: ${all()}", has(s(R.string.add_share)))
        }
    }

    @Test fun `a name the server does not know is said under the field, and without a connection sharing waits`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            click(s(R.string.add_share))
            type(s(R.string.share_to_placeholder_other), "nobody@example.com")
            click(s(R.string.share_send))
            assertTrue("the server's reason: ${all()}", has(if (lang == "nl") "Er is geen account met die naam of dat e-mailadres." else "There is no account with that name or email address."))
            assertNull(share.shareOf("passport"))
            // By e-mail address of someone who has an account.
            type(s(R.string.share_to_placeholder_other), "sanne@example.com")
            enter(s(R.string.share_to_placeholder_other))
            assertEquals(listOf("Sanne"), share.shareOf("passport")!!.members.map { it.name })

            share.tick.server.offline = true
            click(s(R.string.add_share_set) + " Sanne")
            click("Alex")
            click(s(R.string.share_send))
            assertTrue(has(s(R.string.share_online_only)))
            assertEquals(listOf("Sanne"), share.shareOf("passport")!!.members.map { it.name })
        }
    }

    @Test fun `a task of your own shows everyone with their state, and someone else's task lets you stop sharing`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "birthday")) {
            assertTrue("two people: ${all()}", has(s(R.string.add_share_set) + " Alex, Sanne"))
            assertTrue(has(s(R.string.share_accepted)) && has(s(R.string.share_pending)))
            assertTrue(canClick("Alex: " + s(R.string.share_remove)) && canClick("Sanne: " + s(R.string.share_remove)))
        }
        val title = share.open().first { it.id == "parcel" }.title
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            // Alex's task: he is the owner; Sam sees the others, and can only take himself off.
            assertTrue("from whom: ${all()}", has(s(R.string.add_share_set) + " Alex, Sanne") && has(s(R.string.share_owner)) && has(s(R.string.share_you)))
            assertFalse("only the owner invites", canClick(s(R.string.add_share_set) + " Alex, Sanne"))
            assertFalse(has("Sanne: " + s(R.string.share_remove)))
            click(s(R.string.share_you) + ": " + s(R.string.share_leave))
            assertTrue(has(s(R.string.share_leave_confirm, title)))
            click(s(R.string.share_leave))
            assertEquals("DELETE /api/shares/m-parcel", share.share.asked.last())
            // Gone from Sam's lists; the panel closed with it.
            assertTrue(share.open().none { it.id == "parcel" })
            assertFalse(has(s(R.string.share_hint)))
        }
    }

    @Test fun `a new task is shared right after it is made, and without a connection the app says that it follows, and it does`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Plan the trip")
            click(s(R.string.add_share))
            click("Alex")
            assertTrue("chosen: ${all()}", has(s(R.string.add_share_set) + " Alex"))
            click(s(R.string.ui_add))
            val made = share.open().first { it.title == "Plan the trip" }
            assertEquals(listOf("POST /api/tasks", "POST /api/shares"), share.share.asked)
            assertEquals(s(R.string.share_sent, "Alex"), toast())
            assertEquals(listOf("Alex"), share.shareOf(made.id)!!.members.map { it.name })
            // On its row: it waits for Alex. (The composer stays open for a next task; going back shows the list.)
            back()
            assertTrue("the mark: ${all()}", has(s(R.string.share_waiting_for, "Alex")))

            share.tick.server.offline = true
            share.share.asked.clear()
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Pack the bags")
            click(s(R.string.add_share))
            click("Sanne")
            click(s(R.string.ui_add))
            assertEquals(lastToast(s(R.string.nat_later_follows)), toast())
            assertNull(share.open().first { it.title == "Pack the bags" }.let(TaskShare::of))
            share.tick.server.offline = false
            runBlocking { share.tick.repo.refresh() }
            settle()
            assertEquals(listOf("POST /api/tasks", "POST /api/shares"), share.share.asked)
            assertEquals(s(R.string.share_sent, "Sanne"), toast())
        }
    }

    // ---------- invitations ----------

    @Test fun `accept an invitation to a task and decline one to a list`() = both { lang ->
        val share = ShareTick(lang)
        val (_, _, cabin) = share.share.invites.single()
        val (_, _, camping) = share.share.listInvites.single()
        app(share, lang) {
            val task = s(R.string.share_invite_shared, "Alex", cabin)
            val list = s(R.string.slist_invite, "Sanne", camping, 2)
            assertTrue("both wait on top of the tasks: ${all()}", has(task) && has(list))
            click(s(R.string.share_accept) + ": " + task)
            assertEquals("POST /api/shares/i1/accept", share.share.asked.last())
            assertEquals(s(R.string.share_accepted_toast), toast())
            assertFalse(has(task))
            // The task is in the Inbox now, as Alex's.
            val got = share.open().first { it.title == cabin }
            assertEquals("Alex", TaskShare.of(got)!!.owner.name)
            assertTrue("its mark: ${all()}", has(s(R.string.share_with, "Alex")))

            click(s(R.string.share_decline) + ": " + list)
            assertEquals("POST /api/shared-lists/sl9/decline", share.share.asked.last())
            assertEquals(s(R.string.nat_share_declined), toast())
            assertFalse(has(list))
        }
    }

    @Test fun `a tap on the notification of an invitation opens the invitations, fetched again`() = both { lang ->
        val share = ShareTick(lang)
        // The phone did not hear of this one yet.
        share.share.invites += Triple("i2", share.share.sanne, "Paint the fence")
        val intent = Intent().putExtra(Notices.EXTRA_URL, "/?share=i2")
        assertEquals(OpenRequest(screen = Dest.SHARE_INVITES), OpenRequests.read(intent))
        assertEquals(Dest.LIST_INVITES, OpenRequests.inviteScreen("https://tick.example.com/?listInvite=sl9"))
        assertNull(OpenRequests.inviteScreen("/?task=abc&geo=1"))
        app(share, lang) { stack ->
            OpenRequests.accept(intent)
            settle()
            assertEquals(Dest.SHARE_INVITES, (stack.screens.last() as Screen.Destination).id)
            val fence = s(R.string.share_invite_shared, "Sanne", "Paint the fence")
            assertTrue("the sheet: ${all()}", has(s(R.string.nat_invites_title)) && has(fence))
            click(s(R.string.share_decline) + ": " + fence, last = true)
            click(s(R.string.share_decline) + ": " + s(R.string.share_invite_shared, "Alex", share.share.invites.single().third), last = true)
            assertTrue("nothing left: ${all()}", has(s(R.string.nat_invites_none)))
            back()
            assertFalse(has(s(R.string.nat_invites_title)))
        }
    }

    // ---------- a shared list ----------

    @Test fun `claim a task of a shared list and let it go`() = both { lang ->
        val share = ShareTick(lang)
        val shop = share.share.lists.keys.first()
        fun claim(id: String) = runBlocking { ShareRules.claim(share.tick.repo.task(id)!!, "u1") }
        app(share, lang, tasks(TaskView.OneList(shop))) {
            assertTrue("free, mine and someone else's: ${all()}", has(s(R.string.slist_i_take)) && has(s(R.string.slist_you_take)) && has(s(R.string.slist_takes, "Alex")))
            // On Alex's name: only he ticks it.
            val charcoal = share.open().first { it.id == "charcoal" }.title
            assertFalse(canClick(s(R.string.render_check_named, charcoal)))
            assertTrue("a button of its own in the row: ${all()}", isButton(s(R.string.slist_i_take)) && fingerRoom(s(R.string.slist_i_take)) >= 47.9f)
            click(s(R.string.slist_i_take))
            assertEquals(Claim.Mine, claim("shopping"))
            assertEquals("PATCH /api/tasks/shopping", share.share.asked.last())
            assertEquals("u1", share.share.claimed["shopping"]?.id)
            assertFalse(has(s(R.string.slist_i_take)))

            // Letting go is on the row as well: a button of its own there, next to the one that opens the task.
            assertTrue("a screen reader has a stop at it: ${all()}", isButton(s(R.string.slist_you_take)))
            assertTrue("room for a finger", fingerRoom(s(R.string.slist_you_take)) >= 47.9f)
            click(s(R.string.slist_you_take))
            val mine = listOf("shopping", "cake").single { claim(it) == Claim.Free }
            assertNull(share.share.claimed[mine])

            // The task itself has no line for it, as in the web app; it has "notify me", for this one task.
            click(share.open().first { it.id == "shopping" }.title)
            for (text in listOf(R.string.slist_i_take, R.string.slist_you_take, R.string.slist_release)) assertFalse("${s(text)}: ${all()}", has(s(text)))
            click(s(R.string.slist_watch))
            assertTrue(ShareRules.watched(runBlocking { share.tick.repo.task("shopping")!! }))

            // A task on Alex's name, opened: its box says whose it is and does not tick (detail.js disables it).
            back()
            click(charcoal)
            assertTrue("the box: ${all()}", has(s(R.string.slist_claimed_by, "Alex")))
            assertFalse(canClick(s(R.string.slist_claimed_by, "Alex")))
            assertFalse(has(s(R.string.render_check_named, charcoal)))
        }
    }

    @Test fun `a task in a shared list says whose it is too, without the people under it`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "charcoal")) {
            assertTrue("with whom: ${all()}", has(s(R.string.add_share_set) + " Alex"))
            assertFalse("asks nothing: ${all()}", has(s(R.string.share_with_someone)))
            // The people with their states are with the list; here only a copy can be sent, to someone outside it.
            for (text in listOf(R.string.share_hint, R.string.share_accepted, R.string.share_pending)) assertFalse("${s(text)}: ${all()}", has(s(text)))
            assertFalse(canClick("Alex: " + s(R.string.share_remove)))
            click(s(R.string.add_share_set) + " Alex")
            assertTrue("the window: ${all()}", has(s(R.string.share_mode_copy)) && !has(s(R.string.share_mode_shared)))
        }
    }

    @Test fun `a task in a list nobody joined yet asks to share, and a member of the list has no line`() = both { lang ->
        val alone = ShareTick(lang) { lists.values.single().members.removeAll { it.status == "accepted" } }
        app(alone, lang, tasks(), Screen.Destination(Dest.TASK, "cake")) {
            assertTrue("nobody to name: ${all()}", has(s(R.string.share_with_someone)))
        }
        val share = ShareTick(lang) {
            val mine = lists.values.single()
            lists[mine.name] = ShareServer.SharedList(mine.id, mine.name, mine = false, owner = alex, members = mutableListOf(ShareServer.Member("", sam, "accepted")))
        }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "cake")) {
            assertFalse("the list of someone else: ${all()}", has(s(R.string.share_with_someone)) || all().any { it.startsWith(s(R.string.add_share_set)) })
        }
    }

    @Test fun `what was ticked in a shared list stands under it with who did it, and Clear asks first`() = both { lang ->
        val share = ShareTick(lang)
        val shop = share.share.lists.keys.first()
        app(share, lang, tasks(TaskView.OneList(shop))) {
            assertTrue("the block: ${all()}", has(s(R.string.slist_done_head, 2)))
            assertTrue("who and when: ${all()}", all().any { it.startsWith("Sanne · ") } && all().any { it.startsWith("Alex · ") })
            click(s(R.string.slist_clear))
            assertTrue("the question: ${all()}", has(s(R.string.slist_clear_title)) && has(s(R.string.slist_clear_text, 2)))
            click(s(R.string.dialog_cancel))
            click(s(R.string.slist_clear))
            assertTrue("asked again: ${all()}", has(s(R.string.slist_clear_title)))
            click(s(R.string.slist_clear))
            assertEquals("POST /api/lists/clear-done", share.share.asked.last())
            assertEquals(s(R.string.slist_cleared, 2), toast())
            assertFalse("the block is gone: ${all()}", has(s(R.string.slist_done_head, 2)))
        }
    }

    @Test fun `open the members of a shared list and invite Sanne`() = both { lang ->
        val share = ShareTick(lang) { lists.values.first().members.removeAll { it.person.id == "u3" } }
        val shop = share.share.lists.keys.first()
        app(share, lang, tasks(TaskView.OneList(shop)), Screen.Destination(Dest.LIST_MENU, shop)) { stack ->
            click(s(R.string.slist_share_menu))
            assertTrue("the members: ${all()}", has(s(R.string.slist_share_title, shop)) && has(s(R.string.share_you)) && has(s(R.string.share_owner)) && has("Alex") && has(s(R.string.share_accepted)))
            // Alex is in it already: only Sanne is offered.
            assertFalse(canClick("Alex"))
            // The only one there is to invite is chosen already.
            assertEquals(true, selected("Sanne"))
            click(s(R.string.share_send))
            assertEquals("POST /api/shared-lists", share.share.asked.last())
            assertEquals(s(R.string.share_sent, "Sanne"), toast())
            assertTrue("Sanne waits: ${all()}", has(s(R.string.share_pending)) && canClick("Sanne: " + s(R.string.share_remove)))

            // Withdrawing the invitation asks first.
            click("Sanne: " + s(R.string.share_remove))
            assertTrue(has(s(R.string.slist_withdraw_confirm, "Sanne", shop)))
            click(s(R.string.share_remove))
            assertEquals("DELETE /api/shared-lists/sl1/members/u3", share.share.asked.last())
            assertFalse(has(s(R.string.share_pending)))

            click(s(R.string.slist_close))
            assertFalse(has(s(R.string.slist_share_title, shop)))

            // The notifications of the list, for yourself, are in its menu, which closes with a message.
            fun menu() {
                stack.push(Screen.Destination(Dest.LIST_MENU, shop))
                settle()
            }
            menu()
            click(s(R.string.slist_notify))
            assertEquals(s(R.string.slist_notify_on), toast())
            assertTrue(share.share.lists.getValue(shop).notify)
            assertFalse("the menu is closed", has(s(R.string.slist_notify)))
            menu()
            click(s(R.string.slist_notify))
            assertEquals(s(R.string.slist_notify_off), toast())
            assertFalse(share.share.lists.getValue(shop).notify)
        }
    }

    @Test fun `a list of your own becomes shared with the first invitation`() = both { lang ->
        val share = ShareTick(lang)
        val home = share.open().first { it.id == "call" }.list
        app(share, lang, tasks(TaskView.OneList(home)), Screen.Destination(Dest.LIST_MENU, home)) {
            click(s(R.string.slist_share_menu))
            type(s(R.string.share_to_placeholder_other), "alex@example.com")
            click(s(R.string.share_send))
            assertTrue(share.share.lists.getValue(home).mine)
            assertTrue("now a shared list with Alex invited: ${all()}", has("Alex") && has(s(R.string.share_pending)))
        }
    }

    @Test fun `on a public Tick the fields ask for an e-mail address, and why a name is refused is said in the language of the app`() = both { lang ->
        val email = if (lang == "nl") "E-mailadres" else "Email address"
        val orEmail = if (lang == "nl") "Of typ een e-mailadres" else "Or type an email address"
        val why = if (lang == "nl") "Typ het volledige e-mailadres van wie je wilt delen." else "Type the full email address of the person you want to share with."
        val share = ShareTick(lang) { public = true }
        val home = share.open().first { it.id == "call" }.list
        app(share, lang, tasks(TaskView.OneList(home)), Screen.Destination(Dest.LIST_SHARE, home)) {
            assertTrue("an address, no name: ${all()}", has(orEmail))
            type(orEmail, "Charlie")
            click(s(R.string.share_send))
            assertTrue("the reason: ${all()}", has(why))
        }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            click(s(R.string.add_share))
            assertTrue("an address, no name: ${all()}", has(orEmail))
            type(orEmail, "Charlie")
            click(s(R.string.share_send))
            assertTrue("the reason: ${all()}", has(why))
        }
        // With nobody to choose the field stands alone.
        val alone = ShareTick(lang) { public = true; people.clear() }
        app(alone, lang, tasks(), Screen.Destination(Dest.TASK, "passport")) {
            click(s(R.string.add_share))
            assertTrue("only the field: ${all()}", has(email) && !has(orEmail))
        }
    }

    /** `pickShare` in public/composer.js: what is typed is judged at once, not after the task was made. */
    @Test fun `on a public Tick a new task takes only an e-mail address in its field, and says so there`() = both { lang ->
        val orEmail = if (lang == "nl") "Of typ een e-mailadres" else "Or type an email address"
        val why = if (lang == "nl") "Typ het volledige e-mailadres van wie je wilt delen." else "Type the full email address of the person you want to share with."
        val share = ShareTick(lang) { public = true }
        app(share, lang) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Plan the trip")
            click(s(R.string.add_share))
            type(orEmail, "Sanne")
            enter(orEmail)
            assertTrue("the reason, under the field: ${all()}", has(why))
            assertEquals("what was typed stays", "Sanne", text(orEmail))
            assertFalse("nobody is chosen: ${all()}", has(s(R.string.add_share_set) + " Sanne"))
            type(orEmail, "sanne@example")
            assertFalse("typing on takes the reason away: ${all()}", has(why))
            click(s(R.string.dp_done))
            assertTrue("no whole address either: ${all()}", has(why))
            type(orEmail, " sanne@example.com ")
            enter(orEmail)
            assertTrue("chosen: ${all()}", has(s(R.string.add_share_set) + " sanne@example.com"))
            // Somebody from the buttons goes by id, as always.
            click(s(R.string.add_share_set) + " sanne@example.com")
            click("Alex")
            click(s(R.string.ui_add))
            assertEquals("u2", share.share.invited.single().text("to_user"))
        }
    }

    /** The field stands just above the keyboard, so what comes under it would be behind that. */
    @Test fun `the reason why a name will not do is in view above the keyboard`() {
        val share = ShareTick("en") { public = true }
        app(share, "en") {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Plan the trip")
            click(s(R.string.add_share))
            for (high in listOf(300f, 340f, 380f, 420f)) {
                type("Or type an email address", "Sanne")
                keyboard(high)
                settle()
                enter("Or type an email address")
                settle()
                val line = spot(s(R.string.err_share_email_needed))
                assertTrue("with a keyboard of $high dp: $line", line.height >= 13f)
                keyboard(0f)
                type("Or type an email address", "")
            }
        }
    }

    @Test fun `on a Tick of your own a new task takes a name in its field`() = both { lang ->
        val share = ShareTick(lang)
        app(share, lang) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Plan the trip")
            click(s(R.string.add_share))
            type(s(R.string.share_to_placeholder_other), "Sanne")
            enter(s(R.string.share_to_placeholder_other))
            assertTrue("chosen: ${all()}", has(s(R.string.add_share_set) + " Sanne"))
            click(s(R.string.ui_add))
            assertEquals("Sanne", share.share.invited.single().text("to"))
        }
    }

    @Test fun `accept an invitation to a list, see who is in it and leave it`() = both { lang ->
        val share = ShareTick(lang)
        val camping = share.share.listInvites.single().third
        app(share, lang) { stack ->
            click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2))
            assertEquals(s(R.string.slist_accepted_toast, camping), toast())
            assertTrue(runBlocking { share.tick.repo.lists.first() }.any { it.name == camping && it.shared })

            // In someone else's list the menu shows who is in it and lets you leave; it cannot be deleted from here.
            stack.push(Screen.Destination(Dest.TASKS, TaskView.OneList(camping).arg))
            stack.push(Screen.Destination(Dest.LIST_MENU, camping))
            settle()
            assertTrue("the menu: ${all()}", has(s(R.string.slist_shared_list)) && has(s(R.string.slist_leave)) && !has(s(R.string.slist_delete)) && !has(s(R.string.slist_share_menu)))
            click(s(R.string.slist_shared_list))
            assertTrue("the members: ${all()}", has("Sanne") && has(s(R.string.share_owner)) && has(s(R.string.share_you)) && has("Alex"))
            assertFalse("only the owner invites and removes", has(s(R.string.slist_invite_label)) || has("Alex: " + s(R.string.share_remove)))
            click(s(R.string.slist_close))
            stack.push(Screen.Destination(Dest.LIST_MENU, camping))
            settle()
            click(s(R.string.slist_leave))
            assertTrue(has(s(R.string.slist_leave_title, camping)) && has(s(R.string.slist_leave_text, "Sanne")))
            click(s(R.string.slist_leave_button))
            assertEquals("DELETE /api/shared-lists/sl9/members/u1", share.share.asked.last())
            // The list is gone here, and so is its screen.
            assertTrue(runBlocking { share.tick.repo.lists.first() }.none { it.name == camping })
            assertTrue("back on the tasks: ${stack.screens}", stack.screens.none { it is Screen.Destination && it.arg == TaskView.OneList(camping).arg })
        }
    }

    @Test fun `deleting a shared list of your own names who loses it`() = both { lang ->
        val share = ShareTick(lang)
        val shop = share.share.lists.keys.first()
        app(share, lang, tasks(TaskView.OneList(shop)), Screen.Destination(Dest.LIST_MENU, shop)) {
            click(s(R.string.slist_delete))
            assertTrue("the question: ${all()}", has(s(R.string.slist_delete_confirm, shop, "Alex") + " " + s(R.string.slist_delete_inbox_note)))
        }
    }

    // ---------- when there is nobody to share with ----------

    @Test fun `a Tick for one person shows nothing of sharing`() = both { lang ->
        val share = ShareTick(lang) { people.clear(); invites.clear(); listInvites.clear(); lists.clear(); shares.clear(); theirs.clear() }
        assertFalse(share.tick.features.isEnabled("share") || share.tick.features.isEnabled("sharedlists"))
        val home = share.open().first { it.id == "call" }.list
        app(share, lang, tasks(TaskView.OneList(home)), Screen.Destination(Dest.TASK, "call")) { stack ->
            assertFalse("no line in the task: ${all()}", has(s(R.string.add_share)))
            back()
            stack.push(Screen.Destination(Dest.LIST_MENU, home))
            settle()
            assertTrue(has(s(R.string.lists_rename)))
            assertFalse("no sharing in the menu: ${all()}", has(s(R.string.slist_share_menu)))
        }
    }

    @Test fun `the menu of a list without the sharing feature knows nothing of it`() {
        val share = ShareTick("en")
        val lists = runBlocking { share.tick.repo.lists.first() }
        val mine = lists.first { it.shared }
        val plain = lists.first { !it.shared && !it.isInbox }
        assertEquals(listOf(ListMenuRules.Item.RENAME, ListMenuRules.Item.CLEAR), ListMenuRules.items(mine))
        assertEquals(
            listOf(ListMenuRules.Item.SHARE, ListMenuRules.Item.NOTIFY, ListMenuRules.Item.RENAME, ListMenuRules.Item.CLEAR, ListMenuRules.Item.DELETE),
            ListMenuRules.items(mine, sharing = true),
        )
        assertEquals(listOf(ListMenuRules.Item.SHARE, ListMenuRules.Item.RENAME, ListMenuRules.Item.MOVE, ListMenuRules.Item.CLEAR, ListMenuRules.Item.DELETE), ListMenuRules.items(plain, sharing = true))
        // On a public Tick someone else's list can be reported, your own never.
        val theirs = TaskList("Trip", raw = """{"name":"Trip","shared":{"id":"sl2","mine":false,"owner":{"id":"u2","name":"Alex"},"members":[]}}""", shared = true)
        assertTrue(ListMenuRules.Item.REPORT !in ListMenuRules.items(theirs, sharing = true))
        assertEquals(
            listOf(ListMenuRules.Item.MEMBERS, ListMenuRules.Item.NOTIFY, ListMenuRules.Item.RENAME, ListMenuRules.Item.CLEAR, ListMenuRules.Item.REPORT, ListMenuRules.Item.LEAVE),
            ListMenuRules.items(theirs, sharing = true, reports = true),
        )
        assertTrue(ListMenuRules.Item.REPORT !in ListMenuRules.items(mine, sharing = true, reports = true))
        assertEquals(listOf("Alex"), ListMenuRules.losers(mine))
        assertEquals(emptyList<String>(), ListMenuRules.losers(plain))
    }

    // ---------- reporting and blocking (a public Tick) ----------

    private fun report(lang: String) = s(R.string.report_button) + ": Alex"

    @Test fun `a task someone shared with you can be reported - why, a note, and blocking with it`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        val title = share.open().first { it.id == "parcel" }.title
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            click(report(lang))
            assertTrue("the sheet: ${all()}", has(s(R.string.report_title, title)) && has(s(R.string.report_intro)) && has(s(R.string.report_also_block, "Alex")))
            for (reason in listOf(R.string.report_reason_spam, R.string.report_reason_inappropriate, R.string.report_reason_illegal, R.string.report_reason_other)) assertTrue(canClick(s(reason)))
            click(s(R.string.report_reason_inappropriate))
            type(s(R.string.report_note_label), "  keeps sending things ")
            click(s(R.string.report_send), last = true)
            assertEquals("POST /api/reports", share.share.asked.last())
            assertEquals("""{"task_id":"parcel","reason":"inappropriate","note":"keeps sending things","block":true}""", share.share.lastReport.toString())
            assertEquals(s(R.string.report_thanks), toast())
            assertEquals(listOf("Alex"), share.share.blocked.map { it.name })
            // The server ended the sharing: the task is gone from Sam's Tick, and the panel with it.
            assertTrue(share.open().none { it.id == "parcel" })
            assertFalse(has(s(R.string.report_intro)))
        }
    }

    @Test fun `reporting without blocking, with the first reason and no note`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            click(report(lang))
            click(s(R.string.report_also_block, "Alex"))
            click(s(R.string.report_send), last = true)
            assertEquals("""{"task_id":"parcel","reason":"spam","note":"","block":false}""", share.share.lastReport.toString())
            assertEquals(emptyList<String>(), share.share.blocked.map { it.name })
            assertEquals(listOf("parcel" to "spam"), share.share.reports)
        }
    }

    @Test fun `only blocking asks first, and Cancel changes nothing`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            click(report(lang))
            click(s(R.string.report_block_only))
            assertTrue("asked: ${all()}", has(s(R.string.report_block_title, "Alex")) && has(s(R.string.report_block_text, "Alex")))
            click(s(R.string.dialog_cancel), last = true)
            assertTrue("back at the reasons", has(s(R.string.report_intro)))
            assertEquals(emptyList<String>(), share.share.asked)
            click(s(R.string.report_block_only))
            click(s(R.string.report_block_button))
            assertEquals("POST /api/blocks", share.share.asked.last())
            assertEquals("""{"task_id":"parcel"}""", share.share.lastReport.toString())
            assertEquals(s(R.string.report_blocked, "Alex"), toast())
            assertEquals(emptyList<Pair<String, String>>(), share.share.reports)
            assertTrue(share.open().none { it.id == "parcel" })
        }
    }

    @Test fun `a Tick of your own has no reporting, and your own task is never reported`() = both { lang ->
        val home = ShareTick(lang)
        app(home, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            assertTrue(has(s(R.string.share_owner)))
            assertFalse("not a public Tick: ${all()}", all().any { it.startsWith(s(R.string.report_button)) })
        }
        val open = ShareTick(lang) { public = true }
        app(open, lang, tasks(), Screen.Destination(Dest.TASK, "birthday")) {
            assertTrue(has(s(R.string.share_accepted)))
            assertFalse("your own task: ${all()}", all().any { it.startsWith(s(R.string.report_button)) })
        }
    }

    @Test fun `a file someone else added to a shared task can be reported, your own cannot`() = both { lang ->
        lateinit var pdf: String
        val share = ShareTick(lang) {
            public = true
            attach("parcel", "photo.jpg", "image/jpeg", alex, ByteArray(10))
            pdf = attach("parcel", "note.pdf", "application/pdf", alex, ByteArray(2_000))
            attach("parcel", "mine.pdf", "application/pdf", sam, ByteArray(2_000))
        }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            assertTrue("a flag on each of Alex's files: ${all()}", canClick(s(R.string.report_attachment_named, "photo.jpg")) && canClick(s(R.string.report_attachment_named, "note.pdf")))
            assertTrue(touchSize(s(R.string.report_attachment_named, "photo.jpg")) >= 48f && touchSize(s(R.string.report_attachment_named, "note.pdf")) >= 48f)
            assertFalse("not on your own", has(s(R.string.report_attachment_named, "mine.pdf")))
            click(s(R.string.report_attachment_named, "note.pdf"))
            // The task only knows an id of who added it.
            assertTrue("the sheet: ${all()}", has(s(R.string.report_title, "note.pdf")) && has(s(R.string.report_also_block, s(R.string.report_this_person))))
            click(s(R.string.report_send), last = true)
            assertEquals("""{"attachment_id":"$pdf","reason":"spam","note":"","block":true}""", share.share.lastReport.toString())
            assertEquals(s(R.string.report_thanks), toast())
            assertTrue(share.open().none { it.id == "parcel" })
        }
        // Not on a Tick of your own.
        val home = ShareTick(lang) { attach("parcel", "note.pdf", "application/pdf", alex, ByteArray(2_000)) }
        app(home, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            assertTrue("the file: ${all()}", all().any { "note.pdf" in it })
            assertFalse(has(s(R.string.report_attachment_named, "note.pdf")))
        }
    }

    @Test fun `an invitation to a task or a list can be reported, over the screen it stands on`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        val (id, _, title) = share.share.invites.single()
        val (listId, _, listName) = share.share.listInvites.single()
        app(share, lang) {
            val button = s(R.string.report_button) + ": "
            click(button + s(R.string.share_invite_shared, "Alex", title))
            assertTrue("the sheet: ${all()}", has(s(R.string.report_title, title)) && has(s(R.string.report_also_block, "Alex")))
            // Cancel leaves the invitation as it was.
            click(s(R.string.dialog_cancel), last = true)
            assertFalse(has(s(R.string.report_intro)))
            click(button + s(R.string.share_invite_shared, "Alex", title))
            click(s(R.string.report_send), last = true)
            assertEquals("""{"share_id":"$id","reason":"spam","note":"","block":true}""", share.share.lastReport.toString())
            assertFalse("the invitation is gone: ${all()}", has(button + s(R.string.share_invite_shared, "Alex", title)) || has(s(R.string.report_intro)))

            click(button + s(R.string.slist_invite, "Sanne", listName, 2))
            click(s(R.string.report_block_only))
            click(s(R.string.report_block_button))
            assertEquals("""{"list_id":"$listId"}""", share.share.lastReport.toString())
            assertEquals(s(R.string.report_blocked, "Sanne"), toast())
            assertFalse("gone too: ${all()}", has(button + s(R.string.slist_invite, "Sanne", listName, 2)))
        }
        app(ShareTick(lang), lang) {
            assertTrue(all().any { it.startsWith(s(R.string.share_accept)) })
            assertFalse("not on a Tick of your own", all().any { it.startsWith(s(R.string.report_button)) })
        }
    }

    @Test fun `a list of someone else can be reported from its menu, and its screen closes`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        val (id, _, name) = share.share.listInvites.single()
        runBlocking { share.tick.repo.sharing.acceptList(id) }
        share.again()
        app(share, lang, tasks(), tasks(TaskView.OneList(name)), Screen.Destination(Dest.LIST_MENU, name)) { stack ->
            click(s(R.string.report_list_menu))
            assertTrue("the sheet: ${all()}", has(s(R.string.report_title, name)) && has(s(R.string.report_also_block, "Sanne")))
            click(s(R.string.report_send), last = true)
            assertEquals("""{"list_id":"$id","reason":"spam","note":"","block":true}""", share.share.lastReport.toString())
            assertEquals("the list is gone, and its screen", listOf<Screen>(tasks()), stack.screens.toList())
        }
    }

    @Test fun `without a connection the report waits in the sheet, and closing it reports nothing`() = both { lang ->
        val share = ShareTick(lang) { public = true }
        app(share, lang, tasks(), Screen.Destination(Dest.TASK, "parcel")) {
            share.tick.server.offline = true
            click(report(lang))
            click(s(R.string.report_send), last = true)
            assertTrue("said in the sheet: ${all()}", has(s(R.string.share_online_only)) && has(s(R.string.report_intro)))
            click(s(R.string.dialog_cancel), last = true)
            assertFalse(has(s(R.string.report_intro)))
            share.tick.server.offline = false
            assertEquals(emptyList<Pair<String, String>>(), share.share.reports)
            assertTrue(share.open().any { it.id == "parcel" })
            // Opened again it starts clean.
            click(report(lang))
            assertFalse(has(s(R.string.share_online_only)))
        }
    }
}
