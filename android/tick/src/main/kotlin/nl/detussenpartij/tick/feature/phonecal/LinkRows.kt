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
import nl.detussenpartij.tick.nameOf
import nl.detussenpartij.tick.quiet
import nl.detussenpartij.tick.via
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

/** That it is there twice, as sure as that is. */
private fun Context.twice(link: CalendarLink): String = getString(
    when (link.proof) {
        CalendarLink.Proof.CERTAIN -> R.string.nat_phonecal_twice
        CalendarLink.Proof.LIKELY -> R.string.nat_phonecal_twice_likely
        CalendarLink.Proof.NAME -> R.string.nat_phonecal_twice_name
    },
    via(link.via, link.sameDevice),
)

/** There twice, and these are not in the other one: what goes when this phone's one goes. */
private fun Context.onlyHere(link: CalendarLink): String? = when (link.missing) {
    0 -> null
    1 -> getString(R.string.nat_phonecal_only_here_one)
    else -> getString(R.string.nat_phonecal_only_here_many, link.missing.toString())
}

/**
 * One calendar of the phone.
 *
 * - not in Tick through anything else: a switch, as always; with a word beside it when it may be ([maybe]);
 * - in Tick already: a check mark, and through what; a tap explains ([LinkWindow]);
 * - in Tick through something that went silent: a warning with the button to take it over;
 * - from this phone and through something else: a warning that it is there twice, with the button to take this phone's
 *   one away; when the other one went silent its switch, and a tap tells how this phone takes over;
 * - ticked, but in Tick only through something else: its switch, and what is so;
 * - fallen away: the question whether this phone takes it over.
 */
@Composable
internal fun CalendarRow(row: PhoneCalRow, link: CalendarLink?, maybe: Via?, onToggle: (Boolean) -> Unit, onOpen: () -> Unit, onTake: (CalendarLink) -> Unit, onForget: () -> Unit, onLeave: () -> Unit) {
    val context = LocalContext.current
    // Just taken away here, and not compared again yet: not twice any more.
    if (link == null || (link.kind == CalendarLink.Kind.TWICE && !row.checked)) {
        val word = maybe?.takeIf { !row.checked }?.let { stringResource(R.string.nat_phonecal_maybe, context.via(it, sameDevice = true)) }
        return SwitchRow(row.name, row.checked, listOfNotNull(row.account, word).joinToString("\n").ifEmpty { null }, onChange = onToggle)
    }
    val via = context.via(link.via, link.sameDevice)
    if (link.mayLeave) return WarningRow(
        TickIcons.Info, row.name, listOfNotNull(row.account, context.twice(link), context.onlyHere(link)).joinToString("\n"),
        RowButton(stringResource(R.string.nat_phonecal_remove), onClick = onLeave),
    )
    if (link.kind == CalendarLink.Kind.TWICE || (link.kind == CalendarLink.Kind.IN && link.unsent)) {
        return SplitRow(
            row.name, row.account, row.checked, onOpen = onOpen,
            warning = listOfNotNull(context.twice(link).takeIf { !link.unsent }
                ?: if (link.taking) stringResource(R.string.nat_phonecal_take_not_sent) else stringResource(R.string.nat_phonecal_in, via), context.wrong(link)).joinToString("\n"), onChange = onToggle,
        )
    }
    when (link.kind) {
        CalendarLink.Kind.TWICE -> Unit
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
        if (link.unsent && link.taking) stringResource(R.string.nat_phonecal_take_not_sent)
        else if (twice && link.proof != CalendarLink.Proof.CERTAIN) context.twice(link)
        else if (twice) stringResource(R.string.nat_phonecal_twice_text, via)
        else stringResource(R.string.nat_phonecal_in_text, via, link.lastAt?.let { LegacyPhone.whenText(context, it) } ?: "?"),
        context.wrong(link) ?: if (twice) context.onlyHere(link) else context.missing(link),
        link.takeFrom?.takeIf { !twice && link.sameDevice }?.let { stringResource(R.string.nat_phonecal_from, LegacyPhone.whenText(context, it)) },
    ).joinToString("\n\n")
    TickDialog(onClose, stringResource(if (twice && link.proof != CalendarLink.Proof.CERTAIN) R.string.nat_phonecal_twice_ask else if (twice) R.string.nat_phonecal_twice_title else R.string.nat_phonecal_in_title, name), text) {
        if (link.take != null) DialogButton(stringResource(R.string.nat_phonecal_take), kind = if (link.take == Take.TAP) ButtonKind.Primary else ButtonKind.Ghost, onClick = onTake)
        if (twice || link.taking) DialogButton(stringResource(R.string.nat_phonecal_remove), kind = ButtonKind.Ghost) { onToggle(false) }
        else DialogButton(stringResource(R.string.nat_phonecal_also), kind = ButtonKind.Ghost) { onToggle(true) }
        if (onPage != null) DialogButton(stringResource(R.string.nat_linked_cal), kind = ButtonKind.Ghost, onClick = onPage)
        DialogButton(stringResource(R.string.cal_close), kind = if (link.take == Take.TAP) ButtonKind.Ghost else ButtonKind.Primary, onClick = onClose)
    }
}
