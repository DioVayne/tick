package nl.detussenpartij.tick.feature.push

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import nl.detussenpartij.tick.core.notify.PushAddress
import nl.detussenpartij.tick.core.notify.PushConfig
import nl.detussenpartij.tick.core.notify.PushSource
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.coroutines.resume

/**
 * Firebase Cloud Messaging, started by hand. There is no `google-services.json` and no Google Services plugin: which
 * Firebase project to use is the server's to say (`fcm` in `GET /api/config`), so the same app works with any Tick.
 *
 * Nothing of Firebase runs until [address] is called with the server's config: its start-up provider is taken out of
 * the manifest, registering by itself and every kind of measuring are switched off there (`src/push/
 * AndroidManifest.xml`), and Analytics is not in the app at all. The options that were used are kept
 * (SharedPreferences `tick_push`), so the service that receives a push in a fresh process can start Firebase without
 * asking the server first ([startFromCache]).
 *
 * The address is the app's **Firebase installation ID** (FID): `register()` makes the install known to FCM, and FCM
 * answers through `TickPushService.onRegistered` with the FID the server must send to. (Registration tokens,
 * `getToken()`, are the older way and deprecated by Firebase.) Registering happens once per start of the app, as
 * Firebase asks of an app that does not let it register by itself.
 */
class FirebasePush(context: Context) : PushSource {
    private val app = context.applicationContext

    override suspend fun address(config: PushConfig, appId: String): PushAddress? = withContext(Dispatchers.IO) {
        val options = Options(config.projectId, config.senderId, config.apiKey, appId)
        start(app, options)
        save(app, options)
        known?.takeIf { it.first == options }?.let { return@withContext PushAddress(it.second) }
        val waiter = CompletableDeferred<String>()
        waiters += waiter
        try {
            // register() only says it worked; the FID itself comes to the service (onRegistered → [registered]).
            withTimeoutOrNull(TIMEOUT_MS) { if (FirebaseMessaging.getInstance().register().done()) waiter.await() else null }?.let { PushAddress(it) }
        } finally {
            waiters -= waiter
        }
    }

    override suspend fun forget(): Unit = withContext(Dispatchers.IO) {
        // Never started (the server never offered push): nothing to give up, and Firebase stays asleep.
        if (load(app) == null) return@withContext
        if (startFromCache(app)) withTimeoutOrNull(TIMEOUT_MS) { FirebaseMessaging.getInstance().unregister().done() }
        known = null
        save(app, null)
    }

    /** What Firebase needs to know to be this app in the server's project. */
    data class Options(val projectId: String, val senderId: String, val apiKey: String, val appId: String)

    companion object {
        private const val FILE = "tick_push"
        private const val TIMEOUT_MS = 30_000L
        private val lock = Any()
        private val waiters = CopyOnWriteArrayList<CompletableDeferred<String>>()

        /** The FID Firebase gave in this run of the app, with the options it belongs to. */
        @Volatile private var known: Pair<Options, String>? = null

        /**
         * Firebase says this install is registered under [fid]. True when that is news nobody asked for (the FID
         * changed: the app's data was cleared or restored on another phone): the server must hear it.
         */
        fun registered(context: Context, fid: String): Boolean {
            val before = known
            load(context)?.let { known = it to fid }
            val waiting = waiters.toList()
            waiting.forEach { it.complete(fid) }
            return waiting.isEmpty() && before?.second != fid
        }

        /** Starts Firebase with the options of the last time, when there are any. For the service: no network, one small file. */
        fun startFromCache(context: Context): Boolean {
            val options = load(context) ?: return false
            return try {
                start(context, options)
                true
            } catch (_: RuntimeException) {
                false
            }
        }

        /** Makes the default FirebaseApp with these options; one that runs with other options (another server) is replaced. */
        fun start(context: Context, options: Options): FirebaseApp = synchronized(lock) {
            val wanted = FirebaseOptions.Builder()
                .setProjectId(options.projectId)
                .setGcmSenderId(options.senderId)
                .setApiKey(options.apiKey)
                .setApplicationId(options.appId)
                .build()
            val running = FirebaseApp.getApps(context).firstOrNull { it.name == FirebaseApp.DEFAULT_APP_NAME }
            if (running != null) {
                if (running.options == wanted) return running
                running.delete()
                known = null
            }
            FirebaseApp.initializeApp(context.applicationContext, wanted)
        }

        fun load(context: Context): Options? {
            val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            return Options(
                prefs.getString("projectId", null) ?: return null,
                prefs.getString("senderId", null) ?: return null,
                prefs.getString("apiKey", null) ?: return null,
                prefs.getString("appId", null) ?: return null,
            )
        }

        fun save(context: Context, options: Options?) {
            if (load(context) == options) return
            val edit = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            if (options == null) edit.clear() else {
                edit.putString("projectId", options.projectId).putString("senderId", options.senderId)
                    .putString("apiKey", options.apiKey).putString("appId", options.appId)
            }
            edit.commit()
        }

        /** For tests: as if the app had just started. */
        internal fun reset() {
            known = null
            waiters.clear()
        }

        /** Waits for a Play services task; false when it failed (no Google Play services, no connection). */
        private suspend fun Task<*>.done(): Boolean = suspendCancellableCoroutine { cont ->
            addOnCompleteListener { done -> cont.resume(done.isSuccessful) }
        }
    }
}
