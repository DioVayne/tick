package nl.detussenpartij.tick.feature.calendar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import nl.detussenpartij.tick.LegacyPhone
import nl.detussenpartij.tick.PhoneCalLinks
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.calendar.CalendarNotice
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.RowButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.WarningCard
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.tasklist.LocalClock
import nl.detussenpartij.tick.feature.phonecal.nameOf
import nl.detussenpartij.tick.feature.phonecal.quiet
import nl.detussenpartij.tick.feature.phonecal.via

/** What is wrong with a linked calendar, and what its two buttons do. */
internal class LinkNotice(val notice: CalendarNotice, val onUse: () -> Unit, val onLeave: () -> Unit)

/**
 * What the Calendar has to say about the linked calendars (a calendar that fell away, went silent or grew apart); null:
 * nothing. It looks at what the phone has of the server each time that is fetched, and never asks the server itself;
 * the calendars of the phone are only read when one of them is known to be in Tick through something else.
 *
 * @param on this Tick has calendars, and "Calendars on this phone" is switched on.
 */
@Composable
internal fun rememberLinkNotice(on: Boolean): LinkNotice? {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val clock = LocalClock.current
    val lasting = LocalEditScope.current
    val linked by repo.calendars.linked.collectAsStateWithLifecycle(null)
    var changed by remember { mutableIntStateOf(0) }
    var notice by remember { mutableStateOf<CalendarNotice?>(null) }
    LaunchedEffect(on, linked, changed) {
        notice = if (!on || linked == null) null else PhoneCalLinks.check(context, repo, clock(), onlyKnown = true).notice
    }
    val now = notice ?: return null
    return LinkNotice(
        now,
        onUse = {
            if (now is CalendarNotice.Gone) lasting.launch {
                if (LegacyPhone.togglePhoneCal(context, now.cal, true)) {
                    LegacyPhone.sendPhoneCals(context)
                    repo.calendars.refresh()
                } else {
                    Tell.show(context.applicationContext, context.getString(R.string.nat_phonecal_too_many, LegacyPhone.MAX_PHONE_CALS.toString()))
                }
                changed++
            }
        },
        onLeave = {
            lasting.launch {
                if (now is CalendarNotice.Gone) PhoneCalLinks.forget(context, now.cal) else PhoneCalLinks.hide(context, now.key)
                changed++
            }
        },
    )
}

/** The card on top of the Calendar. [onOpen] opens the settings of the calendars, where it can be solved; null: there are none. */
@Composable
internal fun LinkNoticeCard(of: LinkNotice, modifier: Modifier = Modifier, onOpen: (() -> Unit)?) {
    val context = LocalContext.current
    val leave = RowButton(stringResource(R.string.nat_phonecal_leave), onClick = of.onLeave)
    val text = when (val n = of.notice) {
        is CalendarNotice.Gone -> stringResource(R.string.nat_phonecal_gone, context.nameOf(n.link.name), context.via(n.link.via, n.link.sameDevice))
        is CalendarNotice.Silent -> context.nameOf(n.name) + ": " + context.quiet(n.via, n.days).replaceFirstChar { it.lowercase() }
        is CalendarNotice.Apart ->
            if (n.missing == 1) stringResource(R.string.nat_phonecal_notice_apart_one, context.nameOf(n.name))
            else stringResource(R.string.nat_phonecal_notice_apart_many, n.missing.toString(), context.nameOf(n.name))
    }
    val title = stringResource(R.string.nat_phonecal_notice_title)
    val button = if (of.notice is CalendarNotice.Gone) RowButton(stringResource(R.string.nat_phonecal_use), onClick = of.onUse) else onOpen?.let { RowButton(stringResource(R.string.nat_phonecal_look), onClick = it) }
    WarningCard(TickIcons.Calendar, title, text, button ?: leave, modifier, other = leave.takeIf { button != null })
}
