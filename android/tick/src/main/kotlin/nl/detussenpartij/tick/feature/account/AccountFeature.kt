package nl.detussenpartij.tick.feature.account

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.feature.Destination
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.sync.SyncHooks

/**
 * Logging in: the screens the app shows while nobody is logged in (the address of the Tick, then email address and
 * password, or a key). Part of every Tick: no switch.
 */
object AccountFeature : Feature {
    init {
        // Whatever way it went, and also when the screen was not there any more: what was typed is not kept.
        SyncHooks.loggedIn += { LoginDraft.secret = "" }
    }

    override val id = "account"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_account) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_account) }
    override val userSwitchable = false

    override fun destinations() = listOf(
        Destination(
            id = Dest.LOGIN,
            label = { stringResource(R.string.login_submit) },
            // The argument is the address the build is fixed on; empty when the user may choose one.
            content = { arg -> LoginScreen(fixedBase = arg.orEmpty(), startBase = BuildAddress.START) },
        ),
    )
}
