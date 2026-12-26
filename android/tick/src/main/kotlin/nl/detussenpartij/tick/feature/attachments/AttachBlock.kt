package nl.detussenpartij.tick.feature.attachments

import android.content.ActivityNotFoundException
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ReportThing
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickDialogInScreen
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.design.largeText
import nl.detussenpartij.tick.core.model.Task
import nl.detussenpartij.tick.core.sharing.ReportRules
import nl.detussenpartij.tick.core.sharing.ReportTarget
import nl.detussenpartij.tick.core.sync.SyncState
import nl.detussenpartij.tick.core.taskedit.EditIcons
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.LocalTimelineScope
import nl.detussenpartij.tick.core.taskedit.RowAction
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.TimelineScope
import nl.detussenpartij.tick.reportsOn

/** The line of the feature: in the composer a sentence with what was picked, in the detail panel the block Attachments. */
@Composable
internal fun AttachLine() {
    val scope = LocalTimelineScope.current
    val task = scope.task
    if (task == null) ComposerLine(scope) else PanelBlock(task, scope.readOnly)
}

/**
 * The line in the composer (the step `file` of public/composer.js): "Photo or file", then the names of what was
 * picked, with Clear. The picks wait in the draft; the feature sends them once the server has the task
 * (`AfterCreate`).
 */
@Composable
private fun ComposerLine(scope: TimelineScope) {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val hub = remember(repo) { AttachHub.of(context, repo) }
    val edit = LocalEditScope.current
    val field = scope.fields[Pick.FIELD]
    val picks = remember(field) { Pick.list(field) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    val now by rememberUpdatedState(picks)
    // What is picked is in the draft at once, so it goes with this task however soon that is saved. Its name is only
    // for this line: the system is asked for it off the main thread, and the upload asks it again.
    val pickers = rememberPickers(task = null) { _, added -> scope.put(Pick.FIELD, Pick.json(now + added)) }
    val names = remember { mutableStateMapOf<String, String>() }
    LaunchedEffect(picks) {
        for (pick in picks) if (pick.name == null && pick.uri !in names) names[pick.uri] = hub.reader.name(pick)
    }
    // After the app was stopped the system has taken back what it lent: what can no longer be read goes, quietly.
    LaunchedEffect(Unit) {
        val gone = picks.filterNot { hub.reader.readable(it) }
        if (gone.isNotEmpty()) scope.put(Pick.FIELD, Pick.json(now - gone.toSet()))
    }
    val clear = stringResource(R.string.detail_clear)
    TimelineRow(
        icon = EditIcons.Clip,
        tint = StepColors.attachment,
        lead = if (picks.isEmpty()) stringResource(R.string.add_attach) else "",
        value = picks.joinToString(", ") { it.name ?: names[it.uri] ?: "…" }.takeIf { picks.isNotEmpty() },
        onClick = { choosing = true },
        actions = if (picks.isEmpty()) emptyList() else listOf(
            RowAction(clear) {
                // The only copy of a photo that was taken here: thrown away because the person says so.
                edit.launch { picks.forEach { hub.kept.forget(it) } }
                scope.put(Pick.FIELD, null)
            },
        ),
    )
    if (choosing) TimelineOverlay { AttachChooser(pickers) { choosing = false } }
}

/**
 * The block Attachments of the detail panel (`fillAttachmentsBox`): the heading, the pictures as thumbnails, the
 * other files as lines with their size, what is being uploaded with a bar, and "Add photo or file". A completed task
 * shows its attachments and nothing to change; one without attachments then shows no block at all.
 */
@Composable
private fun PanelBlock(task: Task, readOnly: Boolean) {
    val context = LocalContext.current
    val repo = LocalRepository.current
    val edit = LocalEditScope.current
    val hub = remember(repo) { AttachHub.of(context, repo) }
    val all = remember(task.raw) { Attachment.of(task) }
    val list = remember(all) { AttachList.of(all) }
    val uploading by hub.uploads.state.collectAsState()
    val busy = uploading[task.id].orEmpty()
    // Photos that were taken for this task and are not sent: they are nowhere but here.
    val photos by hub.kept.state.collectAsState()
    LaunchedEffect(hub, task.id) { repo.sessions.work { hub.kept.look(it) } }
    val kept = photos.filter { p -> p.task == task.id && busy.none { it.photo == p.key } }
    if (readOnly && list.empty && busy.isEmpty() && kept.isEmpty()) return
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())
    val offline = sync.offline

    var choosing by rememberSaveable(task.id) { mutableStateOf(false) }
    var asking by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var viewing by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var viewIndex by rememberSaveable(task.id) { mutableIntStateOf(0) }
    var saving by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var dropping by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    var opening by remember(task.id) { mutableStateOf<String?>(null) }
    // What someone else added to a shared task can be reported, on a Tick that has reporting (`reportableAttachment`).
    var reporting by rememberSaveable(task.id) { mutableStateOf<String?>(null) }
    val reportable = reportable(task, all)
    val onReport: (Attachment) -> (() -> Unit)? = { a -> if (a.id in reportable) ({ reporting = a.id }) else null }

    val pickers = rememberPickers(task.id) { target, picks -> edit.launch { hub.uploads.add(target ?: task.id, picks) } }
    // Download: the system asks where to put the copy; no permission for storage.
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { target ->
        val a = all.firstOrNull { it.id == saving }
        saving = null
        if (target != null && a != null) {
            edit.launch {
                val (file, res) = hub.images.file(a)
                val done = file != null && withContext(AttachWork.io) {
                    try {
                        context.contentResolver.openOutputStream(target)?.use { out -> file.inputStream().use { it.copyTo(out) } } != null
                    } catch (_: Exception) {
                        false
                    }
                }
                context.say(if (done) Say(R.string.nat_att_saved, listOf(a.name)) else Say(R.string.nat_att_fetch_failed, listOf(a.name, AttachText.reason(res) ?: Say(R.string.nat_att_unreadable))))
            }
        }
    }
    // Only online, and said before the question (`removeAttachment`). What the phone knows of the connection is read
    // when the tap comes (`sync` is state), not when this was drawn.
    val remove: (Attachment) -> Unit = { a -> if (sync.offline) context.say(Say(R.string.att_offline)) else asking = a.id }
    val open: (Attachment) -> Unit = { a ->
        if (opening == null) {
            opening = a.id
            edit.launch {
                try {
                    val (file, res) = hub.images.file(a)
                    when {
                        file == null -> context.say(Say(R.string.nat_att_fetch_failed, listOf(a.name, AttachText.reason(res) ?: Say(R.string.nat_att_unreadable))))
                        !AttachOpen.open(context, file, a) -> context.say(Say(R.string.nat_att_no_app))
                    }
                } finally {
                    opening = null
                }
            }
        }
    }

    AttachHeading(stringResource(R.string.att_title))
    if (list.images.isNotEmpty()) {
        AttachCard(first = true) {
            ThumbGrid(hub, list.images, readOnly, onOpen = { i ->
                viewIndex = i
                viewing = list.images[i].id
            }, onDelete = remove, onReport = onReport)
        }
    }
    if (list.files.isNotEmpty()) {
        AttachCard(first = list.images.isEmpty()) {
            list.files.forEachIndexed { i, a ->
                if (i > 0) Box(Modifier.fillMaxWidth().padding(start = 46.dp).height(1.dp).background(TickTheme.colors.line))
                key(a.id) { FileRow(a, readOnly, loading = opening == a.id, onOpen = { open(a) }, onDelete = { remove(a) }, onReport = onReport(a)) }
            }
        }
    }
    if (busy.isNotEmpty()) {
        AttachCard(first = list.empty) { for (u in busy) BusyRow(u) }
    }
    if (kept.isNotEmpty()) {
        AttachCard(first = list.empty && busy.isEmpty()) {
            for (p in kept) key(p.key) { KeptRow(hub, p, onRetry = { edit.launch { hub.uploads.add(task.id, listOf(p.pick)) } }, onDelete = { dropping = p.key }) }
        }
    }
    if (!readOnly) {
        AttachCard(first = list.empty && busy.isEmpty() && kept.isEmpty()) {
            AddRow(offline) { if (sync.offline) context.say(Say(R.string.att_offline)) else choosing = true }
        }
    }

    if (choosing) TimelineOverlay { AttachChooser(pickers) { choosing = false } }
    val shown = viewing
    if (shown != null) {
        val index = ViewerRules.place(list.images.map { it.id }, shown, viewIndex)
        if (index < 0) {
            // The last photo was deleted: the view closes.
            LaunchedEffect(Unit) { viewing = null }
        } else {
            val current = list.images[index]
            // The photo that was shown is gone and another took its place: from now on that is the one that is shown, so
            // a photo that is added or deleted elsewhere does not put yet another one there.
            LaunchedEffect(current.id, index) {
                viewing = current.id
                viewIndex = index
            }
            TimelineOverlay {
                AttachViewer(
                    hub = hub,
                    images = list.images,
                    index = index,
                    readOnly = readOnly,
                    onShow = { i ->
                        viewIndex = i
                        viewing = list.images[i].id
                    },
                    onClose = { viewing = null },
                    onDownload = {
                        saving = current.id
                        try {
                            saver.launch(current.name)
                        } catch (_: ActivityNotFoundException) {
                            saving = null
                            context.say(Say(R.string.nat_att_no_app))
                        }
                    },
                    onDelete = { remove(current) },
                )
            }
        }
    }
    val reported = all.firstOrNull { it.id == reporting }
    if (reported != null) {
        TimelineOverlay {
            // The task knows who added it only by an id: "this person", as in the web app.
            ReportThing(ReportTarget.attachment(reported.id), reported.name, name = null, onDismiss = { reporting = null }, onDone = { reporting = null })
        }
    }
    val dropped = kept.firstOrNull { it.key == dropping }
    if (dropped != null) {
        TimelineOverlay {
            ConfirmRemove(dropped.name, onCancel = { dropping = null }) {
                dropping = null
                edit.launch {
                    hub.kept.forget(dropped.pick)
                    repo.sessions.work { hub.kept.look(it) }
                }
            }
        }
    }
    val doomed = all.firstOrNull { it.id == asking }
    if (doomed != null) {
        TimelineOverlay {
            ConfirmRemove(doomed.name, onCancel = { asking = null }) {
                asking = null
                edit.launch {
                    try {
                        val reason = AttachText.reason(repo.attachments.delete(task.id, doomed.id))
                        if (reason == null) hub.images.forget(doomed) else context.say(if (reason is Say) reason else Say(R.string.store_change_refused, listOf(reason)))
                    } finally {
                        repo.attachments.refresh()
                    }
                }
            }
        }
    }
}

/** The ids of the attachments of [task] that can be reported ([ReportRules.attachment]); none on a Tick without reporting. */
@Composable
private fun reportable(task: Task, all: List<Attachment>): Set<String> {
    if (all.isEmpty() || !reportsOn()) return emptySet()
    val repo = LocalRepository.current
    val account by repo.account.collectAsStateWithLifecycle()
    val lists by repo.lists.collectAsStateWithLifecycle(emptyList())
    val above by produceState<Task?>(null, task.parentId, lists) { value = task.parentId?.let { repo.task(it) } }
    val top = if (task.parentId == null) task else above
    val me = (account as? AccountState.LoggedIn)?.userId
    return remember(top, all, me, lists) {
        val shared = lists.filter { it.shared }.map { it.name }
        all.filter { ReportRules.attachment(top, it.userId, me, shared) }.map { it.id }.toSet()
    }
}

/** "Delete attachment": asks first, because there is no trash for attachments (`removeAttachment`). */
@Composable
internal fun ConfirmRemove(name: String, onCancel: () -> Unit, onDelete: () -> Unit) {
    TickDialogInScreen(onDismiss = onCancel, title = stringResource(R.string.att_delete_title), text = stringResource(R.string.att_delete_confirm, name)) {
        DialogButton(stringResource(R.string.detail_delete), kind = ButtonKind.Danger, onClick = onDelete)
        DialogButton(stringResource(R.string.dialog_cancel), kind = ButtonKind.Ghost, onClick = onCancel)
    }
}

/** "ATTACHMENTS": small capitals above the cards, as the headings of the notes and the subtasks (`.dsect > h3`). */
@Composable
private fun AttachHeading(text: String) {
    Text(
        text.uppercase(),
        style = TickTheme.type.small.copy(letterSpacing = 0.9.sp),
        color = TickTheme.colors.muted,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(start = 26.dp, end = 26.dp, top = 18.dp).semantics { heading() },
    )
}

/** A card of the block (`#detail .dfiles > ul`): the look of the panel's own cards; the cards of the block stand 8 dp apart. */
@Composable
private fun AttachCard(first: Boolean, content: @Composable ColumnScope.() -> Unit) {
    val colors = TickTheme.colors
    val shape = TickTheme.shapes.sheet
    Column(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = if (first) 12.dp else 8.dp).clip(shape).background(colors.card).border(1.dp, colors.line, shape),
        content = content,
    )
}

/** The pictures as a grid of squares of at least 88 dp, 6 dp apart (`.att-grid`). */
@Composable
private fun ThumbGrid(hub: AttachHub, images: List<Attachment>, readOnly: Boolean, onOpen: (Int) -> Unit, onDelete: (Attachment) -> Unit, onReport: (Attachment) -> (() -> Unit)?) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(10.dp)) {
        val columns = ((maxWidth + 6.dp) / (88.dp + 6.dp)).toInt().coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((r, row) in images.chunked(columns).withIndex()) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((c, a) in row.withIndex()) key(a.id) {
                        Thumb(hub, a, readOnly, Modifier.weight(1f), onOpen = { onOpen(r * columns + c) }, onDelete = { onDelete(a) }, onReport = onReport(a))
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/** One thumbnail (`.att-thumb`): 88 dp high, the picture cut to fill it; grey until it is there, so nothing jumps. */
@Composable
private fun Thumb(hub: AttachHub, a: Attachment, readOnly: Boolean, modifier: Modifier, onOpen: () -> Unit, onDelete: () -> Unit, onReport: (() -> Unit)?) {
    val colors = TickTheme.colors
    val shape = RoundedCornerShape(8.dp)
    val side = with(LocalDensity.current) { 132.dp.roundToPx() }
    val picture = picture(hub, a, side)
    val says = stringResource(R.string.nat_att_open_named, a.name)
    Box(modifier.height(88.dp)) {
        Box(
            Modifier.fillMaxSize().clip(shape).background(colors.line).border(1.dp, colors.line, shape)
                .clickable(role = Role.Button, onClick = onOpen).semantics { contentDescription = says },
            contentAlignment = Alignment.Center,
        ) {
            when (picture) {
                is Picture.Ready -> Image(picture.bitmap.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                is Picture.Failed -> Icon(AttachIcons.Image, contentDescription = null, tint = colors.muted, modifier = Modifier.size(22.dp))
                Picture.Loading -> Unit
            }
        }
        if (!readOnly) ThumbButton(TickIcons.Close, stringResource(R.string.att_delete_named, a.name), Modifier.align(Alignment.TopEnd), onDelete)
        // Not next to the cross, as on the web: two places to tap of 48 dp do not fit side by side on the smallest picture.
        if (onReport != null) ThumbButton(TickIcons.Flag, stringResource(R.string.report_attachment_named, a.name), Modifier.align(Alignment.BottomStart), onReport)
    }
}

/** A round button on a picture. The one of the web app is 32 px; the place to tap is 48 dp. */
@Composable
private fun ThumbButton(icon: ImageVector, says: String, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(28.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = Color.White, modifier = Modifier.size(14.dp))
        }
    }
}

/**
 * The picture of [a] for a place of [side] pixels: there at once when it was read before, else when it has been
 * fetched. Never the picture of another attachment: each has a state of its own (`produceState` keeps what it had when
 * only its keys change).
 */
@Composable
internal fun picture(hub: AttachHub, a: Attachment, side: Int, fit: Boolean = false): Picture = key(hub, a.id, side) {
    val state = produceState(initialValue = hub.images.ready(a, side)?.let { Picture.Ready(it) } ?: Picture.Loading, hub, a.id, side) {
        if (value !is Picture.Ready) value = hub.images.picture(a, side, fit)
    }
    state.value
}

/** Another file (`.att-files li`): its name, which opens it, its size, a flag that reports it, and a cross that deletes it. */
@Composable
private fun FileRow(a: Attachment, readOnly: Boolean, loading: Boolean, onOpen: () -> Unit, onDelete: () -> Unit, onReport: (() -> Unit)?) {
    val colors = TickTheme.colors
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val size = context.text(Sizes.of(a.size, locale))
    val says = stringResource(if (loading) R.string.nat_att_loading else R.string.nat_att_open_named, a.name)
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).padding(start = 14.dp).clearAndSetSemantics { contentDescription = "$says, $size" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EditIcons.File, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
            Text(
                a.name,
                style = TickTheme.type.row,
                color = colors.text,
                maxLines = if (largeText()) 4 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 14.dp, top = 6.dp, bottom = 6.dp).alpha(if (loading) 0.5f else 1f),
            )
            Text(size, style = TickTheme.type.meta, color = colors.muted, maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = if (readOnly && onReport == null) 14.dp else 0.dp))
        }
        if (onReport != null) FileButton(TickIcons.Flag, stringResource(R.string.report_attachment_named, a.name), 16.dp, onReport)
        if (!readOnly) FileButton(TickIcons.Close, stringResource(R.string.att_delete_named, a.name), 14.dp, onDelete)
    }
}

/** A button at the end of the line of a file. */
@Composable
private fun FileButton(icon: ImageVector, says: String, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick).semantics { contentDescription = says },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.size(size))
    }
}

/** A file on its way (`.att-busy li`): "Uploading …" and a bar. */
@Composable
private fun BusyRow(upload: Upload) {
    val colors = TickTheme.colors
    val says = stringResource(R.string.att_uploading, upload.name)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp).clearAndSetSemantics {
            contentDescription = says
            progressBarRangeInfo = ProgressBarRangeInfo(upload.progress, 0f..1f)
        },
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(says, style = TickTheme.type.meta, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(colors.accent.copy(alpha = 0.22f))) {
            Box(Modifier.fillMaxWidth(upload.progress.coerceIn(0f, 1f)).height(4.dp).background(colors.accent))
        }
    }
}

/**
 * A photo that was taken for the task and did not reach the server: the photo itself, that it was not sent, and what can
 * be done: try again, or delete it (the web app has no such thing; there the browser keeps the file that was picked).
 */
@Composable
private fun KeptRow(hub: AttachHub, photo: KeptPhoto, onRetry: () -> Unit, onDelete: () -> Unit) {
    val colors = TickTheme.colors
    val side = with(LocalDensity.current) { 48.dp.roundToPx() }
    val picture by produceState<ImageBitmap?>(null, hub, photo.key) { value = hub.images.small(photo.file, side)?.asImageBitmap() }
    val again = stringResource(R.string.nat_att_retry)
    val says = stringResource(R.string.nat_att_retry_named, photo.name)
    Column(Modifier.fillMaxWidth().padding(start = 14.dp, top = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(colors.line)) {
                picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(stringResource(R.string.nat_att_not_sent), style = TickTheme.type.row, color = colors.danger)
                Text(photo.name, style = TickTheme.type.meta, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            FileButton(TickIcons.Close, stringResource(R.string.att_delete_named, photo.name), 14.dp, onDelete)
        }
        Box(
            Modifier.heightIn(min = 48.dp).clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onRetry).semantics { contentDescription = says }.padding(end = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(again, style = TickTheme.type.label, color = colors.link, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** "Add photo or file" (`.att-add .secbtn`): a quiet row as wide as its card. Without a connection it is faint, and a tap says why. */
@Composable
private fun AddRow(offline: Boolean, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 50.dp).padding(start = 16.dp, end = 14.dp).alpha(if (offline) 0.5f else 1f),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(EditIcons.Clip, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.att_add), style = TickTheme.type.row, color = colors.muted, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp))
    }
}
