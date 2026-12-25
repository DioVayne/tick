package nl.detussenpartij.tick.core.lists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickIcons
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.LocalListTexts

/**
 * The list picker (`openListPicker` in public/listpicker.js) as a sheet: every list with its colour, Inbox first, the
 * list the task is in now marked; at the bottom "New list…", which becomes a field for its name.
 *
 * @param names every list name, Inbox first (the repository's `lists`).
 * @param current the list that is chosen now, or null.
 * @param onPick a list was tapped.
 * @param onNew a name for a new list was typed: the caller makes the list and takes it as picked.
 * @param naming for a screenshot: open with the field for a new list.
 */
@Composable
fun ListPickerSheet(names: List<String>, current: String?, onPick: (String) -> Unit, onNew: (String) -> Unit, onDismiss: () -> Unit, naming: Boolean = false) {
    val colors = TickTheme.colors
    val type = TickTheme.type
    val sp = TickTheme.spacing
    val texts = LocalListTexts.current
    val listColors = remember(names) { ListColors.map(names) }
    var adding by rememberSaveable { mutableStateOf(naming) }
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val tall = LocalConfiguration.current.screenHeightDp
    TickSheet(onDismiss = onDismiss, title = stringResource(texts.pick)) {
        Text(
            text = stringResource(texts.pick),
            style = type.label,
            fontWeight = FontWeight.SemiBold,
            color = colors.muted,
            modifier = Modifier.padding(start = sp.page, end = sp.page, top = sp.page, bottom = sp.tight).semantics { heading() },
        )
        Column(Modifier.fillMaxWidth().heightIn(max = (tall * 0.5f).dp).verticalScroll(rememberScrollState()).padding(horizontal = sp.pad)) {
            for (list in names) {
                val chosen = list == current
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(TickTheme.shapes.control)
                        .background(if (chosen) colors.sel else Color.Transparent)
                        .clickable(role = Role.Button) { onPick(list) }
                        .semantics { selected = chosen }
                        .heightIn(min = 48.dp)
                        .padding(horizontal = sp.block),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(sp.block),
                ) {
                    Box(Modifier.size(22.dp), contentAlignment = Alignment.Center) {
                        Box(Modifier.size(9.dp).clip(CircleShape).background(listColors[list]?.let { Color(it) } ?: colors.muted))
                    }
                    Text(
                        text = list,
                        style = type.row,
                        fontWeight = if (chosen) FontWeight.SemiBold else FontWeight.Normal,
                        color = colors.text,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (chosen) Icon(TickIcons.Check, contentDescription = null, tint = colors.link, modifier = Modifier.size(18.dp))
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = sp.pad).padding(top = sp.tight, bottom = sp.block)) {
            if (!adding) {
                Row(
                    modifier = Modifier.fillMaxWidth().clip(TickTheme.shapes.control).clickable(role = Role.Button) { adding = true }.heightIn(min = 48.dp).padding(horizontal = sp.block),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(sp.block),
                ) {
                    Icon(TickIcons.Plus, contentDescription = null, tint = colors.link, modifier = Modifier.size(22.dp))
                    Text(stringResource(texts.newList), style = type.row, color = colors.link)
                }
            } else {
                val typed = name.text.trim()
                val make = { if (typed.isNotEmpty()) onNew(typed) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
                    TickField(
                        value = name,
                        onValueChange = { name = it },
                        label = stringResource(texts.newListName),
                        hint = stringResource(texts.listName),
                        maxLength = ListRules.MAX_NAME,
                        focus = true,
                        onDone = make,
                        modifier = Modifier.weight(1f),
                    )
                    DialogButton(stringResource(texts.add), modifier = Modifier.weight(0.45f), kind = ButtonKind.Primary, enabled = typed.isNotEmpty(), onClick = make)
                }
            }
        }
    }
}
