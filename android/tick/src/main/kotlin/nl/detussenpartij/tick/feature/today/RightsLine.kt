package nl.detussenpartij.tick.feature.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.HiddenLine
import nl.detussenpartij.tick.LocalRights
import nl.detussenpartij.tick.PhoneCheck
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.accountMark
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.design.mix
import nl.detussenpartij.tick.core.nav.Dest
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.tasklist.TaskView

/**
 * When the line on Today stands there: from the first picture of the list on, or not at all until somebody looks anew
 * (`RightsWatch.opening`), so no task ever moves down under a finger. It may go at any moment. One for each time Today
 * is opened.
 */
internal class RightsLineLook {
    private var decided = -1
    private var may = false

    /** Asked from the moment the list is opened, beside the reading of the tasks (`ListPart.known`). */
    @Composable
    fun known(): Boolean = LocalRights.current?.known != false

    /** Does it stand there, now that it is [wanted] (or not) in this [opening]? Asked every time it is drawn. */
    fun shows(opening: Int, wanted: Boolean): Boolean {
        if (decided != opening) {
            decided = opening
            may = wanted
        } else if (!wanted) {
            may = false
        }
        return may
    }
}

/**
 * The line on Today while the phone keeps reminders from coming, or from coming in time, and there is an open task with a
 * reminder: "Turn on" goes the shortest way (the question of Android, or the right page of the phone's settings; with more
 * than one thing wrong to Tick's Settings, which names them all), and the cross takes it away until something changes
 * ([HiddenLine]). Location and the battery are not said here: for those there is the dot on the gear.
 */
@Composable
internal fun RightsLine(look: RightsLineLook, view: String) {
    if (view != TaskView.Today.arg) return
    val watch = LocalRights.current ?: return
    val context = LocalContext.current
    val nav = LocalNavigator.current
    val who = (LocalRepository.current.account.value as? AccountState.LoggedIn)?.let { accountMark(it.base, it.userId) }.orEmpty()
    val missing = watch.reminders
    val wanted = watch.known && missing.isNotEmpty() && watch.waiting == true && !HiddenLine.hidden(context, who, missing)
    if (!look.shows(watch.opening, wanted)) return
    RightsLineContent(
        none = PhoneCheck.NOTIFICATIONS in missing,
        onTurnOn = { watch.rights.singleOrNull()?.let(watch.go) ?: nav.open(Dest.SETTINGS) },
        onHide = { HiddenLine.hide(context, who, missing) },
    )
}

/** The line without its wiring. [none]: no reminder comes through; false: they may come late. */
@Composable
internal fun RightsLineContent(none: Boolean, onTurnOn: () -> Unit, onHide: () -> Unit) {
    val colors = TickTheme.colors
    val sp = TickTheme.spacing
    val large = largeText()
    Column(
        Modifier
            .fillMaxWidth()
            .padding(start = sp.pad, end = sp.pad, bottom = sp.pad)
            .clip(RoundedCornerShape(12.dp))
            .background(mix(colors.card, colors.bell, if (colors.isDark) 0.2f else 0.13f)),
    ) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(if (none) TickIcons.Bell else Clock, contentDescription = null, tint = colors.bell, modifier = Modifier.size(20.dp))
            Text(
                stringResource(if (none) R.string.nat_need_reminders else R.string.nat_need_exact),
                style = TickTheme.type.label,
                fontWeight = FontWeight.Medium,
                color = colors.text,
                modifier = Modifier.weight(1f).padding(start = 10.dp, end = sp.tight, top = 8.dp, bottom = 8.dp),
            )
            // With large letters the button gets a line of its own, so the text keeps its width.
            if (!large) TurnOn(onTurnOn)
            val hide = stringResource(R.string.locbar_hide)
            Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onHide).semantics { contentDescription = hide },
                contentAlignment = Alignment.Center,
            ) {
                Icon(TickIcons.Close, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
            }
        }
        if (large) TurnOn(onTurnOn, Modifier.padding(start = 34.dp))
    }
}

@Composable
private fun TurnOn(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).widthIn(min = 48.dp).padding(horizontal = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(R.string.geo_wake_button),
            style = TickTheme.type.label,
            fontWeight = FontWeight.Medium,
            color = TickTheme.colors.text,
            textDecoration = TextDecoration.Underline,
        )
    }
}

/** `clock` of public/icons.js, drawn as the others of TickIcons; only this line has it. */
private val Clock: ImageVector by lazy {
    ImageVector.Builder(name = "clock", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        .addPath(
            pathData = addPathNodes("M12 21a9 9 0 1 0 0-18 9 9 0 0 0 0 18zM12 7v5l3 2"),
            stroke = SolidColor(Color.Black), // replaced by the tint of Icon()
            strokeLineWidth = 1.8f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        )
        .build()
}
