package nl.detussenpartij.tick

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Binder
import android.os.Bundle
import android.os.IBinder
import android.os.Parcel
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.notify.Ringing
import nl.detussenpartij.tick.core.notify.TaskNotes
import nl.detussenpartij.tick.core.sync.Aftermath
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.util.Locale

/**
 * Only in the build that comes in the place of the app before it (src/switch, docs/switch-over.md). That app showed the
 * web app through the browser, and the browser hands the notifications of that web app to it: to this service, by the
 * name `android.support.customtabs.trusted.TRUSTED_WEB_ACTIVITY_SERVICE`. After the update the browser still has its
 * subscription, so they keep coming. What the app says itself is not shown again ([nl.detussenpartij.tick.core.takeover.BrowserNotes]);
 * the rest is shown as before. Without this service the browser would show all of it itself, next to the app's own.
 *
 * The protocol is that of `ITrustedWebActivityService` (androidx.browser 1.10.0), written out here: the app has no web
 * page in a browser any more, so not the library either. Only the browser that the old app opened itself is answered
 * ([BrowserToken]): any app on the phone can bind to this.
 */
class TickDelegationService : Service() {
    override fun onBind(intent: Intent?): IBinder = Door(applicationContext)

    /** The calls of the browser. They come on a thread of the system and must not wait: the browser asks from its own main thread. */
    internal class Door(
        private val app: Context,
        private val signed: (name: String, print: ByteArray) -> Boolean = { name, print -> app.packageManager.hasSigningCertificate(name, print, PackageManager.CERT_INPUT_SHA256) },
    ) : Binder() {
        private val manager: NotificationManager get() = app.getSystemService(NotificationManager::class.java)

        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(DESCRIPTOR)
                return true
            }
            if (code !in CALLS) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(DESCRIPTOR)
            if (!known(getCallingUid())) throw SecurityException("Not the browser this app was opened with")
            when (code) {
                SMALL_ICON_ID -> {
                    reply?.writeNoException()
                    reply?.writeInt(R.drawable.ic_notify)
                }
                else -> {
                    val args = if (code == ACTIVE || code == SMALL_ICON) null else data.args(code)
                    val answer = clean { answer(code, args) }
                    reply?.writeNoException()
                    if (code != CANCEL) reply?.writeTypedObject(answer, android.os.Parcelable.PARCELABLE_WRITE_RETURN_VALUE)
                }
            }
            return true
        }

        private fun Parcel.args(code: Int): Bundle? {
            if (code == EXTRA) readString()
            return readTypedObject(Bundle.CREATOR)?.apply { classLoader = Notification::class.java.classLoader }
        }

        /** Our own calls of the system as ourselves, not as the browser. */
        private fun <T> clean(work: () -> T): T {
            val caller = clearCallingIdentity()
            try {
                return work()
            } finally {
                restoreCallingIdentity(caller)
            }
        }

        private fun known(uid: Int): Boolean = clean {
            val token = BrowserToken.stored(app)
            token != null && app.packageManager.getPackagesForUid(uid).orEmpty().any { token.fits(it, signed) }
        }

        private fun answer(code: Int, args: Bundle?): Bundle? = when (code) {
            ENABLED -> result(allowed(args?.getString(CHANNEL_NAME)))
            NOTIFY -> result(notify(args))
            CANCEL -> null.also { Ringing.cancel(app, args?.getString(TAG), args?.getInt(ID) ?: 0) }
            // The browser looks here for its own ones only: those of the app itself have other names.
            ACTIVE -> Bundle().apply { putParcelableArray(ACTIVE_ONES, manager.activeNotifications.filter { it.tag?.startsWith("p#") == true }.toTypedArray()) }
            // Never nothing: the browser reads this answer without looking whether there is one, and stops altogether.
            SMALL_ICON -> Bundle().apply { putParcelable(ICON, icon()) }
            else -> null // none of the extra commands
        }

        private fun icon(): Bitmap? = app.getDrawable(R.drawable.ic_notify)?.let { drawn ->
            val size = (ICON_DP * app.resources.displayMetrics.density).toInt()
            Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
                drawn.setBounds(0, 0, size, size)
                drawn.draw(Canvas(it))
            }
        }

        private fun result(yes: Boolean) = Bundle().apply { putBoolean(SUCCESS, yes) }

        private fun allowed(channel: String?): Boolean = manager.areNotificationsEnabled() &&
            (channel == null || manager.getNotificationChannel(channelId(channel))?.importance != NotificationManager.IMPORTANCE_NONE)

        private fun notify(args: Bundle?): Boolean {
            val tag = args?.getString(TAG)
            val id = args?.getInt(ID) ?: return false
            @Suppress("DEPRECATION") // the typed one is there from Android 13
            val note = args.getParcelable<Notification>(NOTE) ?: return false
            val name = args.getString(CHANNEL_NAME) ?: return false
            if (!allowed(name)) return false
            val core = TickCore.get(app)
            val held = Aftermath.sending(app) // Android may end the app as soon as the browser lets go
            core.scope.launch {
                try {
                    core.browserNotes?.handOver(tag) { show(tag, id, note, name) }
                } finally {
                    held.end()
                }
            }
            return true
        }

        private fun show(tag: String?, id: Int, note: Notification, name: String): Boolean = try {
            val channel = channelId(name)
            manager.createNotificationChannel(NotificationChannel(channel, name, NotificationManager.IMPORTANCE_DEFAULT))
            val shown = Notification.Builder.recoverBuilder(app, note).setChannelId(channel)
            // A task has one notification, and the newest rings (TaskNotes). This one keeps the browser's name: it looks for it.
            if (TaskNotes.browserTask(tag) != null) shown.setOnlyAlertOnce(false)
            Ringing.post(app, tag, id, shown)
            TaskNotes.handedOver(app, tag, id)
            true
        } catch (e: RuntimeException) {
            Log.w("Tick", "a notification of the browser could not be shown: ${e.javaClass.simpleName}")
            false
        }
    }

    internal companion object {
        const val DESCRIPTOR = "android.support.customtabs.trusted.ITrustedWebActivityService"
        const val NOTIFY = 2
        const val CANCEL = 3
        const val SMALL_ICON_ID = 4
        const val ACTIVE = 5
        const val ENABLED = 6
        const val SMALL_ICON = 7
        const val EXTRA = 9
        val CALLS = setOf(NOTIFY, CANCEL, SMALL_ICON_ID, ACTIVE, ENABLED, SMALL_ICON, EXTRA)

        const val TAG = "android.support.customtabs.trusted.PLATFORM_TAG"
        const val ID = "android.support.customtabs.trusted.PLATFORM_ID"
        const val NOTE = "android.support.customtabs.trusted.NOTIFICATION"
        const val CHANNEL_NAME = "android.support.customtabs.trusted.CHANNEL_NAME"
        const val ACTIVE_ONES = "android.support.customtabs.trusted.ACTIVE_NOTIFICATIONS"
        const val ICON = "android.support.customtabs.trusted.SMALL_ICON_BITMAP"
        const val ICON_DP = 24
        const val SUCCESS = "android.support.customtabs.trusted.NOTIFICATION_SUCCESS"

        /** The same channel the old app made for [name], with what the user chose for it. */
        fun channelId(name: String): String = name.lowercase(Locale.ROOT).replace(' ', '_') + "_channel_id"
    }
}

/**
 * Which browser the old app opened the web app with: its package and the fingerprints of its signature, as Android
 * Browser Helper kept them (`SharedPreferencesTokenStore`). Without it nobody is answered.
 */
internal class BrowserToken(private val name: String, private val fingerprints: List<ByteArray>) {
    fun fits(caller: String, signed: (String, ByteArray) -> Boolean): Boolean =
        caller == name && fingerprints.isNotEmpty() && fingerprints.all { signed(caller, it) }

    companion object {
        const val FILE = "com.google.androidbrowserhelper"
        const val KEY = "SharedPreferencesTokenStore.TOKEN"

        fun stored(context: Context): BrowserToken? = parse(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, null))

        /** `TokenContents` of androidx.browser: the name, how many fingerprints, and of each its length and its bytes. */
        fun parse(text: String?): BrowserToken? = try {
            DataInputStream(ByteArrayInputStream(Base64.decode(text.orEmpty(), Base64.NO_WRAP or Base64.NO_PADDING))).use { read ->
                val name = read.readUTF()
                val count = read.readInt().also { require(it in 1..MAX) }
                BrowserToken(name, List(count) { ByteArray(read.readInt().also { size -> require(size in 1..MAX) }).also(read::readFully) })
            }
        } catch (_: Exception) {
            null
        }

        private const val MAX = 64
    }
}
