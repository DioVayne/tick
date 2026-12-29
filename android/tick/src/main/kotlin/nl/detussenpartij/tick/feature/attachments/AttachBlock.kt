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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.ConfirmRemove
import nl.detussenpartij.tick.FileButton
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.ReportThing
import nl.detussenpartij.tick.WaitingRows
import nl.detussenpartij.tick.core.account.AccountState
import nl.detussenpartij.tick.core.attachments.Attachment
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.design.CardHeading
import nl.detussenpartij.tick.core.design.PillButton
import nl.detussenpartij.tick.core.design.PillLook
import nl.detussenpartij.tick.core.design.RowButton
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
import nl.detussenpartij.tick.core.taskedit.StepColors
import nl.detussenpartij.tick.core.taskedit.TimelineOverlay
import nl.detussenpartij.tick.core.taskedit.TimelineRow
import nl.detussenpartij.tick.core.taskedit.TimelineScope
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.reportsOn
import nl.detussenpartij.tick.waitingFor

/** The line of the feature: in the composer a sentence with what was picked, in the detail panel the block Attachments. */
@Composable
internal fun AttachLine() {
    val scope = LocalTimelineScope.current
    val task = scope.task
    if (task == null) ComposerLine(scope) else PanelBlock(task, scope.readOnly)
}

/**
 * The line in the composer (the step `file` of public/composer.js): "Photo or file"; with something picked everything
 * there is, each with a cross, and "Add photo or file" ([PickedFiles]): the same as in the panel of a task, where the
 * web app only names the files. The picks wait in the draft; the feature sends them once the server has the task
 * (`AfterCreate`).
 */
@Composable
private fun ComposerLine(scope: TimelineScope) {
    val field = scope.fields[Pick.FIELD]
    val picks = remember(field) { Pick.list(field) }
    val picking = rememberPicking(picks, put = { scope.put(Pick.FIELD, Pick.json(it)) }, over = { TimelineOverlay(it) })
    TimelineRow(
        icon = EditIcons.Clip,
        tint = StepColors.attachment,
        lead = if (picks.isEmpty()) stringResource(R.string.add_attach) else "",
        value = if (picks.isEmpty()) null else stringResource(R.string.att_title),
        note = if (picks.isEmpty()) null else picks.size.toString(),
        onClick = picking::choose,
        body = if (picks.isEmpty()) null else ({ PickedFiles(picking) }),
    )
}

/**
 * The block Attachments of the detail panel (`fillAttachmentsBox`): the heading, the pictures as thumbnails, the
 * other files as lines with their size, what was added here and is not on the server yet ([WaitingRows]), and "Add photo or
 * file". What was picked when the task was made waits with everything else of that moment (`WaitingCard`). A completed task
 * shows its attachments and nothing to change, besides what still waits; one without any of it shows no block at all.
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
    val going = uploading[task.id].orEmpty()
    val work = LocalWorkDispatcher.current
    val waiting by remember(hub, task.id, work) {
        repo.later.flow.map { all -> all.filter { it.task == task.id && it.field == Pick.FIELD }.flatMap { Pick.list(it.value) }.mapTo(HashSet()) { hub.kept.keyFor(task.id, it) } }.flowOn(work)
    }.collectAsStateWithLifecycle<Set<String>?>(null)
    // What does not wait for its turn any more. Photos that were taken for this task: the server did not want them, or an
    // older version of the app kept them. They are nowhere but here. And what was picked and refused.
    val photos by hub.kept.state.collectAsState()
    LaunchedEffect(hub, task.id) { repo.sessions.work { hub.kept.look(it) } }
    val kept = waiting?.let { w -> photos.filter { p -> p.task == task.id && p.key !in w && going.none { it.photo == p.key } } }.orEmpty()
    val added = waitingFor(task, AttachmentsFeature)
    val drop: (KeptPhoto) -> Unit = { p ->
        edit.launch {
            hub.kept.forget(p.pick)
            repo.sessions.work { hub.kept.look(it) }
        }
    }
    if (readOnly && list.empty && kept.isEmpty() && added.isEmpty()) return
    val sync by repo.syncState.collectAsStateWithLifecycle(SyncState())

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

    val pickers = rememberPickers(task.id) { target, picks -> edit.launch { AttachmentsFeature.add(context, repo, target ?: task.id, picks) } }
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
                context.say(if (done) Say(R.string.nat_att_saved, listOf(a.name)) else Say(R.string.nat_att_fetch_failed, listOf(a.name, AttachText.reason(res) ?: Say(R.string.nat_att_unreadable))), ok = done)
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

    CardHeading(stringResource(R.string.att_title))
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
            for (a in list.files) {
                key(a.id) { FileRow(a, readOnly, loading = opening == a.id, onOpen = { open(a) }, onDelete = { remove(a) }, onReport = onReport(a)) }
            }
        }
    }
    if (kept.isNotEmpty()) {
        AttachCard(first = list.empty) {
            kept.forEachIndexed { i, p -> key(p.key) {
                if (i > 0 && p.refused) Box(Modifier.fillMaxWidth().height(1.dp).background(TickTheme.colors.line))
                KeptRow(hub, p, onRetry = { edit.launch { AttachmentsFeature.add(context, repo, task.id, listOf(p.pick)) } }, onDelete = { if (p.refused) drop(p) else dropping = p.key })
            } }
        }
    }
    if (added.isNotEmpty()) AttachCard(first = list.empty && kept.isEmpty()) { WaitingRows(task, added) }
    if (!readOnly) {
        AttachCard(first = list.empty && kept.isEmpty() && added.isEmpty()) {
            AddRow { choosing = true }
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
                drop(dropped)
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
                        hub.notAgain(task.id, doomed)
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

/** The pictures of the task ([SquareGrid]). */
@Composable
private fun ThumbGrid(hub: AttachHub, images: List<Attachment>, readOnly: Boolean, onOpen: (Int) -> Unit, onDelete: (Attachment) -> Unit, onReport: (Attachment) -> (() -> Unit)?) {
    SquareGrid(images, { it.id }, Modifier.padding(10.dp)) { a, place ->
        Thumb(hub, a, readOnly, place, onOpen = { onOpen(images.indexOf(a)) }, onDelete = { onDelete(a) }, onReport = onReport(a))
    }
}

/** A grid of squares of at least 88 dp, 6 dp apart (`.att-grid`), one for each of [items]. */
@Composable
internal fun <T> SquareGrid(items: List<T>, key: (T) -> Any, modifier: Modifier = Modifier, cell: @Composable (T, Modifier) -> Unit) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        // Without a width of its own (a window that is still asking how large everything would like to be): one row.
        val columns = if (constraints.hasBoundedWidth) ((maxWidth + 6.dp) / (88.dp + 6.dp)).toInt().coerceAtLeast(1) else items.size.coerceAtLeast(1)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (row in items.chunked(columns)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (item in row) key(key(item)) { cell(item, Modifier.weight(1f)) }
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
internal fun ThumbButton(icon: ImageVector, says: String, modifier: Modifier, onClick: () -> Unit) {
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
    Row(Modifier.fillMaxWidth().heightIn(min = 50.dp).padding(end = if (readOnly && onReport == null) 0.dp else 3.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clickable(role = Role.Button, onClick = onOpen).padding(start = 11.dp).clearAndSetSemantics { contentDescription = "$says, $size" },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(EditIcons.File, contentDescription = null, tint = colors.text, modifier = Modifier.size(18.dp))
            Text(
                a.name,
                // A link, as on the web (`a.att-name`).
                style = TickTheme.type.body,
                textDecoration = TextDecoration.Underline,
                color = colors.text,
                maxLines = if (largeText()) 4 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp, top = 6.dp, bottom = 6.dp).alpha(if (loading) 0.5f else 1f),
            )
            Text(size, style = TickTheme.type.meta, color = colors.muted, maxLines = 1, modifier = Modifier.padding(start = 8.dp, end = if (readOnly && onReport == null) 14.dp else 0.dp))
        }
        if (onReport != null) FileButton(TickIcons.Flag, stringResource(R.string.report_attachment_named, a.name), 14.dp, onReport)
        if (!readOnly) FileButton(TickIcons.Close, stringResource(R.string.att_delete_named, a.name), 14.dp, onDelete)
    }
}

/**
 * A photo that was taken for the task and that the server did not want: the photo itself, that it was not sent, why, and
 * what can be done: try again, or delete it (the web app has no such thing; there the browser keeps the file that was
 * picked). Something that was picked and refused ([KeptPhoto.refused]) stands there as a warning, in the words of the
 * message about it: it does not wait, it was not added. Its cross takes only the line away.
 */
@Composable
private fun KeptRow(hub: AttachHub, photo: KeptPhoto, onRetry: () -> Unit, onDelete: () -> Unit) {
    val colors = TickTheme.colors
    val side = with(LocalDensity.current) { 48.dp.roundToPx() }
    val picture by produceState<ImageBitmap?>(null, hub, photo.key) { value = hub.images.small(photo.file, side)?.asImageBitmap() }
    val again = stringResource(R.string.nat_att_retry)
    val says = stringResource(R.string.nat_att_retry_named, photo.name)
    val context = LocalContext.current
    val why = photo.no?.let { AttachText.words(it.error) }
    val retry = photo.no?.again != false
    Column(Modifier.fillMaxWidth().background(if (photo.refused) colors.warning else Color.Transparent).padding(start = 14.dp, top = 10.dp, bottom = if (retry && !photo.refused) 0.dp else 10.dp)) {
        Row(verticalAlignment = if (photo.refused) Alignment.Top else Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(colors.line)) {
                picture?.let { Image(it, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize()) }
                if (!photo.picture) Icon(EditIcons.Clip, contentDescription = null, tint = colors.muted, modifier = Modifier.align(Alignment.Center).size(20.dp))
            }
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                if (photo.refused && why != null) {
                    Text(context.text(AttachText.failed(photo.name, why)), style = TickTheme.type.body, color = colors.text)
                    if (retry) PillButton(RowButton(again, onClick = onRetry), PillLook.White, modifier = Modifier.semantics { contentDescription = says })
                } else {
                    Text(stringResource(R.string.nat_att_not_sent), style = TickTheme.type.row, color = colors.danger)
                    Text(photo.name, style = TickTheme.type.meta, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (why != null) Text(if (why is Say) context.text(why) else why.toString(), style = TickTheme.type.meta, color = colors.muted)
                }
            }
            FileButton(TickIcons.Close, stringResource(if (photo.refused) R.string.map_remove_place_label else R.string.att_delete_named, photo.name), 14.dp, onDelete)
        }
        if (retry && !photo.refused) Box(
            Modifier.heightIn(min = 48.dp).clip(TickTheme.shapes.control).clickable(role = Role.Button, onClick = onRetry).semantics { contentDescription = says }.padding(end = 14.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(again, style = TickTheme.type.label, color = colors.link, fontWeight = FontWeight.SemiBold)
        }
    }
}

/** The small picture of a photo or file that waits; a clip for what has none. */
@Composable
internal fun PickPicture(hub: AttachHub, pick: Pick) {
    val side = with(LocalDensity.current) { 48.dp.roundToPx() }
    val picture by produceState<ImageBitmap?>(null, hub, pick.uri) { value = hub.small(pick, side)?.asImageBitmap() }
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).background(TickTheme.colors.line)) {
        val shown = picture
        if (shown != null) Image(shown, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        else Icon(EditIcons.Clip, contentDescription = null, tint = TickTheme.colors.muted, modifier = Modifier.align(Alignment.Center).size(20.dp))
    }
}

/** "Add photo or file" (`.att-add .secbtn`): a quiet row as wide as its card. Also without a connection: what is added then waits. */
@Composable
internal fun AddRow(start: Dp = 16.dp, onClick: () -> Unit) {
    val colors = TickTheme.colors
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 50.dp).padding(start = start, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(EditIcons.Clip, contentDescription = null, tint = colors.muted, modifier = Modifier.size(18.dp))
        Text(stringResource(R.string.att_add), style = TickTheme.type.row, color = colors.muted, modifier = Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp))
    }
}
