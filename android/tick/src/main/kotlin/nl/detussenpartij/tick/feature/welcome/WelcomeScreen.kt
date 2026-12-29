package nl.detussenpartij.tick.feature.welcome

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.BuildConfig
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.checkTexts
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.RowCard
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.rememberPhoneAsk

/**
 * What the screen shows.
 *
 * @property step the thing to allow now, or null: the walk is over.
 * @property number which step this is, from 1.
 * @property total how many steps the walk has.
 */
internal data class WelcomeView(val step: PhoneCheck?, val number: Int, val total: Int)

/** The walk, wired to the phone: see [WelcomeFeature]. */
@Composable
internal fun WelcomeScreen() {
    val context = LocalContext.current.applicationContext
    val activity = LocalActivity.current
    val nav = LocalNavigator.current
    val account by LocalRepository.current.account.collectAsStateWithLifecycle()
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty().map { it.id }.toSet()
    val ask = rememberPhoneAsk(enabled)
    // The steps are those of the moment the walk began: one that is allowed on the way is passed over, none is added.
    val steps = rememberSaveable { Welcome.steps(enabled, BuildConfig.PLAY_STORE, ask.facts).map { it.name } }.map(PhoneCheck::valueOf)
    var from by rememberSaveable { mutableIntStateOf(0) }
    val at = Welcome.next(steps, from, ask.facts)
    // Which of them really came on the screen: those are counted.
    val shown = rememberSaveable { arrayListOf<Int>() }
    if (at !in shown) shown += at
    val (number, total) = Welcome.count(steps, shown, at, ask.facts)

    // Leaving in any way ("Done", "Skip all", back) ends it for this account; a turn of the phone does not.
    val who = account as? AccountState.LoggedIn
    val store = remember(context) { WelcomeStore(context) }
    val rights = LocalRights.current
    DisposableEffect(who) {
        // What lies under it is seen for the first time now: what was skipped may be said there.
        onDispose {
            rights?.let { it.opening++ }
            if (who != null && activity?.isChangingConfigurations != true) store.done(Welcome.mark(who.base, who.userId))
        }
    }

    WelcomeContent(
        view = WelcomeView(steps.getOrNull(at), number, total),
        onAllow = { steps.getOrNull(at)?.let(ask.go) },
        onSkip = { from = at + 1 },
        onLeave = { nav.back() },
    )
}

/** The screen without its wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun WelcomeContent(view: WelcomeView, onAllow: () -> Unit, onSkip: () -> Unit, onLeave: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val title = stringResource(R.string.nat_welcome_title)
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.bg)
            // Nothing of the app underneath reacts to a tap here.
            .pointerInput(Unit) { detectTapGestures { } }
            .semantics { paneTitle = title },
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = sp.page)
                .padding(top = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(sp.block),
        ) {
            Text(title, style = type.heading, color = colors.text, modifier = Modifier.semantics { heading() })
            val step = view.step
            if (step == null) {
                Text(stringResource(R.string.nat_welcome_end), style = type.body, color = colors.text, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                DialogButton(stringResource(R.string.set_done), onClick = onLeave)
            } else {
                val (name, why) = checkTexts(step)
                Text(stringResource(R.string.nat_welcome_intro), style = type.body, color = colors.text)
                Text(
                    text = stringResource(R.string.nat_welcome_step, view.number.toString(), view.total.toString()),
                    style = type.meta,
                    color = colors.muted,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
                RowCard {
                    Column(Modifier.fillMaxWidth().padding(sp.pad), verticalArrangement = Arrangement.spacedBy(sp.gap)) {
                        Text(stringResource(name), style = type.body, fontWeight = FontWeight.SemiBold, color = colors.text, modifier = Modifier.semantics { heading() })
                        Text(stringResource(why), style = type.body, color = colors.text)
                    }
                }
                DialogButton(stringResource(R.string.nat_phone_perm_allow), onClick = onAllow)
                DialogButton(stringResource(R.string.nat_welcome_skip), kind = ButtonKind.Ghost, onClick = onSkip)
                DialogButton(stringResource(R.string.nat_welcome_later), kind = ButtonKind.Ghost, onClick = onLeave)
            }
        }
    }
}
