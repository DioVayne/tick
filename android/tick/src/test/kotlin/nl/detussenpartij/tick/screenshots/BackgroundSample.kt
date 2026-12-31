package nl.detussenpartij.tick.screenshots

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import nl.detussenpartij.tick.core.account.Account
import nl.detussenpartij.tick.core.net.HttpRequest
import nl.detussenpartij.tick.core.net.HttpResponse
import nl.detussenpartij.tick.core.net.HttpTransport
import java.io.ByteArrayOutputStream
import java.net.URI

/**
 * A Tick that keeps the background photo, in front of the [SampleServer] (or of another one that stands before it): `GET /api/background`, its version in
 * `GET /api/settings`, and `attachments` in `/config.js`, as src/background.ts and src/index.ts do once the photo may
 * be read with the app's key. [status] is what a server says that does not give it: 403 or 404.
 */
internal class BackgroundServer(private val inner: HttpTransport) : HttpTransport {
    @Volatile var version: String? = "1893495600000"
    @Volatile var picture: ByteArray = BackgroundSample.PHOTO
    @Volatile var status = 200

    /** Every request that is about the photo, in order. */
    val asked: MutableList<String> = ArrayList()

    override fun send(request: HttpRequest): HttpResponse {
        val res = inner.send(request)
        val uri = URI(request.url)
        if (request.method != "GET") return res
        return when (uri.rawPath) {
            "/config.js" -> HttpResponse(200, res.body.trimEnd().removeSuffix(";").removeSuffix("}") + ""","webLogin":true,"attachments":true};""" + "\n")
            "/api/config" -> HttpResponse(200, res.body.trimEnd().removeSuffix("}") + ""","appSettings":true}""")
            "/api/settings" -> {
                asked += "settings"
                HttpResponse(200, """{"timeZone":"Europe/Amsterdam","reminderTime":"09:00","dayReset":"04:00","weekStart":"mon","celebration":"confetti","driveMode":true,"tickmanager":true,"background":${version?.let { "\"$it\"" }}}""")
            }
            "/api/background" -> {
                asked += "photo ${uri.rawQuery}"
                if (status == 200) HttpResponse(200, "", bytes = picture) else HttpResponse(status, """{"error":"No","key":"${if (status == 403) "err.forbidden" else "err.not_found"}","vars":{}}""")
            }
            else -> res
        }
    }
}

internal object BackgroundSample {
    /** The [SampleTick] on a [BackgroundServer], as it is after the first round of the sync. */
    fun tick(lang: String, setup: BackgroundServer.() -> Unit = {}, kind: String = Account.KIND_APP): Pair<SampleTick, BackgroundServer> {
        lateinit var server: BackgroundServer
        val tick = SampleTick(lang, wrap = { BackgroundServer(it).apply(setup).also { s -> server = s } }, kind = kind)
        tick.features.setServerConfig(runBlocking { tick.repo.serverConfig.first() })
        return tick to server
    }

    /** One colour: to see on the screen whether the photo is there, and through what. */
    fun plain(color: Int, width: Int = 60, height: Int = 120): ByteArray = png(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) })

    /** An invented picture (nobody's photo): an evening sky, a sun, hills and stripes, light and dark next to each other. */
    val PHOTO: ByteArray by lazy {
        val (w, h) = 1500 to 2000
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(0f, 0f, 0f, h.toFloat(), intArrayOf(0xFF123A6B.toInt(), 0xFFE0607A.toInt(), 0xFFFFC46B.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        paint.shader = null
        paint.color = 0xFFFFF3C4.toInt()
        canvas.drawCircle(1040f, 620f, 230f, paint)
        for ((at, color) in listOf(1050f to 0xFF7B4B94, 1330f to 0xFF2F7F79, 1650f to 0xFF123F3A)) {
            paint.color = color.toInt()
            canvas.drawPath(Path().apply {
                moveTo(0f, at + 130)
                cubicTo(w * 0.3f, at - 170, w * 0.6f, at + 260, w.toFloat(), at)
                lineTo(w.toFloat(), h.toFloat())
                lineTo(0f, h.toFloat())
                close()
            }, paint)
        }
        paint.color = 0xFFFFFFFF.toInt()
        for (i in 0 until 9) canvas.drawRect(300f + i * 110, 1700f, 350f + i * 110, 1960f, paint)
        png(bitmap)
    }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
}
