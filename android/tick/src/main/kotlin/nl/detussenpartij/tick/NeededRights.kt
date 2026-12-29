package nl.detussenpartij.tick

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.flowWithLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher

/*
 * What Tick still needs of the phone, in one place: the dot on the gear, the line on Today and the group on top of Settings all
 * ask here, so they never say different things.
 */

/**
 * Something the phone does not allow while Tick needs it now.
 *
 * @property title what goes wrong because of it.
 * @property text what to do.
 * @property action what the button does ([PhoneAsk.go] does it).
 * @property asks Android asks it itself ("Allow"); false: the button opens the phone's settings ("Open phone settings").
 */
data class NeededRight(val check: PhoneCheck, val title: Int, val text: Int, val action: PhoneAction, val asks: Boolean) {
    /** "Leave it" is only for the battery ([BatteryChoice]). */
    val canLeave: Boolean get() = check == PhoneCheck.BATTERY

    /** The words on the button. */
    val button: Int get() = NeededRights.button(asks)
}

/** The rules and the words. Pure, so they can be tested without a phone; which ones are needed says [PhoneChecks.needed]. */
object NeededRights {
    /** @param playStore the Google Play build: it may not ask for the battery itself. */
    fun list(enabled: Set<String>, playStore: Boolean, facts: PhoneFacts, placesInUse: Boolean, batteryLeft: Boolean): List<NeededRight> =
        PhoneChecks.needed(enabled, facts, placesInUse, batteryLeft).map { right(it, enabled, playStore, facts, placesInUse && "places" in enabled) }

    /** Does Android ask [action] itself? If not it opens the phone's settings; the Google Play build may not ask for the battery. */
    fun asks(action: PhoneAction, playStore: Boolean): Boolean = action is PhoneAction.Ask || action is PhoneAction.Explain || (action == PhoneAction.Battery && !playStore)

    /** The words on the button of something that is missing: "Allow" only when Android [asks]. */
    fun button(asks: Boolean): Int = if (asks) R.string.nat_phone_perm_allow else R.string.nat_need_open

    private fun right(check: PhoneCheck, enabled: Set<String>, playStore: Boolean, facts: PhoneFacts, places: Boolean): NeededRight {
        val action = PhoneChecks.action(check, facts, reminders = "reminders" in enabled, places = places)
        val asks = asks(action, playStore)
        val (title, text) = when (check) {
            // Only the category of the places is off: the reminders do come.
            PhoneCheck.NOTIFICATIONS -> (if (action == PhoneAction.ChannelSettings(PhoneChecks.PLACE_CHANNEL)) R.string.nat_need_location else R.string.nat_need_notifications) to R.string.nat_need_notifications_do
            PhoneCheck.EXACT_ALARMS -> R.string.nat_need_exact to R.string.nat_need_exact_do
            PhoneCheck.BATTERY -> R.string.nat_need_battery to (if (places) R.string.nat_need_battery_places else R.string.nat_need_battery_changes)
            PhoneCheck.LOCATION -> R.string.nat_need_location to R.string.nat_need_location_do
            PhoneCheck.LOCATION_ALWAYS -> R.string.nat_need_always to R.string.nat_need_always_do
            PhoneCheck.ACTIVITY, PhoneCheck.CALENDAR, PhoneCheck.MICROPHONE -> error("$check is said by its own feature")
        }
        return NeededRight(check, title, text, action, asks)
    }

    /**
     * What keeps a reminder from coming, or from coming in time: the notifications first, then "Alarms & reminders".
     * Empty when the reminders are off in Tick: then nothing is wrong. The line on Today is about these.
     */
    fun reminders(enabled: Set<String>, facts: PhoneFacts): List<PhoneCheck> = if ("reminders" !in enabled) emptyList() else buildList {
        if (!facts.notifications || !facts.reminderChannel) add(PhoneCheck.NOTIFICATIONS)
        if (!facts.exactAlarms) add(PhoneCheck.EXACT_ALARMS)
    }
}

/**
 * How the phone stands with what Tick needs, for the screens in the shell; [WatchRights] keeps it up to date. What it says
 * follows from what was read, so everything on the screen changes in the same frame.
 */
@Stable
internal class RightsWatch(private val context: Context) {
    /** The features that are on. */
    var enabled: Set<String> by mutableStateOf(emptySet())

    /** How the phone stands; null: not looked at yet. */
    var facts: PhoneFacts? by mutableStateOf(null)

    /** Is there an open task with a reminder? Null until the tasks are read. */
    var waiting: Boolean? by mutableStateOf(null)

    /** See [rememberPlacesInUse]; only looked at while it makes a difference ([placesMatter]). */
    var placesInUse: Boolean? by mutableStateOf(null)

    /**
     * Goes up when somebody comes to look anew: the app is back on the screen, or the walk past the permissions, which
     * lay over everything, is over. Only then may a line come that was not there ([ComesAnew]).
     */
    var opening: Int by mutableIntStateOf(0)

    /** Does what the button of a permission does. */
    var go: (NeededRight) -> Unit = {}

    /** What is needed and missing. What depends on places is added once those are read ([complete]). */
    val rights: List<NeededRight> by derivedStateOf { facts?.let { rights(it) }.orEmpty() }

    /** Is all of [rights] known, also what depends on places? */
    val complete: Boolean by derivedStateOf { facts != null && (!placesMatter || placesInUse != null) }

    /** What is needed and missing when the phone stands like [facts]: for a screen that is there before the shell looked. */
    fun rights(facts: PhoneFacts): List<NeededRight> = rights(facts, placesInUse == true)

    /** What is wrong with the reminders ([NeededRights.reminders]). */
    val reminders: List<PhoneCheck> by derivedStateOf { facts?.let { NeededRights.reminders(enabled, it) }.orEmpty() }

    /** Is it known by now whether something is wrong with the reminders of a task? */
    val known: Boolean by derivedStateOf { facts != null && (reminders.isEmpty() || waiting != null) }

    /** Would a place that is in use need something that is missing? */
    val placesMatter: Boolean by derivedStateOf { facts?.let { rights(it, true) != rights(it, false) } == true }

    /**
     * Has the line on Today something to say to [who] ([lineOwner])? The bar about place alerts leaves it the word, so
     * there is one warning at a time: the notifications first, then the alarms, then location.
     */
    fun lineWanted(who: String): Boolean = known && reminders.isNotEmpty() && waiting == true && !HiddenLine.hidden(context, who, reminders)

    private fun rights(facts: PhoneFacts, inUse: Boolean) = NeededRights.list(enabled, BuildConfig.PLAY_STORE, facts, inUse, BatteryChoice.left(context))
}

/** What the shell knows about the permissions; null for a screen that is drawn without the shell. */
internal val LocalRights = staticCompositionLocalOf<RightsWatch?> { null }

/** Who is logged in, as [HiddenLine] keeps it. */
@Composable
internal fun lineOwner(): String = (LocalRepository.current.account.value as? AccountState.LoggedIn)?.let { accountMark(it.base, it.userId) }.orEmpty()

/**
 * When a warning above the tasks stands there: from the first picture of the list on, or not at all until somebody looks
 * anew ([RightsWatch.opening]), so no task ever moves down under a finger. It may go at any moment. One for each time a
 * list is opened.
 */
internal class ComesAnew {
    private var decided = -1
    private var may = false

    /**
     * Does it stand there, now that it is [wanted] (or not) in this [opening]? Asked every time it is drawn, also while
     * there is nothing to say. [free]: is the place free for it? Only asked at that first picture.
     */
    fun shows(opening: Int, wanted: Boolean, free: () -> Boolean = { true }): Boolean {
        if (decided != opening) {
            decided = opening
            may = wanted && free()
        } else if (!wanted) {
            may = false
        }
        return may
    }
}

/** Reads how the phone stands; a test puts its own answer here. */
internal object RightsPhone {
    val real: (Context) -> PhoneFacts = PhoneChecks::read

    @Volatile var read: (Context) -> PhoneFacts = real
}

/**
 * Looks at the phone for the shell: once beside the tasks when the app starts, off the main thread, and again every time the
 * app comes back, before it is drawn (the permissions may have been changed in the phone's settings meanwhile). The
 * places are only read while it matters: on a phone where all is well nothing more is asked of the disk.
 */
@Composable
internal fun WatchRights(watch: RightsWatch) {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current

    fun saw(now: PhoneFacts) {
        val before = watch.facts
        watch.facts = now
        BatteryChoice.saw(context, now.battery)
        HiddenLine.saw(context, watch.reminders)
        if (before == null || before == now) return
        // A reminder that could not be shown comes as soon as it may (within the hour, see Reminders).
        val shown = { facts: PhoneFacts -> facts.notifications && facts.reminderChannel }
        if (!shown(before) && shown(now)) TickCore.peek()?.let { core -> core.scope.launch { core.reminders.replan() } }
        if ("places" in watch.enabled && PhoneChecks.gainedLocation(before, now)) LegacyLocation.permissionsChanged(context)
        LegacyPhone.reportStatus()
    }
    LaunchedEffect(Unit) {
        val now = withContext(work) { RightsPhone.read(context) }
        if (watch.facts == null) saw(now)
    }
    // Back from the phone's settings the app is started and at once resumed: one look is enough, and it is the first one,
    // so the first picture is right. After a question of Android, which only lies over the app, it is only resumed.
    val fresh = remember { booleanArrayOf(false) }
    LifecycleStartEffect(Unit) {
        if (watch.facts != null) {
            saw(RightsPhone.read(context))
            watch.opening++
            fresh[0] = true
        }
        onStopOrDispose {}
    }
    LifecycleResumeEffect(Unit) {
        if (watch.facts != null && !fresh[0]) saw(RightsPhone.read(context))
        fresh[0] = false
        onPauseOrDispose {}
    }
    val ask = rememberAsking({ watch.facts }) { saw(RightsPhone.read(context)) }
    watch.go = { right -> ask(right.check, right.action) }

    // Always, so it is there when something turns out to be wrong after coming back. The tasks are read anyway, and by the
    // shortest way: a list that was waited for longer than for its bars must not be drawn before this is known.
    val waiting = remember(repo) { repo.openTasks.map { open -> open.any { it.remindAt != null } }.distinctUntilChanged() }
    val life = LocalLifecycleOwner.current
    LaunchedEffect(waiting, life) { waiting.flowWithLifecycle(life.lifecycle).collect { watch.waiting = it } }
    if (watch.placesMatter) {
        val used = rememberPlacesInUse()
        SideEffect { watch.placesInUse = used }
    }
}

/**
 * Are location notifications used: is there a saved place, or an open task with a place? Only then do they need the
 * phone's permission. Null until that is read.
 */
@Composable
internal fun rememberPlacesInUse(): Boolean? {
    val repo = LocalRepository.current
    val work = LocalWorkDispatcher.current
    val used by remember(repo, work) {
        combine(repo.openTasks, repo.places.saved) { open, saved -> saved.isNotEmpty() || open.any { it.location != null } }.distinctUntilChanged().flowOn(work)
    }.collectAsStateWithLifecycle(null)
    return used
}

/**
 * The line on Today that was closed with its cross: for this login, with exactly this missing ([NeededRights.reminders]).
 * It comes back as soon as that is something else, also when it was all right in between ([saw]). Kept on the phone; it
 * goes with the data of the account.
 */
internal object HiddenLine {
    private const val KEY = "line_hidden"

    /** Goes up with every change, so a screen that asked [hidden] draws again. */
    private val changes = mutableIntStateOf(0)

    fun hidden(context: Context, who: String, missing: List<PhoneCheck>): Boolean {
        changes.intValue
        return kept(context) == who + ":" + set(missing)
    }

    fun hide(context: Context, who: String, missing: List<PhoneCheck>) = keep(context, who + ":" + set(missing))

    /** After a sync, also without a screen: is it still so? Reads the phone only while something was closed. */
    fun sawPhone(context: Context) {
        if (kept(context) != null) saw(context, NeededRights.reminders(setOf("reminders"), PhoneChecks.read(context)))
    }

    /** This is missing now. Cheap; called at every look. */
    fun saw(context: Context, missing: List<PhoneCheck>) {
        val kept = kept(context) ?: return
        if (kept.substringAfter(':') != set(missing)) forget(context)
    }

    fun forget(context: Context) = keep(context, null)

    private fun set(missing: List<PhoneCheck>) = missing.joinToString(",") { it.name }

    private fun kept(context: Context): String? = RightsKept.prefs(context).getString(KEY, null)

    private fun keep(context: Context, line: String?) {
        if (line == kept(context)) return
        RightsKept.prefs(context).edit().putString(KEY, line).apply()
        changes.intValue++
    }
}
