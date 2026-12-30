package nl.detussenpartij.tick.feature.manager

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nl.detussenpartij.tick.LoginNote
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.Words
import nl.detussenpartij.tick.core.ai.TidyFront
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.Online
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.Tell
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.data.LocalFeatures
import nl.detussenpartij.tick.core.design.fieldBox
import nl.detussenpartij.tick.core.nav.LocalNavigator
import nl.detussenpartij.tick.core.settings.SettingsAccess
import nl.detussenpartij.tick.core.taskedit.LocalEditScope
import nl.detussenpartij.tick.core.taskedit.rememberErrand
import nl.detussenpartij.tick.core.tasklist.LocalWorkDispatcher
import nl.detussenpartij.tick.core.web.rememberRelogin
import nl.detussenpartij.tick.logic.ReviewRound
import nl.detussenpartij.tick.text

/** The name Tidy up keeps its own small things under on this phone (the first-time sentence was shown). */
private const val PREFS = "tick.manager"
private const val INTRO_SEEN = "introSeen"

/** Is Tidy up opened for the first time on this phone? Only once true. */
private fun firstTime(context: Context): Boolean {
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    return !prefs.getBoolean(INTRO_SEEN, false).also { seen -> if (!seen) prefs.edit().putBoolean(INTRO_SEEN, true).apply() }
}

/**
 * The start page of Tidy up (`buildPage` in public/manager.js): how many tasks were not looked at for a while, with
 * the button that starts the round; after how many days a task is old; and per list whether Tidy up looks at it.
 * The first time one sentence says what Tidy up does.
 *
 * The number and the round come from the phone's own tasks, so they are there without a connection. Changing the
 * days or a list needs the server, as in the web app; when that does not work the page says why and puts back what
 * was there.
 */
@Composable
internal fun ManagerScreen() {
    val data = rememberManagerData()
    // Until the phone's own data is read (a moment after the start) nothing is drawn: no page that fills up later.
    val page by remember(data) { data.page }.collectAsStateWithLifecycle(null)
    // The sentence of the first time stays for the rest of that session (also after a rotation), as the web app
    // (`introShown`). Read next to the page, so the disk is not waited for while drawing.
    val context = LocalContext.current
    val work = LocalWorkDispatcher.current
    var first by rememberSaveable { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { if (first == null) first = withContext(work) { firstTime(context) } }
    val p = page ?: return
    val intro = first ?: return
    val repo = LocalRepository.current
    val nav = LocalNavigator.current
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val say = rememberSay()
    val move = rememberMoveList(say)
    val access by remember(repo) { repo.settings.access }.collectAsStateWithLifecycle(SettingsAccess.OK)
    val relogin = rememberRelogin()
    val front = tidyFront()

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = sp.pad).padding(top = sp.hair, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        // After how many days a task is old, and at which lists Tidy up looks.
        val settings: @Composable () -> Unit = {
            Column(verticalArrangement = Arrangement.spacedBy(sp.tight)) {
                // The days are a setting of the account. A login from before the app's own key (or a
                // pasted key) cannot change them: the fields only show, with the app's "log in again" under them.
                val locked = access == SettingsAccess.NEEDS_LOGIN
                DaysField(stringResource(R.string.mgr_new_days), p.newDays, say, enabled = !locked) { repo.review.saveDays(newDays = it) }
                DaysField(stringResource(R.string.mgr_seen_days), p.seenDays, say, enabled = !locked) { repo.review.saveDays(seenDays = it) }
                if (locked) LoginNote(relogin)
            }

            Column {
                Text(stringResource(R.string.mgr_lists), style = type.label, fontWeight = FontWeight.Bold, color = colors.text, modifier = Modifier.padding(bottom = sp.tight).semantics { heading() })
                for (line in p.lists) {
                    ListRow(line.copy(included = MovedLists[line.name] ?: line.included), count = front == null) { include -> move(line, include) }
                }
            }
        }
        // With the AI (feature `aimanager`): first the question what there is room for.
        if (front != null) {
            front.Front(startAll = { nav.open(ManagerFeature.ROUND) }, settings = settings)
            return@Column
        }
        if (intro) Text(stringResource(R.string.mgr_first_intro), style = type.body, color = colors.muted)

        val n = p.stale.size
        if (n > 0) {
            Text(context.text(ManagerText.count(n)), style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.text)
            DialogButton(stringResource(R.string.mgr_start)) { nav.open(ManagerFeature.ROUND) }
        } else {
            Text(stringResource(R.string.mgr_all_clear), style = type.heading, fontWeight = FontWeight.SemiBold, color = colors.muted)
        }
        settings()
    }
}

/** The feature with a front page of its own for this screen, while it is on. */
@Composable
internal fun tidyFront(): TidyFront? {
    val enabled = LocalFeatures.current?.enabledFlow?.collectAsState()?.value.orEmpty()
    return remember(enabled) { enabled.firstNotNullOfOrNull { it as? TidyFront } }
}

/**
 * A list whose switch was moved shows the new value until the server's answer is in the lists. For the process: it
 * holds when the phone is turned meanwhile.
 */
internal val MovedLists = mutableStateMapOf<String, Boolean>()

/** Lets Tidy up look at a list or leave it alone, here and on its page in Settings; [say] hears why it did not work. */
@Composable
internal fun rememberMoveList(say: (Words, Boolean) -> Unit): (ListLine, Boolean) -> Unit {
    val repo = LocalRepository.current
    val scope = LocalEditScope.current
    return remember(repo, scope, say) {
        move@{ line, include ->
            val id = line.id
            if (id == null || line.name in MovedLists) return@move
            MovedLists[line.name] = include
            scope.launch {
                try {
                    val res = repo.review.setListIncluded(id, include)
                    ManagerText.failed(res)?.let { say(it, false) }
                } finally {
                    MovedLists.remove(line.name)
                }
            }
        }
    }
}

/** Says something in a short message: the words, and whether it went well. */
@Composable
internal fun rememberSay(): (Words, Boolean) -> Unit {
    val context = LocalContext.current
    return remember(context) { { words, ok -> Tell.show(context.applicationContext, context.text(words), ok) } }
}

/**
 * A number of days (`daysField`): saved when the keyboard's Done is tapped or the field is left. A number that is
 * not one from 1 to 365, or a save that failed, puts back what was there and says why.
 */
@Composable
private fun DaysField(label: String, days: Int, say: (Words, Boolean) -> Unit, enabled: Boolean = true, save: suspend (Int) -> Online) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val focus = LocalFocusManager.current
    // What is typed survives a rotation; a new value from the server replaces it.
    val field = rememberSaveable(days) { mutableStateOf(days.toString()) }
    var typed by field
    var focused by remember { mutableStateOf(false) }
    val now by rememberUpdatedState(field)
    val errand = rememberErrand("days:$label") { { text: String -> now.value = text } }
    fun commit() {
        if (errand.busy) return
        val v = ReviewRound.days(typed)
        when {
            v == null -> {
                typed = days.toString()
                say(ManagerText.INVALID, false)
            }
            v == days -> typed = days.toString()
            else -> errand.run({ save(v) }) { res, here, _ ->
                if (res !is Online.Ok) here(days.toString())
                say(ManagerText.saved(res), res is Online.Ok)
            }
        }
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(TickTheme.spacing.block)) {
        Text(label, style = type.body, color = colors.text, modifier = Modifier.weight(1f))
        // The whole box is the field: a 48 dp target, and one element for a screen reader.
        BasicTextField(
            value = typed,
            onValueChange = { next -> if (next.length <= 3 && next.all(Char::isDigit)) typed = next },
            modifier = Modifier
                .width(96.dp)
                .heightIn(min = 48.dp)
                .fieldBox()
                .onFocusChanged {
                    if (focused && !it.isFocused) commit()
                    focused = it.isFocused
                }
                .semantics { contentDescription = label },
            enabled = enabled,
            textStyle = type.body.copy(color = if (enabled) colors.text else colors.muted, textAlign = TextAlign.Start),
            cursorBrush = SolidColor(colors.accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
            // Leaving the field saves, so Done only has to let go of it.
            keyboardActions = KeyboardActions(onDone = { focus.clearFocus() }),
            singleLine = true,
            decorationBox = { field -> Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) { field() } },
        )
    }
}

/** A list (`listRow`): its name, how many of its tasks are old ([count]), and a tick box "Include". The whole row is the box. */
@Composable
private fun ListRow(line: ListLine, count: Boolean = true, onChange: (Boolean) -> Unit) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val enabled = line.id != null
    val include = stringResource(R.string.mgr_include)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = line.included, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(vertical = sp.tight),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(sp.block),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(sp.hair)) {
            Text(line.name, style = type.body, color = colors.text)
            if (count || !enabled) Text(
                text = if (enabled) stringResource(R.string.mgr_list_count, line.old) else stringResource(R.string.mgr_list_new),
                style = type.meta,
                color = colors.muted,
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.tight)) {
            Checkbox(
                checked = line.included,
                onCheckedChange = null,
                enabled = enabled,
                colors = CheckboxDefaults.colors(checkedColor = colors.accent, checkmarkColor = colors.accentText, uncheckedColor = colors.muted),
            )
            Text(include, style = type.label, color = if (enabled) colors.text else colors.muted)
        }
    }
}
