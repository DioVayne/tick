package nl.detussenpartij.tick

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickTheme

// What the line of a file has at its end, here and not in the feature `attachments`: the block of what waits for a new
// task (feature `detail`) has it too.

/** "Delete attachment": asks first, because there is no trash for attachments (`removeAttachment`). */
@Composable
internal fun ConfirmRemove(name: String, onCancel: () -> Unit, onDelete: () -> Unit) {
    TickDialogInScreen(onDismiss = onCancel, title = stringResource(R.string.att_delete_title), text = stringResource(R.string.att_delete_confirm, name)) {
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onCancel)
        DialogButton(stringResource(R.string.detail_delete), kind = ButtonKind.Danger, onClick = onDelete)
    }
}

/** A button at the end of the line of a file: a small grey tile (`.pill.mini`), with 48 dp to tap. */
@Composable
internal fun FileButton(icon: ImageVector, says: String, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(32.dp, 30.dp).background(TickTheme.colors.fill, TickTheme.shapes.small), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.size(size))
        }
    }
}
