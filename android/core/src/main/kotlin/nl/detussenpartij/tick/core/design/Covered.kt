package nl.detussenpartij.tick.core.design

import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics

/**
 * For what lies under a sheet or a question drawn in the same screen: while it is [covered], it is not there for a
 * screen reader either, as it is not for a finger (the veil catches the taps). A window of its own does this by itself.
 */
fun Modifier.covered(covered: Boolean): Modifier = if (covered) clearAndSetSemantics { } else this
