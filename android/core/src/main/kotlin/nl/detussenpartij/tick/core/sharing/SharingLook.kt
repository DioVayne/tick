package nl.detussenpartij.tick.core.sharing

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.core.data.LocalRepository

/**
 * What the phone knows of sharing, for a bar above a list (`ListPart.known`): read from the moment the list is opened,
 * so the invitations stand there in the first frame with the tasks. One for each list that is open.
 */
class SharingLook {
    private var held: State<SharingState?>? = null

    /** What is known now; null while it is still being read. */
    val state: SharingState? get() = held?.value

    /** Follows it, and says whether it was read. */
    @Composable
    fun known(): Boolean = LocalRepository.current.sharing.state.collectAsStateWithLifecycle(null).also { held = it }.value != null
}
