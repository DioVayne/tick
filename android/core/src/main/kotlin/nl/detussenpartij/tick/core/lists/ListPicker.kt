package nl.detussenpartij.tick.core.lists

import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import nl.detussenpartij.tick.core.design.ButtonKind
import nl.detussenpartij.tick.core.design.DialogButton
import nl.detussenpartij.tick.core.design.TickField
import nl.detussenpartij.tick.core.design.TickSheet
import nl.detussenpartij.tick.core.design.TickTheme
import nl.detussenpartij.tick.core.pickers.MENU_EDGE
import nl.detussenpartij.tick.core.pickers.MenuCancel
import nl.detussenpartij.tick.core.pickers.MenuChoice
import nl.detussenpartij.tick.core.pickers.MenuLine
import nl.detussenpartij.tick.core.sync.ListRules
import nl.detussenpartij.tick.core.tasklist.ListColors
import nl.detussenpartij.tick.core.tasklist.LocalListTexts

/**
 * The list picker (`openListPicker` in public/listpicker.js) as a sheet: every list with its colour, Inbox first, the
 * list the task is in now marked; under a line "New list…", which becomes a field for its name, and Cancel. It has no
 * heading; a screen reader hears "Choose a list". It puts the keyboard away, as every picker of a task does; who opened
 * it brings it back for its own field.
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
    val sp = TickTheme.spacing
    val texts = LocalListTexts.current
    val listColors = remember(names) { ListColors.map(names) }
    var adding by rememberSaveable { mutableStateOf(naming) }
    var name by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val keyboard = LocalSoftwareKeyboardController.current
    // Not when it comes back with the name of a new list half typed (the phone was turned).
    LaunchedEffect(Unit) { if (!adding) keyboard?.hide() }
    val tall = LocalConfiguration.current.screenHeightDp
    TickSheet(onDismiss = onDismiss, title = stringResource(texts.pick)) {
        Column(Modifier.fillMaxWidth().padding(start = MENU_EDGE, end = MENU_EDGE, top = MENU_EDGE, bottom = 12.dp)) {
            Column(Modifier.fillMaxWidth().heightIn(max = (tall * 0.5f).dp).verticalScroll(rememberScrollState())) {
                for (list in names) {
                    MenuChoice(
                        text = list,
                        on = list == current,
                        oneLine = true,
                        // The web app has no dots here; the owner chooses whether they stay.
                        lead = { Box(Modifier.size(9.dp).clip(CircleShape).background(listColors[list]?.let { Color(it) } ?: colors.muted)) },
                    ) { onPick(list) }
                }
            }
            MenuLine()
            if (!adding) {
                MenuChoice(stringResource(texts.newList), on = false, muted = true) { adding = true }
            } else {
                val typed = name.text.trim()
                val make = { if (typed.isNotEmpty()) onNew(typed) }
                Row(Modifier.padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(sp.pad)) {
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
            MenuCancel(onDismiss)
        }
    }
}
