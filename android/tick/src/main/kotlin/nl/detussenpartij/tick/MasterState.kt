package nl.detussenpartij.tick

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.MasterAccess
import nl.detussenpartij.tick.core.feature.SettingsMaster

/**
 * How the switch of a feature stands ([SettingsMaster]), whatever draws it: the large switch on top of its page, an
 * ordinary row at the end of it, the list of features. Made by [rememberMaster]; all of them read the user's own switch
 * (`UserSwitches`) and the phone, so they can never differ.
 *
 * @property on it works: switched on, and the phone allows what it needs.
 * @property missing it is switched on and does not work: what is still needed, in one line. The switch is then drawn as
 *   off. Null when it works, and when the person switched it off.
 * @property note the line under its name on its own page.
 * @property onChange a tap on it. From on to off at once, or after the question the switch has ([SettingsMaster.offQuestion]). From off to on, and then what the phone must allow is asked.
 *   While something is [missing] a tap asks for it, or opens a window (see [rememberMaster]).
 */
internal class MasterState(val title: String, val on: Boolean, val missing: String?, val note: String?, val onChange: () -> Unit)

/** What the switch of a feature is made of: is it [switched] on by the person, and how the phone stands ([access]). */
private class Stand(val switched: Boolean, val access: MasterAccess?, val set: (Boolean) -> Unit) {
    val missing: String? get() = access?.missing?.takeIf { switched }

    fun turnOn() {
        set(true)
        if (access?.missing != null) access.ask()
    }
}

@Composable
private fun rememberStand(feature: Feature, master: SettingsMaster): Stand? {
    val features = LocalFeatures.current ?: return null
    val enabled by features.enabledFlow.collectAsState()
    return Stand(feature in enabled, master.access?.invoke()) { features.context.user.set(feature.id, it) }
}

/**
 * The state of the switch of [feature]; null when it has none.
 *
 * @param ask what a tap does while something is missing. True, on its own page: ask the phone at once, as the card on
 *   top of that page does. False, in the list of features: open a window that says why, with "Allow" and "Turn off",
 *   because that is where it can also be turned off then.
 */
@Composable
internal fun rememberMaster(feature: Feature, ask: Boolean): MasterState? {
    val master = feature.master ?: return null
    val stand = rememberStand(feature, master) ?: return null
    val access = stand.access
    val missing = stand.missing
    var asking by rememberSaveable { mutableStateOf(false) }
    if (asking && access != null) {
        if (missing == null) asking = false
        else TickDialog(onDismiss = { asking = false }, title = access.title, text = access.why) {
            DialogButton(stringResource(R.string.nat_master_off), kind = ButtonKind.Ghost) {
                asking = false
                stand.set(false)
            }
            DialogButton(stringResource(if (access.opens) R.string.nat_need_open else R.string.nat_phone_perm_allow)) {
                asking = false
                access.allow()
            }
        }
    }
    // Before it goes off, where that costs something ([SettingsMaster.offQuestion]): the same question wherever the switch stands.
    var leaving by rememberSaveable { mutableStateOf(false) }
    val question = master.offQuestion
    if (leaving && question != null) {
        if (!stand.switched) leaving = false
        else TickDialog(onDismiss = { leaving = false }, title = stringResource(question.title), text = stringResource(question.text)) {
            DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost) { leaving = false }
            DialogButton(stringResource(R.string.nat_master_off)) {
                leaving = false
                stand.set(false)
            }
        }
    }
    return MasterState(stringResource(master.title), on = stand.switched && missing == null, missing = missing, note = master.note?.invoke(stand.switched)) {
        when {
            !stand.switched -> stand.turnOn()
            missing != null -> if (ask) access?.ask?.invoke() else asking = true
            question != null -> leaving = true
            else -> stand.set(false)
        }
    }
}
