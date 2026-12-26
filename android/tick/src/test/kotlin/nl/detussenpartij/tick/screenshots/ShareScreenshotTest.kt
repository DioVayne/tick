package nl.detussenpartij.tick.screenshots

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DrawerState
import androidx.compose.material3.DrawerValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.celebrate.Confetti
import nl.detussenpartij.tick.feature.sharedlists.MembersArg
import nl.detussenpartij.tick.ui.AppStage
import nl.detussenpartij.tick.ui.BackStack
import nl.detussenpartij.tick.ui.Screen
import nl.detussenpartij.tick.ui.Shell
import nl.detussenpartij.tick.ui.appStage
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random

/**
 * Sharing in the app, in its states: the line "Together with" in the composer and in a task, a task of someone else,
 * the marks on the rows, a shared list with who takes what and what was ticked, its members, the invitations, and the
 * confetti of a tick. Each in English and Dutch, light and dark, and once with large text. Each picture is made by
 * tapping the app as a person would, on the made-up household of [ShareServer] (Sam, Alex and Sanne).
 * Run with `./gradlew :tick:testDebugUnitTest -Pscreenshots`; see ScreenshotTest.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class ShareScreenshotTest {
    private val dir = File(System.getProperty("tick.screenshots.dir") ?: error("run through Gradle: tick.screenshots.dir is not set"))

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = RuntimeEnvironment.getApplication().getString(id, *args)

    private fun tasks(view: TaskView = TaskView.All) = Screen.Destination(Dest.TASKS, view.arg)

    private fun shot(
        name: String,
        lang: String,
        night: Boolean,
        screens: (ShareTick) -> List<Screen>,
        fontScale: Float = 1f,
        drawer: DrawerValue = DrawerValue.Closed,
        setup: ShareServer.() -> Unit = {},
        over: (@Composable () -> Unit)? = null,
        act: AppStage.(ShareTick, BackStack) -> Unit = { _, _ -> },
    ) {
        dir.mkdirs()
        val share = ShareTick(lang, setup)
        val stack = BackStack(screens(share))
        appStage(share.tick, lang, night, fontScale, content = {
            Shell(share.tick.features, stack, remember { DrawerState(drawer) })
            over?.invoke()
        }) {
            act(share, stack)
            val font = if (fontScale == 1f) "" else "-font${(fontScale * 100).toInt()}"
            capture(File(dir, "$name-$lang-${if (night) "dark" else "light"}$font.png"))
        }
    }

    /** Every look of one screen: both languages light and dark, and Dutch (the longer words) with large text. */
    private fun looks(
        name: String,
        screens: (ShareTick) -> List<Screen>,
        drawer: DrawerValue = DrawerValue.Closed,
        setup: ShareServer.() -> Unit = {},
        over: (@Composable () -> Unit)? = null,
        act: AppStage.(ShareTick, BackStack) -> Unit = { _, _ -> },
    ) {
        for (lang in listOf("en", "nl")) for (night in listOf(false, true)) shot(name, lang, night, screens, drawer = drawer, setup = setup, over = over, act = act)
        shot(name, "nl", night = false, screens, fontScale = 1.5f, drawer = drawer, setup = setup, over = over, act = act)
    }

    private fun task(id: String): (ShareTick) -> List<Screen> = { listOf(tasks(), Screen.Destination(Dest.TASK, id)) }

    private fun shop(share: ShareTick): String = share.share.lists.keys.first()

    @Test fun `the composer - choosing who a new task is done with`() = looks("share-composer", { listOf(tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg)) }) { _, _ ->
        type(s(R.string.ui_new_task), if (s(R.string.share_you) == "Jij") "Weekend weg plannen" else "Plan the weekend away")
        click(s(R.string.add_share))
    }

    @Test fun `the composer - someone is chosen`() = looks("share-composer-chosen", { listOf(tasks(), Screen.Destination(Dest.ADD, TaskView.All.arg)) }) { _, _ ->
        type(s(R.string.ui_new_task), if (s(R.string.share_you) == "Jij") "Weekend weg plannen" else "Plan the weekend away")
        click(s(R.string.add_share))
        click("Alex")
    }

    @Test fun `a task nobody is on yet, with the people to choose from`() = looks("share-detail-empty", task("passport")) { _, _ -> click(s(R.string.add_share)) }

    @Test fun `the share window for someone who is on the task already`() = looks("share-detail-change", task("birthday")) { _, _ ->
        click(s(R.string.add_share_set) + " Alex, Sanne")
        click("Alex")
    }

    @Test fun `a task of your own with two people - one joined, one still to answer`() = looks("share-detail", task("birthday"))

    @Test fun `removing someone asks first`() = looks("share-detail-remove", task("birthday")) { _, _ -> click("Alex: " + s(R.string.share_remove)) }

    @Test fun `a task someone shares with you`() = looks("share-theirs", task("parcel"))

    // On a public Tick someone else's task can be reported.
    @Test fun `a task someone shares with you on a public Tick - with Report`() = looks("share-theirs-public", task("parcel"), setup = { public = true })

    @Test fun `reporting a task - why, a note, blocking with it`() = looks("share-report", task("parcel"), setup = { public = true }) { _, _ ->
        click(s(R.string.report_button) + ": Alex")
    }

    @Test fun `only blocking asks first`() = looks("share-report-block", task("parcel"), setup = { public = true }) { _, _ ->
        click(s(R.string.report_button) + ": Alex")
        click(s(R.string.report_block_only))
    }

    /** A task of Alex with files: a photo and a document of Alex, which can be reported, and one of Sam's own. */
    private val files: ShareServer.() -> Unit = {
        public = true
        attach("parcel", "photo.jpg", "image/jpeg", alex, SamplePictures.jpeg(1200, 900, 1))
        attach("parcel", "collect-note.pdf", "application/pdf", alex, ByteArray(48_000))
        attach("parcel", "receipt.pdf", "application/pdf", sam, ByteArray(9_000))
    }

    @Test fun `files of someone else have a flag, your own do not`() = looks("report-files", task("parcel"), setup = files) { _, _ -> scroll(700f) }

    @Test fun `reporting a file`() = looks("report-file", task("parcel"), setup = files) { _, _ -> click(s(R.string.report_attachment_named, "collect-note.pdf")) }

    @Test fun `the invitations on a public Tick - with Report`() = looks("report-invites", { listOf(tasks()) }, setup = { public = true })

    @Test fun `reporting an invitation`() = looks("report-invite", { listOf(tasks()) }, setup = { public = true }) { share, _ ->
        click(s(R.string.report_button) + ": " + s(R.string.share_invite_shared, "Alex", share.share.invites.single().third))
    }

    @Test fun `the menu of a list of someone else on a public Tick - with Report`() = looks("report-list-menu", { listOf(tasks()) }, setup = { public = true; invites.clear() }) { share, stack ->
        val camping = share.share.listInvites.single().third
        click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2))
        stack.push(tasks(TaskView.OneList(camping)))
        stack.push(Screen.Destination(Dest.LIST_MENU, camping))
        settle()
    }

    @Test fun `a task of a shared list that someone else took on`() = looks("share-claimed", task("charcoal"))

    @Test fun `the invitations on top of the tasks`() = looks("share-invites", { listOf(tasks()) })

    @Test fun `the invitations a notification opens`() = looks("share-invites-sheet", { listOf(tasks(), Screen.Destination(Dest.SHARE_INVITES)) })

    @Test fun `rows with their marks - shared with, waiting for, who takes it`() = looks("share-rows", { listOf(tasks()) }, setup = {
        invites.clear()
        listInvites.clear()
        shares["passport"] = mutableListOf(ShareServer.Member("s9", sanne, "pending"))
    })

    @Test fun `a shared list - who takes what, and what was ticked by whom`() = looks("shared-list", { listOf(tasks(TaskView.OneList(shop(it)))) }, setup = { invites.clear(); listInvites.clear() })

    @Test fun `the drawer marks a shared list`() = looks("share-drawer", { listOf(tasks()) }, drawer = DrawerValue.Open)

    @Test fun `the menu of a shared list of your own`() = looks("shared-list-menu", { listOf(tasks(TaskView.OneList(shop(it))), Screen.Destination(Dest.LIST_MENU, shop(it))) })

    @Test fun `the members of a shared list`() = looks("share-members", { listOf(tasks(TaskView.OneList(shop(it))), Screen.Destination(Dest.LIST_SHARE, shop(it))) })

    @Test fun `the members of a list, with someone left to invite`() = looks(
        "share-members-invite",
        { listOf(tasks(TaskView.OneList(shop(it))), Screen.Destination(Dest.LIST_SHARE, shop(it))) },
        setup = { lists.values.first().members.removeAll { it.person.id == "u3" } },
    )

    @Test fun `someone else's list as a member sees it`() = looks("share-members-theirs", { listOf(tasks()) }, setup = { invites.clear() }) { share, stack ->
        val camping = share.share.listInvites.single().third
        click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2))
        stack.push(Screen.Destination(Dest.TASKS, TaskView.OneList(camping).arg))
        stack.push(Screen.Destination(Dest.LIST_SHARE, camping))
        settle()
    }

    @Test fun `leaving someone else's list asks first`() = looks("shared-list-leave", { listOf(tasks()) }, setup = { invites.clear() }) { share, stack ->
        val camping = share.share.listInvites.single().third
        click(s(R.string.share_accept) + ": " + s(R.string.slist_invite, "Sanne", camping, 2))
        stack.push(Screen.Destination(Dest.TASKS, TaskView.OneList(camping).arg))
        stack.push(Screen.Destination(Dest.LIST_SHARE, camping + MembersArg.LEAVE))
        settle()
    }

    /** The confetti a third of a second after the tick of a row, drawn as the app draws it (nothing moves in a picture). */
    @Test fun `the confetti of a tick, in mid-air`() = looks("celebrate", { listOf(tasks()) }, setup = { invites.clear(); listInvites.clear() }, over = {
        val pieces = remember { Confetti.pieces(Random(5)) }
        Canvas(Modifier.fillMaxSize()) { Confetti.draw(this, pieces, Offset(34f * density, 318f * density), 330f) }
    }) { share, _ ->
        share.tick.tick("bill")
        settle()
    }
}
