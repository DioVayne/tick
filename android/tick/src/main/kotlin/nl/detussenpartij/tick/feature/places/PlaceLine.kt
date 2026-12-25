package nl.detussenpartij.tick.feature.places

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import nl.detussenpartij.tick.LegacyLocation
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.conditions.CondRules
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.feature.TimelineLine
import nl.detussenpartij.tick.core.feature.TimelineOrder
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.TaskPlace
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RowAction
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow

/**
 * The line "Remind me at a place" of the composer and the detail panel, as the place step of public/composer.js and
 * `drawRail` in public/detail.js: "When I arrive at Station · 500 m", a tap opens the chooser ([PlaceChooser]),
 * Clear takes the place away, and a place that has notified offers "Notify again".
 */
internal val PlaceTimelineLine = TimelineLine(
    id = CondRules.PLACE,
    order = TimelineOrder.PLACE,
    icon = TickIcons.Place,
    label = { stringResource(R.string.add_place) },
    content = { PlaceLine() },
)

@Composable
private fun PlaceLine() {
    val scope = LocalTimelineScope.current
    val context = LocalContext.current
    val task = scope.task
    val place: TaskPlace? =
        if (task != null) remember(task.raw) { PlaceRules.of(task) } else remember(scope.fields) { PlaceRules.of(scope.fields["location"] as? JsonObject) }
    // A completed task without a place has no line (`done && !loc ? null`).
    if (place == null && scope.readOnly) return

    var choosing by rememberSaveable { mutableStateOf(false) }
    // "Will notify again", for a moment after the button (`flash` in detail.js).
    var rearmed by remember(task?.id) { mutableStateOf(false) }
    if (rearmed) LaunchedEffect(Unit) {
        delay(REARMED_MS)
        rearmed = false
    }
    // A place needs the phone's permissions to notify: asked the moment a place is chosen, explained first.
    val ask = rememberPlacesAsk(settings = false)

    val texts = PlaceTexts.remember()
    val notified = task?.locationNotified == true && place != null
    TimelineRow(
        icon = TickIcons.Place,
        tint = StepColors.place,
        lead = when {
            place == null -> stringResource(R.string.add_place)
            place.exit -> stringResource(R.string.add_leave)
            else -> stringResource(R.string.add_arrive)
        },
        // The panel names every place and says how many; the composer is short ("Station +2").
        value = place?.let { if (task != null) PlaceRules.names(it) else texts.short(it) },
        note = place?.takeIf { task != null }?.let { if (it.spots.size > 1) texts.count(it.spots.size) else texts.radius(it.first.radius) },
        onClick = { choosing = true }.takeIf { !scope.readOnly },
        onClickLabel = stringResource(R.string.map_choose_place),
        actions = if (place == null || scope.readOnly) emptyList() else listOf(
            RowAction(stringResource(R.string.detail_clear), stringResource(R.string.detail_remove_location)) { scope.put("location", null) },
        ),
        body = if (!notified && !rearmed) null else ({
            NotifiedLine(
                text = stringResource(if (rearmed) R.string.detail_rearmed else R.string.detail_already_notified),
                button = stringResource(R.string.detail_rearm_location).takeIf { !rearmed && !scope.readOnly },
                onClick = {
                    scope.put("location_notified", JsonPrimitive(false))
                    rearmed = true
                },
            )
        }),
        chain = CondRules.PLACE,
    )

    if (choosing) {
        TimelineOverlay {
            PlaceChooser(
                current = place,
                taskId = task?.id,
                onUse = { chosen ->
                    choosing = false
                    if (chosen != null) {
                        scope.put("location", PlaceRules.toJson(chosen))
                        if (!LegacyLocation.permissions(context).complete) ask.start()
                    }
                },
                onDismiss = { choosing = false },
            )
        }
    }
}

private const val REARMED_MS = 2000L

/** How far the words of a line in the panel's card stand from the left edge of what is drawn under it. */
internal val BODY_INDENT = 46.dp

/**
 * What stands under a line whose condition has notified already: "Already notified" and the button "Notify again"
 * (`.step-sub` in the web app).
 */
@Composable
internal fun NotifiedLine(text: String, button: String?, onClick: () -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    // Under the words of its line, not under the icon.
    Row(Modifier.padding(start = BODY_INDENT), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = type.meta, color = colors.muted, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
        if (button != null) {
            Text(" · ", style = type.meta, color = colors.muted)
            Box(
                Modifier.clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(button, style = type.meta, color = colors.link, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
