package nl.detussenpartij.tick.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.text
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.feature.attachments.AttachChooser
import nl.detussenpartij.tick.feature.attachments.AttachHub
import nl.detussenpartij.tick.feature.attachments.AttachPaths
import nl.detussenpartij.tick.feature.attachments.AttachWork
import nl.detussenpartij.tick.feature.attachments.AttachmentsFeature
import nl.detussenpartij.tick.feature.attachments.photoName
import nl.detussenpartij.tick.feature.attachments.rememberPickers
import nl.detussenpartij.tick.feature.tasks.TasksFeature
import nl.detussenpartij.tick.screenshots.AttachServer
import nl.detussenpartij.tick.screenshots.FakePickers
import nl.detussenpartij.tick.screenshots.NOW
import nl.detussenpartij.tick.screenshots.Picked
import nl.detussenpartij.tick.screenshots.SamplePictures
import nl.detussenpartij.tick.screenshots.SampleTick
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.coroutines.CoroutineContext

/**
 * Attachments in the whole app on a (Robolectric) screen, tapped by what the elements say (as a screen reader finds
 * them), in English and Dutch, against a small Tick server that keeps files ([AttachServer]): attaching a file, a
 * photo and a photo of the camera, deleting, the large view, opening a file in another app, a new task with files,
 * and what happens without a connection. The system's pickers are stand-ins that answer at once ([FakePickers]);
 * what they "pick" is read by the app's real code.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36])
class AttachFlowTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()

    @Before fun setUp() {
        AttachWork.io = Dispatchers.Unconfined
        Picked.reset()
        File(context.filesDir, "photos").deleteRecursively()
        nothingSaid()
    }

    @After fun tearDown() {
        AttachWork.io = Dispatchers.IO
    }

    /** A Tick that keeps files: "Pick up the parcel" has two photos and a file, the completed "dentist" task one file. */
    private class Rig(lang: String) {
        lateinit var server: AttachServer
        val tick = SampleTick(lang, wrap = { inner ->
            AttachServer(inner).also {
                it.put("parcel", "garden.jpg", "image/jpeg", SamplePictures.jpeg(1600, 1200, 0), 1600, 1200)
                it.put("parcel", "terrace.jpg", "image/jpeg", SamplePictures.jpeg(1200, 1600, 1), 1200, 1600)
                it.put("parcel", "delivery note.pdf", "application/pdf", ByteArray(2300))
                it.put("dentist", "referral.pdf", "application/pdf", ByteArray(900))
                server = it
            }
        })

        init {
            // What the app does when it starts: the features hear what this server can do.
            runBlocking { tick.features.setServerConfig(tick.repo.serverConfig.first()) }
        }

        fun attached(id: String): List<String> = runBlocking { Attachment.of(tick.repo.task(id)!!).map { it.name } }
        fun onServer(id: String): List<String> = server.of(id).map { it.text("name")!! }
    }

    /** A text of the app in the language of the screen. */
    private fun s(id: Int, vararg args: Any): String = context.getString(id, *args)
    private fun toast(): String? = saidLast()

    private fun stack(vararg over: Screen) = BackStack(listOf<Screen>(Screen.Destination(Dest.TASKS, TaskView.All.arg)) + over)
    private fun task(id: String) = Screen.Destination(Dest.TASK, id)

    private fun app(rig: Rig, lang: String, pickers: FakePickers, stack: BackStack = stack(), act: AppStage.() -> Unit) = appStage(
        rig.tick,
        lang,
        content = { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(rig.tick.features, stack) } },
        act = act,
    )

    // ---------- the task ----------

    @Test fun `a file is attached to a task and deleted again, in English`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers, stack(task("passport"))) {
            // A task without attachments: the heading and the button.
            assertTrue(all().toString(), has("ATTACHMENTS") && has("Add photo or file"))
            click("Add photo or file")
            assertTrue(all().toString(), has("Take a photo") && has("Choose photos") && has("Choose files"))
            pickers.next = listOf(Picked.file(context, "shopping list.txt", "milk".toByteArray()))
            click("Choose files")
            assertEquals(listOf("OpenMultipleDocuments"), pickers.launched)
            assertFalse("the sheet is gone", has("Choose files"))
            assertEquals(listOf("POST /api/tasks/passport/attachments?name=shopping%20list.txt"), rig.server.asked)
            assertTrue(all().toString(), has("Open shopping list.txt, 4 B") && has("Delete shopping list.txt"))
            assertEquals(listOf("shopping list.txt"), rig.attached("passport"))
            assertNull("no message when it went well", toast())

            // Deleting asks first; Cancel leaves it.
            click("Delete shopping list.txt")
            assertTrue(all().toString(), has("Delete attachment") && has("Delete \"shopping list.txt\"? This cannot be undone."))
            click("Cancel")
            assertTrue(has("Open shopping list.txt, 4 B") && !has("Delete attachment"))
            click("Delete shopping list.txt")
            click("Delete", last = true)
            assertFalse(all().toString(), has("Open shopping list.txt, 4 B") || has("Delete attachment"))
            assertEquals(emptyList<String>(), rig.onServer("passport"))
            assertEquals(emptyList<String>(), rig.attached("passport"))
            assertTrue("the task itself is still there and open", has("Renew the passport"))
        }
    }

    @Test fun `a photo and a photo of the camera are attached, in Dutch`() {
        val rig = Rig("nl")
        val pickers = FakePickers(context)
        app(rig, "nl", pickers, stack(task("passport"))) {
            assertTrue(all().toString(), has("BIJLAGEN"))
            // A large PNG from the photo picker goes as a smaller JPEG.
            val png = SamplePictures.noisyPng(420, 420)
            pickers.next = listOf(Picked.file(context, "tuin.png", png))
            click("Foto of bestand toevoegen")
            click("Foto's kiezen")
            assertEquals(listOf("PickMultipleVisualMedia"), pickers.launched)
            assertEquals(listOf("POST /api/tasks/passport/attachments?name=tuin.jpg&w=420&h=420"), rig.server.asked.filter { it.startsWith("POST") })
            assertTrue(all().toString(), has("tuin.jpg openen") && has("tuin.jpg verwijderen"))
            assertTrue("smaller than it was", rig.server.files.values.last().bytes.size < png.size)

            // The camera app writes the photo into the app's own folder; after the upload it is gone from there.
            pickers.photo = SamplePictures.jpeg(640, 480)
            click("Foto of bestand toevoegen")
            click("Foto maken")
            assertEquals("TakePicture", pickers.launched.last())
            val name = photoName(NOW)
            assertTrue(all().toString(), has("$name openen"))
            assertEquals(listOf("tuin.jpg", name), rig.onServer("passport"))
            assertEquals(emptyList<String>(), File(AttachPaths.root(context.cacheDir), "camera").list().orEmpty().toList())

            // Going back from the camera without a photo: nothing happens.
            pickers.photo = null
            click("Foto of bestand toevoegen")
            click("Foto maken")
            assertEquals(2, rig.server.asked.count { it.startsWith("POST") })
            assertNull(toast())
        }
    }

    @Test fun `what the server refuses is said, and the task stays as it was`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers, stack(task("passport"))) {
            rig.server.refuse = HttpResponse(413, """{"error":"Your storage is full","key":"err.storage_full","vars":{"max":3}}""")
            pickers.next = listOf(Picked.file(context, "scan.pdf", ByteArray(100)))
            click("Add photo or file")
            click("Choose files")
            assertEquals(
                lastToast("scan.pdf was not added: Your storage is full (at most 3 MB of attachments). Delete some attachments to make room."),
                toast(),
            )
            assertFalse(all().toString(), has("Open scan.pdf, 100 B"))
            // Too large is said before anything is sent, with the limit of this server.
            rig.server.refuse = null
            pickers.next = listOf(Picked.file(context, "film.bin", ByteArray(10 * 1024 * 1024 + 1)))
            click("Add photo or file")
            click("Choose files")
            assertEquals(lastToast("film.bin was not added: This file is too big (at most 10 MB)."), toast())
            assertEquals("only the first was sent", 1, rig.server.asked.size)
        }
    }

    // ---------- looking ----------

    @Test fun `a photo opens large, with previous and next, and going back closes only that`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers, stack(task("parcel"))) {
            // What the task has shows at once, pictures first.
            assertTrue(all().toString(), has("Open garden.jpg") && has("Open terrace.jpg") && has("Open delivery note.pdf, 2 kB"))
            click("Open garden.jpg")
            assertTrue(all().toString(), has("Previous photo") && has("Next photo") && has("Download") && has("Close"))
            assertTrue(all().toString(), all().any { it.startsWith("garden.jpg · ") })
            click("Next photo")
            assertTrue(all().toString(), all().any { it.startsWith("terrace.jpg · ") })
            click("Next photo")
            assertTrue("round to the first", all().any { it.startsWith("garden.jpg · ") })
            click("Previous photo")
            assertTrue("and round to the last", all().any { it.startsWith("terrace.jpg · ") })
            back()
            assertFalse(all().toString(), has("Next photo"))
            assertTrue("the task is still open", has("Pick up the parcel") && has("Open garden.jpg"))

            // Download: the system asks where; the copy is the file of the server.
            val saved = ByteArrayOutputStream()
            val target = Uri.parse("content://downloads.example/garden.jpg")
            shadowOf(context.contentResolver).registerOutputStream(target, saved)
            pickers.saveTo = target
            click("Open garden.jpg")
            click("Download")
            assertEquals("CreateDocument", pickers.launched.last())
            assertEquals(lastToast("garden.jpg was saved."), toast())
            assertTrue(rig.server.files.getValue("att-1").bytes.contentEquals(saved.toByteArray()))

            // Delete in the large view: asks, then shows the photo that is left; the last one closes the view.
            click("Delete", last = true)
            assertTrue(has("Delete \"garden.jpg\"? This cannot be undone."))
            click("Delete", last = true)
            assertEquals(listOf("terrace.jpg", "delivery note.pdf"), rig.onServer("parcel"))
            assertTrue(all().toString(), all().any { it.startsWith("terrace.jpg · ") } && !has("Next photo"))
            click("Close")
            assertFalse(has("Download"))
            assertTrue(has("Open terrace.jpg") && !has("Open garden.jpg"))
        }
    }

    /** "Pick up the parcel" with four photos of one colour each. */
    private class Colours {
        lateinit var server: AttachServer
        val tick = SampleTick("en", wrap = { inner ->
            AttachServer(inner).also {
                for ((name, colour) in COLOURS) it.put("parcel", "$name.png", "image/png", SamplePictures.plain(colour), 300, 300)
                server = it
            }
        })

        init {
            runBlocking { tick.features.setServerConfig(tick.repo.serverConfig.first()) }
        }

        fun fetch() = runBlocking { tick.repo.refresh() }

        companion object {
            val COLOURS = mapOf("red" to Color.RED, "blue" to Color.BLUE, "green" to Color.GREEN, "yellow" to Color.YELLOW)
        }
    }

    private fun colours(rig: Colours, pickers: FakePickers = FakePickers(context), act: AppStage.() -> Unit) = appStage(
        rig.tick,
        "en",
        content = { CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) { Shell(rig.tick.features, stack(task("parcel"))) } },
        act = act,
    )

    /** The app's slow work waits until the test lets it [run]; on the test's own thread, as everything else here. */
    private class Held : CoroutineDispatcher() {
        private val waiting = ArrayDeque<Runnable>()
        override fun dispatch(context: CoroutineContext, block: Runnable) {
            waiting += block
        }

        fun run() {
            while (true) (waiting.removeFirstOrNull() ?: return).run()
        }
    }

    /** The large view is on the photo [name]: its name, its size and the picture itself. */
    private fun AppStage.shows(name: String) {
        assertTrue("the name: ${all()}", all().any { it.startsWith("$name.png · ") })
        assertEquals("the picture of $name", Integer.toHexString(Colours.COLOURS.getValue(name)), Integer.toHexString(colour("$name.png")))
    }

    private fun AppStage.thumbs(vararg names: String) {
        for (name in names) assertEquals("the thumbnail of $name", Integer.toHexString(Colours.COLOURS.getValue(name)), Integer.toHexString(colour("Open $name.png")))
        assertEquals(names.size, all().count { it.startsWith("Open ") && it.endsWith(".png") })
    }

    @Test fun `the large view shows the photo it names, and Download and Delete are about that one`() {
        val rig = Colours()
        val pickers = FakePickers(context)
        colours(rig, pickers) {
            thumbs("red", "blue", "green", "yellow")
            click("Open red.png")
            shows("red")
            click("Next photo")
            shows("blue")
            val saved = ByteArrayOutputStream()
            val target = Uri.parse("content://downloads.example/blue.png")
            shadowOf(context.contentResolver).registerOutputStream(target, saved)
            pickers.saveTo = target
            click("Download")
            assertEquals(lastToast("blue.png was saved."), toast())
            assertTrue(rig.server.files.getValue("att-2").bytes.contentEquals(saved.toByteArray()))

            click("Delete", last = true)
            assertTrue(all().toString(), has("Delete \"blue.png\"? This cannot be undone."))
            click("Delete", last = true)
            assertEquals(listOf("red.png", "green.png", "yellow.png"), rig.server.of("parcel").map { it.text("name") })
            // The one that took its place, and further from there.
            shows("green")
            click("Next photo")
            shows("yellow")
            click("Next photo")
            shows("red")
            click("Close")
            thumbs("red", "green", "yellow")
        }
    }

    @Test fun `nothing of the task shines through beside the buttons of the large view`() = colours(Colours()) {
        click("Open red.png")
        val file = File.createTempFile("tick-viewer", ".png")
        val screen = try {
            capture(file)
            checkNotNull(BitmapFactory.decodeFile(file.path))
        } finally {
            file.delete()
        }
        // From the last button to the edge of the screen, as high as the buttons: the task has its own buttons there.
        val dp = screen.width / 411f
        val bar = place("Download")
        val strip = (((bar.right + 120f) * dp).toInt() until screen.width).flatMap { x -> ((bar.top * dp).toInt() until (bar.bottom * dp).toInt()).map { y -> screen.getPixel(x, y) } }
        assertTrue(strip.isNotEmpty())
        assertEquals(setOf(Integer.toHexString(Color.BLACK)), strip.map(Integer::toHexString).toSet())
    }

    @Test fun `after the first photo was deleted every thumbnail still is the photo it opens`() {
        val rig = Colours()
        colours(rig) {
            click("Delete red.png")
            click("Delete", last = true)
            thumbs("blue", "green", "yellow")
            click("Open green.png")
            shows("green")
        }
    }

    @Test fun `a photo that someone else deletes or adds meanwhile never puts another one under the same name`() {
        val rig = Colours()
        colours(rig) {
            click("Open blue.png")
            shows("blue")
            rig.server.files.remove("att-1")
            rig.fetch()
            settle()
            shows("blue")
            // The question is open for a photo that goes: the question goes, nothing is deleted.
            click("Previous photo")
            shows("yellow")
            click("Delete", last = true)
            assertTrue(has("Delete \"yellow.png\"? This cannot be undone."))
            rig.server.files.remove("att-4")
            rig.fetch()
            settle()
            assertFalse(all().toString(), has("Delete attachment"))
            shows("green")
            assertEquals(listOf("blue.png", "green.png"), rig.server.of("parcel").map { it.text("name") })
            // One more at the end: the view stays on the photo it was showing.
            rig.server.put("parcel", "yellow.png", "image/png", SamplePictures.plain(Color.YELLOW), 300, 300)
            rig.fetch()
            settle()
            shows("green")
            click("Close")
            thumbs("blue", "green", "yellow")
        }
    }

    @Test fun `while the next photo is on its way the old one is not on the screen`() {
        val rig = Colours()
        val held = Held()
        fun AppStage.work() = repeat(4) {
            held.run()
            settle()
        }
        colours(rig) {
            AttachWork.io = held
            click("Open red.png")
            work()
            shows("red")
            click("Next photo")
            assertTrue(all().toString(), all().any { it.startsWith("blue.png · ") } && has("Loading blue.png…"))
            assertNotEquals("the old photo is gone", Color.RED, colour("Loading blue.png…"))
            work()
            assertFalse(all().toString(), has("Loading blue.png…"))
            shows("blue")
        }
    }

    @Test fun `another file opens in an app that can show it, through the app's own provider`() {
        val rig = Rig("nl")
        app(rig, "nl", FakePickers(context), stack(task("parcel"))) {
            click("delivery note.pdf openen, 2 kB")
            val intent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals("application/pdf", intent.type)
            assertEquals("content", intent.data!!.scheme)
            assertEquals(context.packageName + ".files", intent.data!!.authority)
            assertTrue(intent.data!!.path!!.endsWith("/att-3/delivery note.pdf"))
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
            assertEquals(listOf("GET /api/attachments/att-3"), rig.server.asked.filter { "att-3" in it })
        }
    }

    @Test fun `a completed task shows its attachments and nothing to change`() {
        val rig = Rig("en")
        app(rig, "en", FakePickers(context), stack(Screen.Destination(Dest.TASKS, TaskView.Done.arg), task("dentist"))) {
            assertTrue(all().toString(), has("ATTACHMENTS") && has("Open referral.pdf, 900 B"))
            assertFalse(all().toString(), has("Add photo or file") || has("Delete referral.pdf"))
        }
        // And one without attachments has no block at all.
        app(rig, "en", FakePickers(context), stack(Screen.Destination(Dest.TASKS, TaskView.Done.arg), task("invoice"))) {
            assertFalse(all().toString(), has("ATTACHMENTS") || has("Add photo or file"))
        }
    }

    // ---------- without a connection ----------

    @Test fun `without a connection the attachments still show, and adding or deleting says why not`() {
        val rig = Rig("en")
        rig.tick.server.offline = true
        runBlocking { rig.tick.repo.refresh() }
        assertTrue(runBlocking { rig.tick.repo.syncState.first().offline })
        val pickers = FakePickers(context)
        app(rig, "en", pickers, stack(task("parcel"))) {
            assertTrue("from what the phone has", has("Open garden.jpg") && has("Open delivery note.pdf, 2 kB"))
            click("Add photo or file")
            assertEquals(lastToast("Attachments only work while online."), toast())
            assertFalse("no sheet, no picker", has("Choose files") || pickers.launched.isNotEmpty())
            nothingSaid()
            click("Delete garden.jpg")
            assertEquals(all().toString(), lastToast("Attachments only work while online."), toast())
            assertFalse(has("Delete attachment"))
            // A photo the phone never fetched cannot be shown; it says so.
            click("Open garden.jpg")
            assertTrue(all().toString(), has("garden.jpg could not be opened: Attachments only work while online."))
            back()
        }
        assertEquals("nothing was kept for later", emptyList<String>(), rig.server.asked)
    }

    /** The connection goes while the camera is open: the photo is nowhere else, so it waits with its task. */
    @Test fun `a photo that could not be sent stays with its task, to send again or to delete`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        pickers.photo = SamplePictures.jpeg(640, 480)
        pickers.waits = true
        val name = photoName(NOW)
        fun shoot(stage: AppStage) = with(stage) {
            rig.tick.server.offline = false
            runBlocking { rig.tick.repo.refresh() }
            settle()
            click("Add photo or file")
            click("Take a photo")
            rig.tick.server.offline = true
            runBlocking { rig.tick.repo.refresh() }
            pickers.answer()
            settle()
        }
        app(rig, "en", pickers, stack(task("passport"))) {
            shoot(this)
            assertEquals(lastToast("Not connected. Your photo is kept with the task; you can send it from there later."), toast())
            assertTrue(all().toString(), has("Not sent yet") && has(name) && has("Send $name again") && has("Delete $name"))
        }
        // Another screen of the task, as after the app was closed: still there, and only there.
        app(rig, "en", FakePickers(context), stack(task("parcel"))) { assertFalse(all().toString(), has("Not sent yet")) }
        app(rig, "en", FakePickers(context), stack(task("passport"))) {
            assertTrue(all().toString(), has("Not sent yet"))
            rig.tick.server.offline = false
            runBlocking { rig.tick.repo.refresh() }
            settle()
            click("Send $name again")
            assertFalse(all().toString(), has("Not sent yet"))
            assertTrue(all().toString(), has("Open $name"))
            assertEquals(listOf(name), rig.onServer("passport"))
        }
        // One that is not wanted any more: asks first, as for every attachment.
        app(rig, "en", pickers, stack(task("bill"))) {
            shoot(this)
            click("Delete $name")
            assertTrue(all().toString(), has("Delete \"$name\"? This cannot be undone."))
            click("Cancel")
            assertTrue(has("Not sent yet"))
            click("Delete $name")
            click("Delete", last = true)
            assertFalse(all().toString(), has("Not sent yet"))
            assertEquals(emptyList<String>(), File(context.filesDir, "photos").walkTopDown().filter { it.isFile }.map { it.name }.toList())
        }
    }

    @Test fun `a photo is for the task the camera was opened for, whatever is on the screen when it comes`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        pickers.photo = SamplePictures.jpeg(640, 480)
        pickers.waits = true
        val shown = mutableStateOf("passport")
        // The same place on the screen, for another task by the time the photo is there (a tap on a notification meanwhile).
        appStage(rig.tick, "en", content = {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides pickers) {
                val hub = AttachHub.of(context, rig.tick.repo)
                val ways = rememberPickers(shown.value) { target, picks -> runBlocking { hub.uploads.add(target ?: "nobody", picks) } }
                AttachChooser(ways) {}
            }
        }) {
            click("Take a photo")
            shown.value = "parcel"
            settle()
            pickers.answer()
            settle()
            assertEquals(listOf(photoName(NOW)), rig.onServer("passport"))
            assertFalse(photoName(NOW) in rig.onServer("parcel"))
        }
    }

    @Test fun `a new task that was made without a connection keeps the photo that was taken for it, and sends it by itself`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        pickers.photo = SamplePictures.jpeg(640, 480)
        val name = photoName(NOW)
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Keep the receipt")
            click(s(R.string.add_more))
            click("Photo or file")
            click("Take a photo")
            assertTrue(all().toString(), all().any { name in it })
            rig.tick.server.offline = true
            click(s(R.string.ui_add))
        }
        val made = runBlocking { rig.tick.repo.openTasks.first() }.single { it.title == "Keep the receipt" }
        app(rig, "en", FakePickers(context), stack(task(made.id))) {
            // In the block of what waits for a new task, once, not under the attachments as well.
            assertTrue(all().toString(), has("NOT SENT YET") && !has("Not sent yet"))
            assertEquals(1, all().count { it == name })
            rig.tick.server.offline = false
            runBlocking { rig.tick.repo.refresh() }
            settle()
            assertEquals(listOf(name), rig.onServer(made.id))
            assertFalse(all().toString(), has("NOT SENT YET") || has("Not sent yet"))
        }
    }

    // ---------- the list and a new task ----------

    @Test fun `a task row says how many attachments it has`() {
        val rig = Rig("en")
        app(rig, "en", FakePickers(context)) {
            assertTrue(all().toString(), has("3 attachment(s)"))
            assertEquals("only the task that has them", 1, all().count { it.endsWith("attachment(s)") })
        }
        val dutch = Rig("nl")
        app(dutch, "nl", FakePickers(context)) { assertTrue(all().toString(), has("3 bijlage(n)")) }
    }

    @Test fun `a new task takes its files once the server has it, in Dutch`() {
        val rig = Rig("nl")
        val pickers = FakePickers(context)
        app(rig, "nl", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Bon bewaren")
            click(s(R.string.add_more))
            assertTrue(all().toString(), has("Foto of bestand"))
            pickers.next = listOf(Picked.file(context, "bon.txt", "12,50".toByteArray()), Picked.file(context, "garantie.pdf", ByteArray(700)))
            click("Foto of bestand")
            click("Bestanden kiezen")
            assertTrue(all().toString(), has("bon.txt, 5 B") && has("garantie.pdf, 700 B"))
            assertEquals("nothing goes before the task is saved", emptyList<String>(), rig.server.asked)
            click(s(R.string.ui_add))
            val made = runBlocking { rig.tick.repo.openTasks.first() }.single { it.title == "Bon bewaren" }
            assertEquals(listOf("bon.txt", "garantie.pdf"), rig.onServer(made.id))
            assertEquals(listOf("bon.txt", "garantie.pdf"), rig.attached(made.id))
            assertNull(toast())
        }
    }

    @Test fun `for a new task more can be added after two photos, and each is taken away on its own`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        val access = context.contentResolver
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Keep the receipt")
            click(s(R.string.add_more))
            pickers.next = listOf(Picked.file(context, "front.jpg", SamplePictures.jpeg(640, 480)), Picked.file(context, "back.jpg", SamplePictures.jpeg(480, 640, 1)))
            click("Photo or file")
            click("Choose photos")
            assertTrue(all().toString(), has("front.jpg") && has("back.jpg") && has("Delete front.jpg") && has("Delete back.jpg"))
            assertTrue("large enough for a finger", touchSize("Delete front.jpg") >= 48f)
            assertNotEquals("the photo itself is there", 0, pixels("front.jpg").toSet().size.minus(1))
            assertEquals("still to be read when the app was stopped meanwhile", 2, access.persistedUriPermissions.size)

            // More of the same kind, a file, and a photo of the camera, as often as wanted.
            pickers.next = listOf(Picked.file(context, "warranty.pdf", ByteArray(700)))
            click("Add photo or file")
            click("Choose files")
            pickers.photo = SamplePictures.jpeg(320, 240)
            click("Add photo or file")
            click("Take a photo")
            val shot = photoName(NOW)
            assertTrue(all().toString(), has("front.jpg") && has("back.jpg") && has("warranty.pdf, 700 B") && has(shot))

            // What is still on the phone goes at once; the only copy of a new photo not without a question.
            click("Delete back.jpg")
            assertFalse(all().toString(), has("back.jpg") || has("Delete attachment"))
            assertEquals(2, access.persistedUriPermissions.size)
            click("Delete $shot")
            assertTrue(all().toString(), has("Delete attachment"))
            click("Cancel")
            assertTrue(has(shot))
            click("Delete $shot")
            click("Delete", last = true)
            assertFalse(all().toString(), has(shot))
            assertEquals(emptyList<String>(), File(context.filesDir, "photos").walk().filter { it.isFile }.map { it.name }.toList())

            click(s(R.string.ui_add))
            val made = runBlocking { rig.tick.repo.openTasks.first() }.single { it.title == "Keep the receipt" }
            assertEquals(listOf("front.jpg", "warranty.pdf"), rig.onServer(made.id))
            assertNull(toast())
            assertEquals("given back", 0, access.persistedUriPermissions.size)
        }
    }

    @Test fun `a new task takes at most twenty files and none that is too big, and says so at once`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Tax papers")
            click(s(R.string.add_more))
            pickers.next = listOf(Picked.file(context, "film.bin", ByteArray(10 * 1024 * 1024 + 1)), Picked.file(context, "p0.txt", ByteArray(3)))
            click("Photo or file")
            click("Choose files")
            assertEquals(lastToast("film.bin was not added: This file is too big (at most 10 MB)."), toast())
            assertTrue(all().toString(), has("p0.txt, 3 B") && !has("Delete film.bin"))
            pickers.next = (1..21).map { Picked.file(context, "p$it.txt", ByteArray(3)) }
            click("Add photo or file")
            click("Choose files")
            assertEquals(lastToast("A task can have at most 20 attachments."), toast())
            assertTrue(all().toString(), has("Delete p19.txt") && !has("Delete p20.txt"))
            // Full: the button says why, and asks nothing.
            nothingSaid()
            click("Add photo or file")
            assertEquals(lastToast("A task can have at most 20 attachments."), toast())
            assertFalse(has("Choose files"))
        }
    }

    @Test fun `what was picked in the card counts as something that would be lost, also while the card is open`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        fun typed() = runBlocking { TasksFeature.unsent(context, rig.tick.repo)?.count ?: 0 }
        fun photos() = runBlocking { AttachmentsFeature.unsent(context, rig.tick.repo)?.count ?: 0 }
        app(rig, "en", pickers, stack(Screen.Destination(Dest.ADD))) {
            assertEquals(0, typed())
            click(s(R.string.add_more))
            click(s(R.string.add_attach))
            pickers.next = listOf(Picked.file(context, "front.jpg", SamplePictures.jpeg(400, 300)))
            click("Choose photos")
            assertTrue(all().toString(), has("front.jpg"))
            // Somebody else's pairing link opens over the app.
            covered { assertEquals("a picked photo alone is enough", 1, typed()) }
            assertTrue("and it is still in the card", has("front.jpg"))
            assertEquals(0, photos())
            click("Add photo or file")
            pickers.photo = SamplePictures.jpeg(400, 300, 1)
            click("Take a photo")
            assertEquals("a photo of the camera at once: it is nowhere else", 1, photos())
        }
    }

    @Test fun `the same photo picked twice is there once`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Keep the receipt")
            click(s(R.string.add_more))
            pickers.next = listOf(Picked.file(context, "front.jpg", SamplePictures.jpeg(64, 48)))
            click("Photo or file")
            click("Choose photos")
            click("Add photo or file")
            click("Choose photos")
            assertEquals(1, all().count { it == "Delete front.jpg" })
        }
    }

    @Test fun `a file goes with the task that is saved right after it was picked, not with the next one`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        val held = Held()
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Keep the receipt")
            click(s(R.string.add_more))
            pickers.next = listOf(Picked.file(context, "receipt.txt", "x".toByteArray()))
            AttachWork.io = held
            click("Photo or file")
            click("Choose files")
            click(s(R.string.ui_add))
            repeat(4) {
                held.run()
                settle()
            }
            fun made(title: String) = runBlocking { rig.tick.repo.openTasks.first() }.single { it.title == title }.id
            assertEquals(listOf("receipt.txt"), rig.onServer(made("Keep the receipt")))
            assertFalse("the next task starts without: ${all()}", all().any { "receipt.txt" in it })
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Fold the laundry")
            click(s(R.string.ui_add))
            held.run()
            settle()
            assertEquals(emptyList<String>(), rig.onServer(made("Fold the laundry")))
        }
    }

    @Test fun `a draft whose picked file can no longer be read loses it quietly`() {
        val rig = Rig("en")
        val pickers = FakePickers(context)
        app(rig, "en", pickers) {
            click(s(R.string.ui_new_task))
            type(s(R.string.ui_new_task), "Keep the receipt")
            click(s(R.string.add_more))
            val gone = Picked.file(context, "receipt.txt", "x".toByteArray())
            pickers.next = listOf(gone, Picked.file(context, "warranty.pdf", ByteArray(700)))
            click("Photo or file")
            click("Choose files")
            assertTrue(all().toString(), has("receipt.txt, 1 B") && has("warranty.pdf, 700 B"))
            // A page lies over the composer; meanwhile the system takes back what it lent (as after the app was
            // stopped), and the composer is there again.
            click(s(R.string.set_title))
            Picked.fileOf(context, gone).delete()
            back()
            assertTrue(all().toString(), all().any { "warranty.pdf" in it } && all().none { "receipt.txt" in it })
            click(s(R.string.ui_add))
            val made = runBlocking { rig.tick.repo.openTasks.first() }.single { it.title == "Keep the receipt" }
            assertEquals(listOf("warranty.pdf"), rig.onServer(made.id))
            assertNull("nothing said about the file that was gone", toast())
        }
    }
}
