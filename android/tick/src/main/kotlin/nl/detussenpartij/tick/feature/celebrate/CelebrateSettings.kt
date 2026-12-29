package nl.detussenpartij.tick.feature.celebrate

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.BlockButton
import nl.detussenpartij.tick.BlockText
import nl.detussenpartij.tick.OnlyInBrowser
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.afterSave
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.Segments
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.ServerConfig
import nl.detussenpartij.tick.core.feature.SettingsLine
import nl.detussenpartij.tick.core.settings.AccountSettings
import nl.detussenpartij.tick.core.settings.Celebration
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.settings.SettingsGate
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.gateNote

/*
 * "When you tick off" in Settings (`celebrationRow` in public/settingsview.js): the choice between
 * confetti, critters, the pixel party and nothing, saved on the account, with "Try it".
 */

/**
 * What the block shows.
 *
 * @property kind the choice.
 * @property gate may it be changed now, and if not, why.
 * @property saving a change is on its way.
 */
internal data class CelebrateView(val kind: Celebration, val gate: SettingsGate, val saving: Boolean = false)

/** The block wired to the account's settings: a choice is saved at once and shown, as the web app does. */
@Composable
internal fun CelebrateSettings() {
    val context = LocalContext.current
    val settings = LocalRepository.current.settings
    // The choice that is being saved is shown at once, and the rows rest until the server answered.
    val saving = rememberErrand("celebration")
    val stored by settings.prefs.collectAsStateWithLifecycle(null)
    val gate by settings.gate.collectAsStateWithLifecycle(null)
    val access by settings.access.collectAsStateWithLifecycle(null)
    val config by LocalRepository.current.serverConfig.collectAsStateWithLifecycle(ServerConfig.NONE)
    LaunchedEffect(access, config) { if (access == SettingsAccess.OK && config.flag(AccountSettings.SERVER_FLAG)) settings.load() }
    val prefs = stored ?: return
    val now = gate ?: return
    val shown = saving.about as? Celebration ?: prefs.celebration
    CelebrateContent(
        view = CelebrateView(shown, now, saving = saving.busy),
        onChoose = { kind ->
            saving.run({ settings.setCelebration(kind) }, about = kind) { res, _, _ ->
                Tell.show(context.applicationContext, context.afterSave(res), ok = res is Online.Ok)
                if (res is Online.Ok) Party.tries.tryEmit(kind)
            }
        },
        onTry = { Party.tries.tryEmit(shown) },
    )
}

/** The block without its wiring: drawn from [view] alone, so a test or a screenshot can show every state. */
@Composable
internal fun CelebrateContent(view: CelebrateView, onChoose: (Celebration) -> Unit, onTry: () -> Unit) {
    val setting = stringResource(R.string.set_celebrate)
    val options = listOf(
        Celebration.CONFETTI to stringResource(R.string.set_celebrate_confetti),
        Celebration.ANIMALS to stringResource(R.string.set_celebrate_animals),
        Celebration.PIXEL to stringResource(R.string.set_celebrate_pixel),
        Celebration.OFF to stringResource(R.string.set_celebrate_off),
    )
    val says = options.associate { (_, name) -> name to stringResource(R.string.nat_choice, setting, name) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(TickTheme.spacing.gap)) {
        // A Tick that keeps its settings for the browser: that is said, and there is nothing to choose.
        if (view.gate == SettingsGate.WEB_ONLY) OnlyInBrowser() else {
            Segments(
                options = options,
                selected = view.kind,
                describe = { says[it] ?: it },
                enabled = view.gate == SettingsGate.OPEN && !view.saving,
            ) { kind -> if (kind != view.kind) onChoose(kind) }
            BlockButton(stringResource(R.string.set_celebrate_try), onTry)
            gateNote(view.gate, stringResource(R.string.nat_celebrate_note))?.let { BlockText(it, quiet = true, live = view.gate == SettingsGate.OFFLINE) }
        }
    }
}

/** "Confetti when you tick off", for the start screen of Settings. */
@Composable
internal fun celebrateLine(): SettingsLine {
    val party by LocalRepository.current.celebration.collectAsStateWithLifecycle(null)
    val text = when (party ?: return SettingsLine.Unknown) {
        Celebration.CONFETTI.key -> R.string.nat_now_confetti
        Celebration.ANIMALS.key -> R.string.nat_now_animals
        Celebration.PIXEL.key -> R.string.nat_now_pixel
        Celebration.OFF.key -> R.string.nat_now_no_party
        // A party this version of the app does not know.
        else -> return SettingsLine.Unknown
    }
    return SettingsLine.Says(stringResource(text))
}
