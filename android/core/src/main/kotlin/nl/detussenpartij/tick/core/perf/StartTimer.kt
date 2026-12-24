package nl.detussenpartij.tick.core.perf

/**
 * How long the app took to start, for the About screen (the build server has no phone, so the app measures itself):
 * process start → first frame → fully drawn (the first list is on screen).
 *
 * All times are `SystemClock.elapsedRealtime()` milliseconds; the activity passes them in, so this object has no
 * Android in it. Each mark counts once per process: a second activity start is not a cold start.
 */
object StartTimer {
    @Volatile private var processStart = 0L
    @Volatile private var firstFrame = 0L
    @Volatile private var fullyDrawn = 0L

    /** The process started at [atMs] (`Process.getStartElapsedRealtime()`). */
    fun processStarted(atMs: Long) {
        if (processStart == 0L) processStart = atMs
    }

    /** The first frame of the first activity was drawn at [atMs]. */
    fun firstFrameDrawn(atMs: Long) {
        if (firstFrame == 0L) firstFrame = atMs
    }

    /** The first screen with its content was drawn at [atMs] (when `reportFullyDrawn()` is called). */
    fun fullyDrawn(atMs: Long) {
        if (fullyDrawn == 0L) fullyDrawn = atMs
    }

    /** Milliseconds from process start to the first frame, or null when not measured (yet). */
    val toFirstFrameMs: Long? get() = since(firstFrame)

    /** Milliseconds from process start to the filled first screen, or null when not measured (yet). */
    val toFullyDrawnMs: Long? get() = since(fullyDrawn)

    private fun since(mark: Long): Long? = if (processStart == 0L || mark == 0L) null else (mark - processStart).coerceAtLeast(0)

    /** For tests only. */
    internal fun reset() {
        processStart = 0L; firstFrame = 0L; fullyDrawn = 0L
    }
}
