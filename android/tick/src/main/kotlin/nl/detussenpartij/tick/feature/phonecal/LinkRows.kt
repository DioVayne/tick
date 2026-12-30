package nl.detussenpartij.tick.feature.phonecal

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.LegacyPhone.PhoneCalRow
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.calendar.CalendarLink
import nl.detussenpartij.tick.core.calendar.StaleCalendar
import nl.detussenpartij.tick.core.calendar.Take
import nl.detussenpartij.tick.core.calendar.Via
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.FactRow
import nl.detussenpartij.tick.core.design.RowBox
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.SplitRow
import nl.detussenpartij.tick.core.design.SwitchRow
import nl.detussenpartij.tick.core.design.TickDialog
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.WarningRow

/** Where a calendar comes from, in words: "another Tick app on Pixel 9", "Galaxy Tab", "calendar.google.com (linked by address)". */
internal fun Context.via(via: Via, sameDevice: Boolean): String {
    val device = via.device ?: return getString(R.string.nat_phonecal_via_host, via.host)
    return if (sameDevice) getString(R.string.nat_phonecal_via_app, device) else device
}

/** The name of a calendar; one without a name is "Calendar". */
internal fun Context.nameOf(name: String): String = name.ifEmpty { getString(R.string.nat_phonecal_unnamed) }

/** "Nothing sent for 3 days: new appointments are missing". */
internal fun Context.quiet(via: Via, days: Int): String = getString(if (via.device != null) R.string.nat_phonecal_quiet else R.string.nat_phonecal_quiet_host, days.toString())

/** Everything that is not in order with [link], a line each; null: nothing. */
private fun Context.wrong(link: CalendarLink): String? = listOfNotNull(
    link.silentDays?.let { quiet(link.via, it) },
    getString(R.string.nat_phonecal_since_login).takeIf { link.sinceLogin },
    missing(link).takeIf { link.apart },
    getString(R.string.nat_phonecal_take_failed).takeIf { link.failed },
).joinToString("\n").ifEmpty { null }

private fun Context.missing(link: CalendarLink): String? = when (link.missing) {
    0 -> null
    1 -> getString(R.string.nat_phonecal_missing_one)
    else -> getString(R.string.nat_phonecal_missing_many, link.missing.toString())
}

/**
 * One calendar of the phone.
 *
 * - not in Tick through anything else: a switch, as always;
 * - in Tick already: a check mark, and through what; a tap explains ([LinkWindow]);
 * - in Tick through something that went silent: a warning with the button to take it over;
 * - from this phone and through something else: its switch, with the warning that it is there twice;
 * - fallen away: the question whether this phone takes it over.
 */
@Composable
internal fun CalendarRow(row: PhoneCalRow, link: CalendarLink?, onToggle: (Boolean) -> Unit, onOpen: () -> Unit, onTake: (CalendarLink) -> Unit, onForget: () -> Unit) {
    val context = LocalContext.current
    if (link == null) return SwitchRow(row.name, row.checked, row.account, onChange = onToggle)
    val via = context.via(link.via, link.sameDevice)
    when (link.kind) {
        CalendarLink.Kind.TWICE -> SplitRow(
            row.name, row.account, row.checked, onOpen = onOpen,
            warning = listOfNotNull(stringResource(R.string.nat_phonecal_twice, via), context.wrong(link)).joinToString("\n"), onChange = onToggle,
        )
        CalendarLink.Kind.GONE -> WarningRow(
            TickIcons.Info, row.name, stringResource(R.string.nat_phonecal_gone, row.name, via),
            RowButton(stringResource(R.string.nat_phonecal_use)) { onToggle(true) }, other = RowButton(stringResource(R.string.nat_phonecal_leave), onClick = onForget),
        )
        CalendarLink.Kind.IN -> {
            val state = listOfNotNull(row.account, stringResource(R.string.nat_phonecal_in, via), context.missing(link).takeIf { !link.apart }).joinToString("\n")
            val wrong = context.wrong(link)
            if (link.silentDays != null) WarningRow(
                TickIcons.Info, row.name, listOfNotNull(state, wrong).joinToString("\n"),
                RowButton(stringResource(R.string.nat_phonecal_take)) { onTake(link) },
            ) else LinkedRow(row.name, state, wrong, onOpen)
        }
    }
}

/** A calendar that is in Tick already: its name, through what, and a check mark; an "i" when something is not in order. */
@Composable
private fun LinkedRow(title: String, state: String, warning: String?, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    RowBox(Modifier.clickable(role = Role.Button, onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = type.body, fontWeight = FontWeight.Medium, color = colors.text)
                Text(state, style = type.meta, color = colors.muted)
                if (warning != null) Text(warning, style = type.meta, color = colors.bell)
            }
            // In the middle of where the switches of the other rows stand. The words next to it say the same.
            Icon(
                if (warning == null) TickIcons.Check else TickIcons.Info, contentDescription = null, tint = if (warning == null) colors.link else colors.bell,
                modifier = Modifier.padding(start = 26.dp, end = 14.dp).size(24.dp),
            )
        }
    }
}

/** A calendar in Tick that gets nothing any more and is not (for certain) one of this phone: said, with the way to unlink it. */
@Composable
internal fun StaleRow(stale: StaleCalendar, onPage: (() -> Unit)?) {
    val context = LocalContext.current
    val name = context.nameOf(stale.name)
    val text = stringResource(R.string.nat_phonecal_stale, context.via(stale.via, sameDevice = false), stale.days.toString())
    if (onPage == null) FactRow(name, warning = text)
    else WarningRow(TickIcons.Info, name, text, RowButton(stringResource(R.string.nat_linked_cal), onClick = onPage), filled = false)
}

/**
 * What a tap on a calendar that is in Tick through something else tells.
 *
 * @param toPage it is about the page Linked calendars: what to do there to take the calendar over, in the order in
 *   which nothing is there twice and nothing gets lost.
 * @param onToggle turns the calendar on or off for this phone.
 * @param onPage opens the page; null when there is none.
 */
@Composable
internal fun LinkWindow(link: CalendarLink, toPage: Boolean, onClose: () -> Unit, onToggle: (Boolean) -> Unit, onTake: () -> Unit, onPage: (() -> Unit)?) {
    val context = LocalContext.current
    val name = context.nameOf(link.name)
    val via = context.via(link.via, link.sameDevice)
    val twice = link.kind == CalendarLink.Kind.TWICE
    if (toPage) {
        val text = if (twice) stringResource(R.string.nat_phonecal_page_twice, name, (link.silentDays ?: 0).toString(), via) else stringResource(R.string.nat_phonecal_page_text, name, via)
        return TickDialog(onClose, stringResource(R.string.nat_phonecal_take), text) {
            DialogButton(stringResource(R.string.cal_close), kind = ButtonKind.Ghost, onClick = onClose)
            if (onPage != null) DialogButton(stringResource(R.string.nat_linked_cal), onClick = onPage)
        }
    }
    val text = listOfNotNull(
        if (twice) stringResource(R.string.nat_phonecal_twice_text, via)
        else stringResource(R.string.nat_phonecal_in_text, via, link.lastAt?.let { LegacyPhone.whenText(context, it) } ?: "?"),
        context.wrong(link) ?: context.missing(link),
        link.takeFrom?.takeIf { !twice && link.sameDevice }?.let { stringResource(R.string.nat_phonecal_from, LegacyPhone.whenText(context, it)) },
    ).joinToString("\n\n")
    TickDialog(onClose, stringResource(if (twice) R.string.nat_phonecal_twice_title else R.string.nat_phonecal_in_title, name), text) {
        if (link.take != null) DialogButton(stringResource(R.string.nat_phonecal_take), kind = if (link.take == Take.TAP) ButtonKind.Primary else ButtonKind.Ghost, onClick = onTake)
        if (twice) DialogButton(stringResource(R.string.nat_phonecal_remove), kind = ButtonKind.Ghost) { onToggle(false) }
        else DialogButton(stringResource(R.string.nat_phonecal_also), kind = ButtonKind.Ghost) { onToggle(true) }
        if (onPage != null) DialogButton(stringResource(R.string.nat_linked_cal), kind = ButtonKind.Ghost, onClick = onPage)
        DialogButton(stringResource(R.string.cal_close), kind = if (link.take == Take.TAP) ButtonKind.Ghost else ButtonKind.Primary, onClick = onClose)
    }
}
