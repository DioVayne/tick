package nl.detussenpartij.tick.core.notify

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.account.SessionMark
import nl.detussenpartij.tick.core.net.ApiResult

/** How push from the server stands on this phone, for the line in Settings. */
enum class PushState {
    /** This build of the app has no push (built with `-PtickPush=off`). */
    NOT_IN_BUILD,

    /** The server has no Firebase set up, or not for this app, or does not encrypt its pushes; or nobody is logged in. */
    NOT_CONFIGURED,

    /** Getting an address from Firebase, or telling the server. */
    BUSY,

    /** The server knows where to push. */
    ON,

    /** It did not work (no Google Play services, no connection, the server refused); tried again after the next sync. */
    ERROR,
}

/**
 * Where the server can push to this install of the app.
 *
 * @property value the address itself, as the push service gave it.
 * @property kind what it is, as the server's `POST /api/push/fcm` names it: [FID] (a Firebase installation ID, what
 *   Firebase Cloud Messaging delivers to now) or [TOKEN] (a registration token, the older kind).
 */
data class PushAddress(val value: String, val kind: String = FID) {
    companion object {
        const val FID = "fid"
        const val TOKEN = "token"
    }
}

/**
 * Where the app's push address comes from. The build with push implements it with Firebase Cloud Messaging; the code
 * in `:core` and the tests never see Firebase.
 */
interface PushSource {
    /**
     * The address of this app in the Firebase project in [config], starting Firebase and registering with it when
     * needed; [appId] is the id Firebase gave this app. Null when it could not be had.
     */
    suspend fun address(config: PushConfig, appId: String): PushAddress?

    /** Gives the address up: this phone gets no pushes any more. Does nothing when there never was one. */
    suspend fun forget()
}

/**
 * Keeps the server informed of where to push to this phone, and with which key. Dormant by design: while the server
 * gives no `fcm` in `GET /api/config` (its owner has not set Firebase up), does not encrypt its pushes
 * ([PushConfig.parse]), or does not list this app's package, nothing here talks to Firebase and
 * [state] says [PushState.NOT_CONFIGURED].
 *
 * With a config and a login it asks [PushSource] for the address and registers it (`POST /api/push/fcm`); the
 * repository remembers what it registered, so this costs a request only when the address, the key, the language or the
 * account changed. When the config goes away the address is given up. Logging out unregisters in the repository
 * (while the key still works) and gives the address up here.
 *
 * @param register tells the server (`TickRepository.registerPush`).
 * @param unregister takes this phone's address off the server (`TickRepository.unregisterPush`).
 * @param session runs a piece of work for the login that is there now (`TickRepository.forLogin`): what was read for one
 *   account is never registered for the next.
 * @param tick anything that changes when it is worth trying again after a failure (the moment of the last sync).
 * @param appPackage the application id of this app, looked up in [PushConfig.apps].
 * @param locale the language of the app, `en` or `nl`: pushes arrive in it.
 */
class PushRegistrar(
    private val account: Flow<AccountState>,
    private val config: Flow<PushConfig?>,
    private val tick: Flow<*>,
    private val register: suspend (address: PushAddress, app: String, locale: String?) -> ApiResult,
    private val unregister: suspend () -> Unit,
    private val appPackage: String,
    private val locale: () -> String?,
    private val scope: CoroutineScope,
    private val session: suspend (suspend () -> Unit) -> Unit = { it() },
) {
    private val current = MutableStateFlow(PushState.NOT_IN_BUILD)
    private val mutex = Mutex()
    private var watching: Job? = null

    @Volatile private var source: PushSource? = null

    val state: StateFlow<PushState> = current

    /** Gives the registrar its Firebase. Without this call (a build without push) nothing ever happens. */
    fun attach(source: PushSource) {
        if (this.source == null) this.source = source
        if (current.value == PushState.NOT_IN_BUILD) current.value = PushState.NOT_CONFIGURED
    }

    /** Starts following the login and the server's config. Safe to call again. */
    @Synchronized
    fun start(source: PushSource) {
        attach(source)
        if (watching?.isActive == true) return
        watching = scope.launch {
            combine(account, config, tick) { a, c, _ -> a to c }.collectLatest { (a, _) -> if (a !is AccountState.Loading) apply() }
        }
    }

    /** Stops following. What was registered stays as it is. */
    @Synchronized
    fun stop() {
        watching?.cancel()
        watching = null
    }

    /** Looks again now: Firebase gave a new address, or the user asked. Works without [start] (a background start). */
    fun retry() {
        scope.launch { apply() }
    }

    /** As [retry], and returns when it is done: for a push that woke the phone. */
    suspend fun again() = apply()

    private suspend fun apply() = mutex.withLock { session { tell() } }

    // The login and the config are read here, for the login this work is for, and not taken along from before.
    private suspend fun tell() {
        val source = source ?: return
        val account = account.first { it !is AccountState.Loading }
        val config = config.first()
        try {
            val appId = config?.apps?.get(appPackage)
            if (account !is AccountState.LoggedIn || config == null || appId == null) {
                current.value = PushState.NOT_CONFIGURED
                if (account is AccountState.LoggedIn) unregister()
                source.forget()
                return
            }
            if (current.value != PushState.ON) current.value = PushState.BUSY
            val address = source.address(config, appId)
            current.value = if (address != null && register(address, appPackage, locale()) is ApiResult.Ok) PushState.ON else PushState.ERROR
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            current.value = PushState.ERROR
        }
    }
}

/**
 * Where a push of the server comes in, still closed ([PushCrypto]). One that opens goes on to [show]
 * ([Reminders.onPush]). One that does not was closed for other keys than this phone has now (they got lost, or the
 * phone made new ones while it was under way), or is not of the server at all. Nothing shows then; the phone fetches
 * the tasks, so nothing is missed for long, and makes new keys and registers those. That only now and then
 * ([PushKeyring.renew]): in between such a push does nothing at all.
 *
 * Needs no screen and no feature that was started: Android may have started the app for this push alone.
 *
 * @param session reads the login when needed and gives who is logged in, or null.
 * @param sync fetches the tasks from the server; false when that did not work.
 * @param register tells the server the keys there are now ([PushRegistrar.again]).
 */
class PushInbox(
    private val session: suspend () -> SessionMark?,
    private val keys: PushKeyring,
    private val show: suspend (payload: String) -> Notice?,
    private val sync: suspend () -> Boolean,
    private val register: suspend () -> Unit,
) {
    /** A push arrived with [sealed] in its field `enc`; null when it had none. Gives the notice when it was shown. */
    suspend fun arrived(sealed: String?): Notice? {
        if (sealed == null) return null
        val mark = session() ?: return null
        return withContext(mark) {
            val payload = keys.open(mark, sealed)
            if (payload != null) return@withContext show(payload)
            if (keys.renew(mark)) coroutineScope {
                launch { sync() }
                register()
            }
            null
        }
    }
}
