package nl.detussenpartij.tick.core.crash

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

/**
 * What a screen shows of something that is worked out from the data: the result, or that it could not be worked
 * out. A screen that collects a flow of these never takes the app down because the sum behind it failed: it says so
 * and offers to try again.
 */
sealed interface Shown<out T> {
    data class Ready<T>(val value: T) : Shown<T>

    /** [error] is for "Copy details" ([CrashLog.describe]); it is not shown. Two failures are never the same. */
    class Failed(val error: Throwable) : Shown<Nothing>
}

/**
 * This flow with every value as [Shown.Ready], and when it fails one last [Shown.Failed] instead of the failure: an
 * exception, and also an error of the code itself (a class that could not be made, a sum that went too deep). Only
 * running out of memory is passed on. To try again, collect the flow anew.
 */
fun <T> Flow<T>.shown(): Flow<Shown<T>> = map<T, Shown<T>> { Shown.Ready(it) }.catch { e ->
    if (e is OutOfMemoryError) throw e
    emit(Shown.Failed(e))
}
