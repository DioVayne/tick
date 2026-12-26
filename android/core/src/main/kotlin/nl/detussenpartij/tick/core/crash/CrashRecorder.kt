package nl.detussenpartij.tick.core.crash

import java.io.File
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Properties

/**
 * What the app says about itself and the phone on top of a report. Nothing about the person: no account, no address
 * of a Tick, no key.
 *
 * @property version the version of the app as people see it, [versionCode] its number.
 * @property android the version of Android, [sdk] its API level.
 * @property device the make and the model of the phone.
 */
data class CrashAbout(val version: String, val versionCode: Int, val android: String, val sdk: Int, val device: String)

/**
 * The report of the last time the app stopped by itself.
 *
 * @property text what "Copy details" copies: see [CrashText].
 * @property screen the screen that was open ([CrashRecorder.screen]).
 * @property versionCode the version of the app that stopped.
 * @property inARow how many times in a row the app stopped with this screen open, one start after the other.
 */
data class CrashReport(val text: String, val screen: String, val versionCode: Int, val inARow: Int)

/**
 * A report as text. It holds the kind of every error and the places in the code it went through, and never what an
 * error says: the message of an error can quote what it choked on (a title, a name, an address), and nothing a
 * person typed may end up in a report.
 */
object CrashText {
    /** So many places in the code per error, and so many errors behind each other, at most. */
    private const val FRAMES = 60
    private const val CAUSES = 8

    fun of(about: CrashAbout, screen: String, at: Instant, thread: String, error: Throwable, inARow: Int = 1): String = buildString {
        append("Tick ").append(about.version).append(" (").append(about.versionCode).append(")\n")
        append("Android ").append(about.android).append(" (API ").append(about.sdk).append(")\n")
        append("Phone: ").append(about.device).append('\n')
        append("Screen: ").append(screen).append('\n')
        append("Time: ").append(at.truncatedTo(ChronoUnit.SECONDS)).append('\n')
        if (inARow > 1) append("Times in a row on this screen: ").append(inARow).append('\n')
        append("Thread: ").append(if (thread == "main") "main" else "background").append("\n\n")
        append(trace(error))
    }

    /** The kinds of [error] and of what caused it, each with its places in the code. No messages. */
    fun trace(error: Throwable): String = buildString {
        val seen = HashSet<Throwable>()
        var e: Throwable? = error
        var n = 0
        while (e != null && n < CAUSES && seen.add(e)) {
            if (n > 0) append("Caused by: ")
            append(e.javaClass.name).append('\n')
            val frames = try { e.stackTrace } catch (_: Throwable) { emptyArray() }
            for (f in frames.take(FRAMES)) {
                append("\tat ").append(f.className).append('.').append(f.methodName).append('(')
                append(f.fileName ?: "Unknown Source")
                if (f.lineNumber >= 0) append(':').append(f.lineNumber)
                append(")\n")
            }
            if (frames.size > FRAMES) append("\t... ").append(frames.size - FRAMES).append(" more\n")
            e = e.cause
            n++
        }
    }
}

/**
 * Remembers the last time the app stopped by itself, in two small files in the app's own storage ([dir]): the report
 * as text, and next to it what the app itself needs of it at the next start. Nothing here sends anything anywhere:
 * the report leaves the phone only when the person copies it and passes it on.
 *
 * Made at the very start of the process, before anything else can fail: making it reads and writes nothing.
 *
 * @param dir a folder of the app that is not in a backup; made when the first report is written.
 */
class CrashRecorder(private val dir: () -> File, val about: CrashAbout, private val now: () -> Instant = Instant::now) {
    /**
     * The screen the person is looking at: the id of a screen of the app (`calendar`, `today`, with `+task` for a
     * sheet on top of it), never what is on it. The shell keeps it up to date.
     */
    @Volatile
    var screen: String = START

    /**
     * From now on an error nobody caught is written down before the app stops as it would have: what stood in line
     * for such errors (Android's own handler, which ends the process) still gets it. Writing down never throws.
     */
    fun install() {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            try {
                record(thread, error)
            } catch (_: Throwable) {
                // Nothing may stand between a crash and the end of the process.
            } finally {
                before?.uncaughtException(thread, error)
            }
        }
    }

    /** Writes the report of [error]. In a row: the app stopped with this screen open the start before this one too. */
    fun record(thread: Thread, error: Throwable) {
        val last = read()
        val row = if (last != null && last.screen == screen && last.versionCode == about.versionCode && starts() <= 1) last.inARow + 1 else 1
        val text = CrashText.of(about, screen, now(), thread.name, error, row)
        val folder = dir().apply { mkdirs() }
        File(folder, TEXT).writeText(text.take(MAX))
        write(folder, screen, row, starts = 0)
    }

    /** The report that was kept, or null. Reads the disk. */
    fun read(): CrashReport? = try {
        val folder = dir()
        val state = state(folder)
        val text = File(folder, TEXT).takeIf { it.isFile }?.readText()
        if (state == null || text.isNullOrBlank()) null else CrashReport(
            text = text,
            screen = state.getProperty(SCREEN, START),
            versionCode = state.getProperty(CODE, "0").toIntOrNull() ?: 0,
            inARow = state.getProperty(ROW, "1").toIntOrNull() ?: 1,
        )
    } catch (_: Exception) {
        null
    }

    /**
     * The app started: [read], and when there is a report it counts this start, so that a stop long after another
     * is not taken for "twice in a row". Reads and writes the disk.
     */
    fun started(): CrashReport? {
        val report = read() ?: return null
        try {
            write(dir(), report.screen, report.inARow, starts() + 1, report.versionCode)
        } catch (_: Exception) {
            // The report is there; only the count is not.
        }
        return report
    }

    /** Throws the report away. */
    fun dismiss() {
        try {
            val folder = dir()
            File(folder, TEXT).delete()
            File(folder, STATE).delete()
        } catch (_: Exception) {
            // Then it is offered once more.
        }
    }

    /** Is [report] a reason to start on another screen: this version stopped twice in a row with the same screen open. */
    fun safeStart(report: CrashReport?): Boolean = report != null && report.inARow >= 2 && report.versionCode == about.versionCode

    /** What "Copy details" gives of an error that was caught, so the app went on: the same text as a report. */
    fun describe(error: Throwable): String = CrashText.of(about, screen, now(), Thread.currentThread().name, error)

    private fun starts(): Int = try { state(dir())?.getProperty(STARTS, "0")?.toIntOrNull() ?: 0 } catch (_: Exception) { 0 }

    private fun state(folder: File): Properties? {
        val file = File(folder, STATE)
        if (!file.isFile) return null
        return Properties().apply { file.inputStream().use { load(it) } }
    }

    private fun write(folder: File, screen: String, row: Int, starts: Int, code: Int = about.versionCode) {
        val p = Properties()
        p.setProperty(SCREEN, screen)
        p.setProperty(CODE, code.toString())
        p.setProperty(ROW, row.toString())
        p.setProperty(STARTS, starts.toString())
        File(folder, STATE).outputStream().use { p.store(it, null) }
    }

    companion object {
        /** [screen] before the shell has said which screen is open. */
        const val START = "start"

        /** The report as text, and what the app needs of it, in [dir]. */
        const val TEXT = "last-crash.txt"
        const val STATE = "last-crash.properties"

        /** A report is never longer than this. */
        private const val MAX = 48_000
        private const val SCREEN = "screen"
        private const val CODE = "versionCode"
        private const val ROW = "inARow"
        private const val STARTS = "startsSince"
    }
}
