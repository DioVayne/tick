package nl.detussenpartij.tick.core.pickers

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.SaverScope
import java.time.Instant
import java.time.ZoneId

/** Wednesday 9 January 2030, 11:15 in Amsterdam: the "now" of these tests. */
internal val NOW: Instant = Instant.parse("2030-01-09T10:15:00Z")

internal val AMSTERDAM: ZoneId = ZoneId.of("Europe/Amsterdam")

/** What a rotation does to a state holder: saved, and restored from what was saved. */
internal fun <T : Any> Saver<T, Any>.roundTrip(value: T): T {
    val saved = with(this) { SaverScope { true }.save(value) }
    return checkNotNull(restore(checkNotNull(saved)))
}
