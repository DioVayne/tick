package nl.detussenpartij.tick.feature.attachments

import android.content.ActivityNotFoundException
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.PickerFrame
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.tasklist.LocalClock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * The three ways to pick something, each the system's own screen, so the app needs no permission for photos, files
 * or the camera: the photo picker, the file picker, and the camera app (which writes the photo into the app's own
 * folder through the file provider; the manifest does not declare the camera permission, and must not: the camera
 * app could then not be asked this way).
 */
internal class Pickers(val camera: () -> Unit, val photos: () -> Unit, val files: () -> Unit)

/**
 * The [Pickers] of this place on the screen, for the task [task] (null: one that is still being made); [onPicked] gets
 * what was chosen (nothing when the user went back), and for which task. A photo is for the task the camera was opened
 * for, whatever the screen shows by the time it is taken.
 */
@Composable
internal fun rememberPickers(task: String?, onPicked: (String?, List<Pick>) -> Unit): Pickers {
    val context = LocalContext.current
    val clock = LocalClock.current
    val repo = LocalRepository.current
    val hub = remember(repo) { AttachHub.of(context, repo) }
    val kept = hub.kept
    val target by rememberUpdatedState(task)
    val picked by rememberUpdatedState(onPicked)
    // The camera app may take a while, and the system may stop this app meanwhile: the place of the photo is kept.
    var shooting by rememberSaveable { mutableStateOf<String?>(null) }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) picked(target, uris.map { hub.uris.keep(it); Pick(it.toString()) })
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) picked(target, uris.map { hub.uris.keep(it); Pick(it.toString()) })
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { saved ->
        val key = shooting
        shooting = null
        if (key != null) {
            if (saved) kept.arrived(repo.sessions.peek(), key, clock())?.let { picked(it.task, listOf(it.pick)) } else kept.cancelled(key)
        }
    }
    return remember(context, photos, files, camera) {
        Pickers(
            camera = {
                val mark = repo.sessions.peek() ?: return@Pickers
                val key = UUID.randomUUID().toString()
                val file = AttachPaths.camera(AttachPaths.root(context.cacheDir), key)
                file.parentFile?.mkdirs()
                shooting = key
                kept.expect(mark, key, target)
                if (!started(context, R.string.nat_att_no_camera) { camera.launch(AttachOpen.uri(context, file)) }) {
                    shooting = null
                    kept.cancelled(key)
                }
            },
            photos = { started(context, R.string.nat_att_no_app) { photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) } },
            files = { started(context, R.string.nat_att_no_app) { files.launch(arrayOf("*/*")) } },
        )
    }
}

// A phone without an app for it (no camera app, no file picker) says so instead of stopping the app.
private fun started(context: Context, missing: Int, launch: () -> Unit): Boolean = try {
    launch()
    true
} catch (_: ActivityNotFoundException) {
    context.say(Say(missing))
    false
} catch (_: SecurityException) {
    context.say(Say(missing))
    false
}

/** `photo-20300109-111500.jpg`: the name of a new photo, by when it was taken. */
internal fun photoName(now: Long, zone: ZoneId = ZoneId.systemDefault()): String =
    "photo-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(zone).format(Instant.ofEpochMilli(now)) + ".jpg"

/** "Add photo or file": the sheet that asks where from. */
@Composable
internal fun AttachChooser(pickers: Pickers, onDismiss: () -> Unit) {
    val title = stringResource(R.string.att_add)
    PickerFrame(title = title, onDismiss = onDismiss) {
        Text(title, style = TickTheme.type.heading, color = TickTheme.colors.text, modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp).semantics { heading() })
        ChooserRow(AttachIcons.Camera, stringResource(R.string.nat_att_camera)) {
            onDismiss()
            pickers.camera()
        }
        ChooserRow(AttachIcons.Image, stringResource(R.string.nat_att_photos)) {
            onDismiss()
            pickers.photos()
        }
        ChooserRow(EditIcons.File, stringResource(R.string.nat_att_files)) {
            onDismiss()
            pickers.files()
        }
    }
}

@Composable
private fun ChooserRow(icon: ImageVector, label: String, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onClick).heightIn(min = 52.dp).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = colors.muted, modifier = Modifier.size(20.dp))
        Text(label, style = TickTheme.type.row, color = colors.text, modifier = Modifier.padding(start = 14.dp, top = 8.dp, bottom = 8.dp))
    }
}
