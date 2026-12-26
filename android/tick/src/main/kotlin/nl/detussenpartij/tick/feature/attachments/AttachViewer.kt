package nl.detussenpartij.tick.feature.attachments

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import kotlin.math.abs
import kotlin.math.max

/**
 * How dark the screen under the photo goes. The web app has 0.92; on a phone the task's own buttons then read through
 * the bar with Download and Delete, so here it is nearly black.
 */
private const val SCRIM = 0.96f

/**
 * A photo large, over the whole screen (`openViewer` in public/attachments.js): previous and next when the task has
 * more photos (going round), its name and size, and Download, Delete and Close under it. Going back closes this view
 * and leaves the task open; a swipe to the side goes to the next or the previous photo.
 *
 * Always dark, like the web app's: a photo reads best on black, in the light and the dark theme alike.
 */
@Composable
internal fun AttachViewer(
    hub: AttachHub,
    images: List<Attachment>,
    index: Int,
    readOnly: Boolean,
    onShow: (Int) -> Unit,
    onClose: () -> Unit,
    onDownload: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onClose)
    val a = images[index]
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val many = images.size > 1
    val step by rememberUpdatedState { by: Int -> onShow(ViewerRules.step(index, by, images.size)) }
    val ink = Color.White
    Column(
        Modifier.fillMaxSize()
            .background(Color.Black.copy(alpha = SCRIM))
            // What lies under the view is not to be tapped or read while it is open.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .semantics { paneTitle = a.name },
    ) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().pointerInput(many) {
                if (!many) return@pointerInput
                var moved = 0f
                detectHorizontalDragGestures(
                    onDragStart = { moved = 0f },
                    onDragEnd = { if (abs(moved) > 48.dp.toPx()) step(if (moved < 0) 1 else -1) },
                ) { _, amount -> moved += amount }
            },
            contentAlignment = Alignment.Center,
        ) {
            val side = with(LocalDensity.current) { max(maxWidth.roundToPx(), maxHeight.roundToPx()) }.coerceIn(256, 2048)
            // A text in the middle stays clear of the buttons at the sides.
            val beside = if (many) 68.dp else 24.dp
            when (val picture = picture(hub, a, side, fit = true)) {
                is Picture.Ready -> Image(
                    picture.bitmap.asImageBitmap(),
                    contentDescription = a.name,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxSize().padding(horizontal = if (many) 4.dp else 0.dp),
                )
                is Picture.Failed -> Text(
                    context.text(Say(R.string.nat_att_fetch_failed, listOf(a.name, picture.reason))),
                    style = TickTheme.type.body,
                    color = ink,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = beside, vertical = 24.dp),
                )
                Picture.Loading -> Text(
                    stringResource(R.string.nat_att_loading, a.name),
                    style = TickTheme.type.meta,
                    color = ink.copy(alpha = 0.7f),
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(horizontal = beside, vertical = 24.dp),
                )
            }
            if (many) {
                RoundButton(AttachIcons.Previous, stringResource(R.string.att_prev), Modifier.align(Alignment.CenterStart)) { step(-1) }
                RoundButton(AttachIcons.Next, stringResource(R.string.att_next), Modifier.align(Alignment.CenterEnd)) { step(1) }
            }
            RoundButton(TickIcons.Close, stringResource(R.string.att_close), Modifier.align(Alignment.TopEnd), onClick = onClose)
        }
        // The bar of the web app (`.att-bar`): what it is, then Download and Delete.
        val size = context.text(Sizes.of(a.size, locale))
        Text(
            "${a.name} · $size",
            style = TickTheme.type.label,
            color = ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 10.dp),
        )
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            // New buttons for another photo: a finger that is down while the photo changes does nothing to the new one.
            key(a.id) {
                Pill(stringResource(R.string.att_download), ink, ink.copy(alpha = 0.4f), Modifier.weight(1f, fill = false), onClick = onDownload)
                if (!readOnly) Pill(stringResource(R.string.detail_delete), Color(0xFFFF8A8A), TickTheme.colors.danger, Modifier.weight(1f, fill = false), onClick = onDelete)
            }
        }
    }
}

// Previous and next: a round button at the side, half see-through over the photo.
@Composable
private fun RoundButton(icon: ImageVector, says: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.padding(4.dp).size(48.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.45f))
            .clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(22.dp))
    }
}

// A button of the bar under the photo (`.att-bar .pill`): a line around a word; the place to tap is 48 dp high.
@Composable
private fun Pill(label: String, ink: Color, line: Color, modifier: Modifier, onClick: () -> Unit) {
    val shape = TickTheme.shapes.pill
    Box(
        modifier.heightIn(min = 48.dp).padding(horizontal = 4.dp).clip(shape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = TickTheme.type.label,
            color = ink,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.border(1.dp, line, shape).padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
