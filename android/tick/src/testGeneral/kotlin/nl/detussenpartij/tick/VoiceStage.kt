package nl.detussenpartij.tick

import android.Manifest
import android.app.AlertDialog
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.View
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import nl.detussenpartij.tick.screenshots.BackgroundServer
import nl.detussenpartij.tick.screenshots.SampleServer
import nl.detussenpartij.tick.screenshots.SampleTick
import nl.detussenpartij.tick.ui.AppStage
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.io.IOException
import java.net.URI

/** The sample Tick whose owner turned speaking tasks on, with an answer of the test in place of the AI. */
internal class VoicedServer(private val inner: SampleServer) : HttpTransport {
    var on = true
    var drive = false
    var status = 200
    var body = """{"transcript":"bread and call Sam","tasks":[{"title":"Buy bread","list":"Home","subtasks":["Brown"]},{"title":"Call Sam"}],"left":900,"budget":10000}"""

    /** What was sent, as "audio/mp4 <the sound>". */
    val sounds = ArrayList<String>()
    var offline = false

    override fun send(request: HttpRequest): HttpResponse {
        val path = URI(request.url).rawPath
        if (path == "/api/config") return HttpResponse(200, """{"testFeatures":["voicetasks"],"voiceTasks":$on,"driveMode":$drive}""")
        if (path != "/api/voice/tasks") return inner.send(request)
        if (offline) throw IOException("no network")
        sounds += "${request.headers["Content-Type"]} ${request.bytes?.decodeToString()}"
        return HttpResponse(status, body)
    }
}

/**
 * A phone that can record in a test: the permission, a connection and the recorder's hook. The phone's own recorder is
 * a stand-in that writes nothing: the test writes the sound.
 */
internal class VoiceStage {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    lateinit var server: VoicedServer
        private set

    init {
        ShadowToast.reset()
        ShadowDialog.reset()
        app.getSharedPreferences("tick", Context.MODE_PRIVATE).edit().putString("token", "tick_sample").commit()
        QuickAddActivity.voice = VoiceAdd.Hook()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        connected(true)
    }

    /** [photo]: the account has a background photo. */
    fun tick(lang: String = "en", empty: Boolean = false, photo: Boolean = false): SampleTick {
        val tick = SampleTick(lang, empty = empty, kind = if (photo) Account.KIND_APP else "", wrap = { inner -> VoicedServer(inner).also { server = it }.let { if (photo) BackgroundServer(it) else it } })
        LegacyTasks.override = tick.legacy
        if (lang == "nl") server.body = """{"transcript":"verjaardag Sam, taart en slingers, en Sanne bellen","tasks":[{"title":"Verjaardag Sam","subtasks":["Taart","Slingers"]},{"title":"Sanne bellen","list":"Thuis","remind_at":"2030-01-10T14:00:00.000Z"}],"left":90000,"budget":100000}"""
        hear(tick)
        return tick
    }

    /** As the app does when the server's settings arrive. */
    fun hear(tick: SampleTick) = runBlocking {
        tick.repo.refresh()
        tick.features.setServerConfig(tick.repo.serverConfig.first())
    }

    fun connected(yes: Boolean) {
        val connection = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (yes) shadowOf(caps).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        shadowOf(connection).setNetworkCapabilities(connection.activeNetwork, caps)
    }

    fun dialog(): AlertDialog? = (ShadowDialog.getLatestDialog() as? AlertDialog)?.takeIf { it.isShowing }
    fun title(): String? = dialog()?.let { shadowOf(it).title?.toString() }
    fun recordings(): List<File> = Prefs.voiceDir(app).listFiles().orEmpty().filter { it.name.endsWith(".m4a") }

    /** Done: the recording [sound] goes to the server, and its answer comes. */
    fun stop(stage: AppStage, sound: String? = "sound") {
        if (sound != null) recordings().single().writeText(sound)
        dialog()!!.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        stage.until("the answer") { title() != app.getString(R.string.voice_working) }
    }

    /** The screen of [stage] with the dialog over it, as the phone shows it: two windows, so drawn one after the other. */
    fun capture(stage: AppStage, file: File) {
        val screen = stage.view(View::class.java)!!
        val over = dialog()!!.window!!.decorView
        val picture = Bitmap.createBitmap(screen.width, screen.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        screen.draw(canvas)
        canvas.drawColor(Color.argb(153, 0, 0, 0))
        canvas.translate((screen.width - over.width) / 2f, (screen.height - over.height) / 2f)
        over.draw(canvas)
        file.parentFile?.mkdirs()
        file.outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    fun end() {
        LegacyTasks.override = null
        QuickAddActivity.voice = null
    }
}
