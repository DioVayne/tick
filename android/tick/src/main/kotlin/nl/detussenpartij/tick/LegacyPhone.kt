package nl.detussenpartij.tick

import android.content.ActivityNotFoundException
import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.account.LoginResult
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.sync.SyncHooks
import nl.detussenpartij.tick.core.sync.SyncResult
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * How trading a pairing code went.
 *
 * @property ok this phone is logged in with it now.
 * @property lose not null: nothing happened yet. The code is of somebody else, and this was not sent and would be
 *   lost; ask (`UnsentText.lose`), then `LegacyPhone.pairAnyway` or `pairCancel`.
 */
class Paired(@JvmField val ok: Boolean, @JvmField val lose: LoginResult.WouldLose? = null)

/**
 * The door between the features of milestone 4C (`feature/phonecal`, `voice`, `updates`, `phone`) and the classes
 * copied from the old app (`src/main/java`: PhoneCal, PhoneCalPlan, PhoneCalView, UpdateCheck, DeviceStatus,
 * PairActivity, …; in `src/general/java`, so not in the Google Play app: VoiceAdd and Updates). A feature only talks
 * to this object.
 *
 * What it replaces of the old app:
 * - `PhoneCal.sync` at the end of `Sync.refresh` → [install] hangs it on "a round of the sync ended well"
 *   (`SyncHooks.afterSync`); how often it really sends is the rule of the old app (`PhoneCalPlan.due`);
 * - `Updates.checkIfDue` in the job → the same, on "the periodic job ran" (`SyncHooks.afterPeriodic`);
 * - `QuickAddActivity.setUpVoice` → [install] puts the hook for the microphone button in place (general build only);
 * - `DeviceStatus.report` after a permission changed (PairActivity) → [reportStatus], from the phone screen;
 * - `Api.redeem` and what followed it in PairActivity → [pair].
 *
 * Whether a feature is on is asked from the user's switch itself ([Features]), as place alerts do: the sync also runs
 * in a process without a screen, where the registry of features starts nothing.
 */
object LegacyPhone {
    private const val TAG = "Tick"

    /** The id of the screen "What the phone must allow" (feature/phone); the app shortcut `phone_settings` opens it. */
    const val SCREEN: String = "phone"

    /** How many calendars of one phone Tick takes. */
    const val MAX_PHONE_CALS: Int = PhoneCalPlan.MAX_CALENDARS

    /** The server's setting that says this Tick can link calendars. */
    const val CALENDARS_FLAG: String = Features.CALENDARS

    /** The id of the feature "Calendars on this phone" (feature/phonecal). */
    const val PHONECAL: String = Features.PHONECAL

    /** The screen with a page of the Tick itself (feature/webpages), and the server's setting that says there are any. */
    const val WEB: String = "web"
    const val WEB_FLAG: String = "webLogin"

    /** The server's setting that says speaking tasks is on for this Tick (the test feature `voicetasks`). */
    const val VOICE_FLAG: String = Features.VOICE_TASKS

    /** One thread for what a feature starts or stops (the network, the calendar of the phone). */
    @Volatile var worker: ExecutorService = Executors.newSingleThreadExecutor { r -> Thread(r, "tick-phone").apply { isDaemon = true } }

    /** Where a feature's `start` and `stop` get the application from; see `LegacyLocation.application`. */
    @Volatile var application: () -> Context? = { TickCore.peek()?.context }

    private val installed = AtomicBoolean()

    private fun background(what: String, work: (Context) -> Unit) {
        val app = application()?.applicationContext ?: return
        // For the login of the moment it is asked: work that waits here does nothing any more once that login is over.
        worker.execute(
            LegacyTasks.pin(app) {
                try {
                    work(app)
                } catch (t: Throwable) {
                    Log.w(TAG, "$what mislukt", t)
                }
            },
        )
    }

    /**
     * Hangs the work on the data layer and puts the voice hook in place. Called when the app's list of features is
     * made (the `init` of the features), so in every start of the process, also one without a screen. Safe to call
     * more than once. No timer of its own: everything rides on the sync of `:core`.
     */
    fun install() {
        if (!installed.compareAndSet(false, true)) return
        GeneralParts.installVoice()
        SyncHooks.afterSync += { context, round ->
            BatteryChoice.saw(context, Battery.unrestricted(context))
            HiddenLine.sawPhone(context)
            if (round.result == SyncResult.Ok) {
                withContext(Dispatchers.IO) { PhoneCal.sync(context.applicationContext) }
                PhoneCalLinks.afterSync(context)
            }
        }
        SyncHooks.loggedIn += { context -> PhoneCalLinks.loggedIn(context) }
        SyncHooks.afterPeriodic += { context -> withContext(Dispatchers.IO) { GeneralParts.updateCheckIfDue(context.applicationContext) } }
        // The line on Today that was closed is of that account; whoever comes next has to see it.
        SyncHooks.accountWiped += { context -> if (!mayReturn) HiddenLine.forget(context) }
        // What belongs to the account (the ticked calendars) goes with `Prefs.wipeAccountData`, which place alerts
        // call on `SyncHooks.accountWiped` (LegacyLocation.accountWiped).
    }

    // ---------- calendars on this phone (feature/phonecal) ----------

    /** One calendar of the phone in the list: its number there, its name, the account it is of (null when that adds nothing), and whether it is on. */
    data class PhoneCalRow(val id: String, val name: String, val account: String?, val checked: Boolean)

    /**
     * What the block "Calendars on this phone" shows.
     *
     * @property permitted Tick may read the calendar.
     * @property rows the calendars on the phone; empty without the permission.
     * @property status the line under the list: what to do, how it stands, or what went wrong.
     * @property unread the phone would not say which calendars it has just now: [rows] is empty, but that means nothing.
     */
    data class PhoneCalState(val permitted: Boolean, val rows: List<PhoneCalRow>, val status: String, val unread: Boolean = false)

    /** Reads the calendars of the phone and what the phone kept: off the main thread. */
    suspend fun phoneCalState(context: Context): PhoneCalState = withContext(Dispatchers.IO) {
        val s = PhoneCalView.state(context.applicationContext)
        PhoneCalState(s.permitted, s.rows.map { PhoneCalRow(it.id, it.name, it.account.ifEmpty { null }, it.checked) }, s.status, s.unread)
    }

    /** How many calendars of this phone are ticked. Cheap: a setting of the app. */
    fun tickedCalendars(context: Context): Int = PhoneCalPlan.split(Prefs.phoneCals(context)).size

    /** Ticks or unticks the calendar [id]. False when it may not: [MAX_PHONE_CALS] are ticked already. */
    suspend fun togglePhoneCal(context: Context, id: String, checked: Boolean): Boolean =
        ours(context) { PhoneCalView.toggle(it, id, checked) }

    /** Sends the ticked calendars now when there is something to send (after a tick). Waits for the server. */
    suspend fun sendPhoneCals(context: Context) = ours(context) { PhoneCal.sync(it) }

    /** A moment as the block writes it: "Wed 11:02". */
    fun whenText(context: Context, ms: Long): String = PhoneCalView.whenText(context, ms)

    // For the login of this moment, off the main thread.
    private suspend fun <T> ours(context: Context, work: (Context) -> T): T = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        withContext(LegacyTasks.mark(app)) { work(app) }
    }

    /** The phone answered the question for the calendar: an old "may not read" message is wiped when it may now. */
    fun phoneCalPermissionAnswered(context: Context) = PhoneCalView.permissionAnswered(context.applicationContext)

    /**
     * The feature was switched on or off (Settings → Features). Off: the server is told once to forget the calendars
     * of this phone, and nothing is read any more. On: the ticked calendars go to the server again.
     */
    fun phoneCalSwitched() = background("Agenda's van de telefoon bijwerken") { app -> PhoneCal.sync(app) }

    // ---------- the update check (feature/updates) ----------

    /**
     * May this app offer an update from GitHub Releases? Only the general build, and only while its application id is
     * the one the release files are built for ([UpdateRule]): Tick Next (`….next`) never.
     */
    fun updatesAvailable(): Boolean = updatesAvailable(BuildConfig.PLAY_STORE, BuildConfig.APPLICATION_ID)

    /** See [updatesAvailable]; for a test that asks about another build. */
    fun updatesAvailable(playStore: Boolean, applicationId: String): Boolean = GeneralParts.PRESENT && UpdateRule.offers(playStore, applicationId)

    /** The answer to "Check for updates". */
    sealed interface UpdateAnswer {
        /** [version] is newer than this app. */
        data class Newer(val version: String) : UpdateAnswer

        /** This app is the newest. */
        data object Latest : UpdateAnswer

        /** GitHub could not be asked; [reason] says why, as the phone words it. */
        data class Failed(val reason: String) : UpdateAnswer
    }

    /** Asks GitHub now, also when it was asked less than a day ago. Waits for the network. */
    suspend fun checkForUpdate(context: Context): UpdateAnswer = withContext(Dispatchers.IO) {
        try {
            GeneralParts.updateCheckNow(context.applicationContext)?.let { UpdateAnswer.Newer(it) } ?: UpdateAnswer.Latest
        } catch (e: Exception) {
            Log.w(TAG, "updatecheck mislukt", e)
            UpdateAnswer.Failed(e.message.orEmpty())
        }
    }

    /**
     * Opens the download of the newest version in the browser, after the user's tap. The app itself never downloads
     * or installs anything; Android asks before it installs the file. False when there is nothing to open.
     */
    fun openUpdateDownload(context: Context): Boolean {
        val intent = GeneralParts.updateDownload(context.applicationContext) ?: return false
        return try {
            context.startActivity(intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) {
            Log.w(TAG, "geen browser voor de download", e)
            false
        }
    }

    // ---------- voice add (feature/voice) ----------

    /** Is voice add in this build? Not in the Google Play build (no recorder class, no microphone permission). */
    fun voiceInBuild(): Boolean = GeneralParts.PRESENT && !BuildConfig.PLAY_STORE

    /** Is there a recording, or a list of tasks made of one, that was not added yet? Reads: not on the main thread. */
    fun spokenWaits(context: Context): Boolean {
        val kept = Prefs.voiceKept(context.applicationContext)
        if (kept.isEmpty()) return false
        return try {
            val o = JSONObject(kept)
            o.has("preview") || File(Prefs.voiceDir(context.applicationContext), o.getString("file")).length() > 0
        } catch (_: JSONException) {
            false // VoiceAdd throws away what it cannot read
        }
    }

    // ---------- the state of this phone (feature/phone) ----------

    /** Tells the server how this phone stands when that changed (a permission was given or taken). Does not wait. */
    fun reportStatus() = background("Apparaatstatus melden") { app -> DeviceStatus.report(app) }

    // ---------- a pairing link (PairActivity) ----------

    /**
     * Trades the pairing [code] for a key at the Tick [base] and does what followed in the old PairActivity: the
     * pairing secret is used up, the widgets are drawn for the new account and the server hears the state of this
     * phone again (it dropped that with the old key). True when this phone is now logged in with it. Blocks.
     */
    @JvmStatic
    fun pair(context: Context, base: String, code: String): Paired = paired(context) { it.pair(base, code) }

    /** After [Paired.lose]: the person agreed to losing that. Blocks. */
    @JvmStatic
    fun pairAnyway(context: Context, asked: LoginResult.WouldLose): Paired = paired(context) { it.pairAnyway(asked) }

    /** After [Paired.lose]: the person went back; everything on the phone stays. Blocks. */
    @JvmStatic
    fun pairCancel(context: Context) = LegacyTasks.of(context.applicationContext).pairCancel()

    private fun paired(context: Context, how: (LegacyTasks) -> Paired): Paired {
        val app = context.applicationContext
        val result = how(LegacyTasks.of(app))
        if (!result.ok) return result
        try {
            Prefs.clearPairNonce(app)
            Prefs.setDeviceStatus(app, "", 0)
            TaskWidgetProvider.updateAll(app)
            DeviceStatus.report(app)
        } catch (e: Exception) {
            Log.w(TAG, "Na het koppelen", e)
        }
        return result
    }
}
