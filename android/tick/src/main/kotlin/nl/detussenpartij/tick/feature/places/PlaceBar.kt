package nl.detussenpartij.tick.feature.places

import android.content.Context
import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.ComesAnew
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.LegacyLocation.PlacesState
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.BarButton
import nl.detussenpartij.tick.core.design.BarButtonSize
import nl.detussenpartij.tick.core.design.BarRow
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.tasklist.TaskView
import nl.detussenpartij.tick.lineOwner
import nl.detussenpartij.tick.rememberPlacesInUse

/** What place alerts miss on this phone, as public/applink.js counts it (`locationProblems`). */
internal enum class PlaceTrouble(@param:StringRes val why: Int) {
    LOCATION(R.string.locbar_why_location),
    NOTIFICATIONS(R.string.locbar_why_notifications),
    BOTH(R.string.locbar_why_both),
}

/**
 * When the bar "Location reminders are not working" stands above a list: the rules of public/applink.js
 * (`showLocationBar`) for the app itself. Only while places are used (a saved one, or an open task with a place): who
 * never had one is not told that it does not work. Hidden with its button it stays away for three days, unless what is
 * missing changes meanwhile.
 */
internal object PlaceBarRules {
    const val SNOOZE_MS = 3 * 24 * 60 * 60 * 1000L

    /** The bar was hidden at [at] while [key] was the case. */
    data class Hidden(val key: String, val at: Long)

    /** Location "all the time" and notifications: null when both are there. What else can be off, Settings tells. */
    fun trouble(s: PlacesState): PlaceTrouble? {
        val location = !(s.fine && s.background)
        return when {
            location && !s.notifications -> PlaceTrouble.BOTH
            location -> PlaceTrouble.LOCATION
            !s.notifications -> PlaceTrouble.NOTIFICATIONS
            else -> null
        }
    }

    /**
     * What the bar still says on Today, once the line about the reminders is gone (`RightsLine`; while that stands there
     * the bar does not): with the reminders on, that notifications may not come was said there for all of them, and the
     * dot on the gear still says it.
     */
    fun onToday(trouble: PlaceTrouble): PlaceTrouble? = when (trouble) {
        PlaceTrouble.NOTIFICATIONS -> null
        PlaceTrouble.LOCATION, PlaceTrouble.BOTH -> PlaceTrouble.LOCATION
    }

    /** What hiding holds for: this login ([who]) with exactly this missing. Without "all the time", "while using" is another state than "never". */
    fun key(who: String, s: PlacesState): String = who + ":" + (if (!s.fine) "off" else if (!s.background) "foreground" else "always") + ":" + s.notifications

    fun shows(key: String, hidden: Hidden?, now: Long): Boolean = !(hidden != null && hidden.key == key && now - hidden.at < SNOOZE_MS)
}

/** What was hidden, kept on this phone. Reads and writes a file: off the main thread. */
internal class PlaceBarStore(context: Context) {
    private val prefs by lazy { context.applicationContext.getSharedPreferences("tick-place-bar", Context.MODE_PRIVATE) }

    fun read(): PlaceBarRules.Hidden? = prefs.getString("key", null)?.let { PlaceBarRules.Hidden(it, prefs.getLong("at", 0)) }

    fun hide(hidden: PlaceBarRules.Hidden) = prefs.edit().putString("key", hidden.key).putLong("at", hidden.at).apply()
}

/** Reads the permissions of the phone; a test puts its own answer here. */
internal object PlaceBarPhone {
    val real: (Context) -> PlacesState = LegacyLocation::permissions

    @Volatile var read: (Context) -> PlacesState = real
}

/**
 * What [PlaceBar] says, looked up from the moment its list is opened (`ListPart.known`), so the bar stands there in the
 * first frame with the tasks. One for each list that is open. It looks again every time Tick comes back on the screen,
 * so the bar is gone after the phone's settings were changed.
 */
internal class PlaceBarLook {
    /** What is missing, with the key it is hidden under; null: nothing to say. */
    var shown by mutableStateOf<Pair<PlaceTrouble, String>?>(null)
    private var looked by mutableStateOf(false)

    /** Are places used? Only asked while something is missing. */
    var used by mutableStateOf<Boolean?>(null)
        private set

    /** On Today, where it leaves the word to the line about the reminders. */
    val comes = ComesAnew()

    @Composable
    fun known(): Boolean {
        val context = LocalContext.current
        val repo = LocalRepository.current
        val clock = LocalClock.current
        val work = LocalWorkDispatcher.current
        val scope = rememberCoroutineScope()
        // Whoever logs in next on this phone hears of it anew.
        val who = (repo.account.value as? AccountState.LoggedIn)?.let { it.base + "|" + it.userId }.orEmpty()
        LifecycleResumeEffect(who) {
            fun read() = PlaceBarPhone.read(context) to PlaceBarStore(context).read()
            fun saw(state: PlacesState, hidden: PlaceBarRules.Hidden?) {
                val key = PlaceBarRules.key(who, state)
                shown = PlaceBarRules.trouble(state)?.takeIf { PlaceBarRules.shows(key, hidden, clock()) }?.let { it to key }
                looked = true
            }
            // Back on the screen it is known before the first picture, as the rest of the permissions (`WatchRights`): by
            // now what is read here is in memory.
            val job = if (looked) null else scope.launch { withContext(work) { read() }.let { (state, hidden) -> saw(state, hidden) } }
            if (job == null) read().let { (state, hidden) -> saw(state, hidden) }
            onPauseOrDispose { job?.cancel() }
        }
        if (shown == null) return looked
        used = rememberPlacesInUse()
        return looked && used != null
    }
}

/**
 * The bar on top of a list while place alerts do not work on this phone (`startLocationBar` in public/androidapp.js):
 * what is missing, "Fix", which opens Settings at place alerts, and "Hide". On Today there is one warning at a time: while
 * the line about the reminders stands there the bar does not, and it only comes in its place when somebody looks anew.
 */
@Composable
internal fun PlaceBar(look: PlaceBarLook, view: String) {
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val clock = LocalClock.current
    val work = LocalWorkDispatcher.current
    val scope = rememberCoroutineScope()
    val watch = LocalRights.current
    val who = lineOwner()
    val today = view == TaskView.Today.arg
    val (all, key) = look.shown ?: (null to "")
    val trouble = if (all != null && today && "reminders" in watch?.enabled.orEmpty()) PlaceBarRules.onToday(all) else all
    val wanted = trouble != null && (look.used ?: watch?.placesInUse) == true
    // Asked before anything returns: also that there was nothing to say in the first picture counts.
    val stands = if (today && watch != null) look.comes.shows(watch.opening, wanted) { !watch.lineWanted(who) } else wanted
    if (!stands || trouble == null) return
    PlaceBarContent(
        trouble,
        phone = remember { LegacyLocation.deviceName(Build.MANUFACTURER, Build.MODEL) },
        onFix = { nav.open(Dest.SETTINGS, PlacesFeature.SETTINGS) },
        onHide = {
            look.shown = null
            val hidden = PlaceBarRules.Hidden(key, clock())
            scope.launch(work) { PlaceBarStore(context).hide(hidden) }
        },
    )
}

/** The bar without its wiring (`.locbar` in public/style.css). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlaceBarContent(trouble: PlaceTrouble, phone: String, onFix: () -> Unit, onHide: () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val shape = TickTheme.shapes.control
    val end = LocalLayoutDirection.current == LayoutDirection.Rtl
    val title = stringResource(R.string.locbar_title, phone)
    val why = stringResource(trouble.why)
    BarRow(
        minText = 220.dp,
        gap = 8.dp,
        air = BarButtonSize.Small.air,
        modifier = Modifier
            .padding(horizontal = sp.pad)
            .padding(top = sp.tight, bottom = sp.pad)
            .clip(shape)
            .background(colors.card)
            // The thick edge at the start.
            .drawBehind { drawRect(colors.bell, topLeft = Offset(if (end) size.width - 4.dp.toPx() else 0f, 0f), size = Size(4.dp.toPx(), size.height)) }
            .border(1.dp, colors.bell, shape)
            .padding(start = 16.dp, end = sp.block, top = 10.dp, bottom = 10.dp),
        text = {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = colors.bell, fontWeight = FontWeight.Bold)) { append(title) }
                    append(" ")
                    append(why)
                },
                style = TickTheme.type.label,
                color = colors.text,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        },
    ) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
            BarButton(stringResource(R.string.locbar_fix), BarButtonSize.Small, primary = true, onClick = onFix)
            BarButton(stringResource(R.string.locbar_hide), BarButtonSize.Small, onClick = onHide)
        }
    }
}
