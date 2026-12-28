package nl.detussenpartij.tick.feature.push

import android.content.Context
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.data.TickCore

/**
 * Receives what the server pushes. A push of Tick is a data message with one field, `enc`: the JSON a browser gets as
 * web push, closed for this phone alone (`src/fcm.ts`). Opening it is `PushInbox` in `:core`, and showing it, leaving
 * out doubles and starting a sync `Reminders.onPush`; this class only hands it over.
 *
 * A message with the field `payload` is one of an older server that Firebase could read: it is left alone, whatever
 * else is in it.
 *
 * Android starts this service in a fresh process when a push arrives while the app is closed; Firebase is then
 * started from the options kept on the phone.
 */
class TickPushService : FirebaseMessagingService() {
    override fun onCreate() {
        FirebasePush.startFromCache(this)
        super.onCreate()
    }

    override fun onMessageReceived(message: RemoteMessage) {
        if (PAYLOAD in message.data) return
        onSealed(applicationContext, message.data[ENC] ?: return)
    }

    /** Firebase registered this install: [installationId] is the address the server pushes to. */
    override fun onRegistered(installationId: String) {
        if (FirebasePush.registered(applicationContext, installationId)) onAddress(applicationContext)
    }

    companion object {
        const val ENC = "enc"
        private const val PAYLOAD = "payload"

        // Android keeps the phone awake for a push while this service is busy with it, about ten seconds.
        private const val HOLD_MS = 9_500L

        /** What happens with a push; a test puts its own in. Called on the service's own thread, not the main one. */
        @Volatile var onSealed: (Context, String) -> Unit = { context, sealed ->
            val core = TickCore.get(context)
            // For when it does not open: new keys are registered at once, also in a start without a screen.
            core.push.attach(FirebasePush(context))
            // The work is the app's own (a sync it started goes on); the service waits for the notification as long
            // as it may, so the phone does not fall asleep before it is shown.
            val work = core.scope.launch { core.inbox.arrived(sealed) }
            runBlocking { withTimeoutOrNull(HOLD_MS) { work.join() } }
        }

        /** The address changed without the app asking: tell the server (also in a start without a screen). */
        @Volatile var onAddress: (Context) -> Unit = { context ->
            val core = TickCore.get(context)
            core.push.attach(FirebasePush(context))
            core.push.retry()
        }
    }
}
