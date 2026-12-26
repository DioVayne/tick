package nl.detussenpartij.tick.ui

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.util.Log
import nl.detussenpartij.tick.BuildConfig
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

/**
 * What the screens of an activity keep for when it is made again (after a rotation, or after Android stopped the app),
 * when that is a lot. Android takes it over from the app in one piece and stops the app when it is too large (from
 * about half a megabyte on), so above [LIMIT] it only gets a mark: the state itself waits in memory, and in a file of
 * the app for when the process does not live that long either.
 *
 * One rule for every screen, so no text field, page or round has to count for itself. An ordinary state is measured
 * and goes to Android as ever: no file.
 */
class BigState(private val context: Context) {
    private var key: String? = null

    /** The state to make the activity with, from what Android gave ([saved]); null when it is not there any more. */
    fun restore(saved: Bundle?): Bundle? {
        if (saved == null) {
            thread(name = "tick-state") { clean(context) }
            return null
        }
        val mark = saved.getString(KEY) ?: return saved
        key = mark
        // The file stays until the next [save]: Android may come back with the same mark once more.
        val state = synchronized(waiting) { waiting.put(mark, null) } ?: read(file(context, mark))
        return state?.apply { classLoader = context.classLoader }
    }

    /** Call at the end of `onSaveInstanceState`: [out] is what Android will get. */
    fun save(out: Bundle) {
        end()
        val parcel = Parcel.obtain()
        try {
            parcel.writeBundle(out)
            if (parcel.dataSize() <= LIMIT) return
            val mark = UUID.randomUUID().toString()
            key = mark
            synchronized(waiting) { waiting[mark] = Bundle(out) }
            out.clear()
            out.putString(KEY, mark)
            write(file(context, mark), parcel)
        } finally {
            parcel.recycle()
        }
    }

    /** What was kept is not needed any more: the activity is finished, or there is a newer state. */
    fun end() {
        val old = key ?: return
        key = null
        synchronized(waiting) { waiting.remove(old) }
        file(context, old).delete()
    }

    companion object {
        /** In bytes. Android's own limit is about five times this, and shared with whatever else is under way. */
        private const val LIMIT = 200_000
        private const val KEY = "tick.big_state"
        private const val DIR = "state"

        /** The marks this process knows, with the state that waits for its activity (null: it has it back). */
        private val waiting = HashMap<String, Bundle?>()

        private fun dir(context: Context) = File(context.noBackupFilesDir, DIR)
        private fun file(context: Context, mark: String) = File(dir(context), mark)

        /** The account left the phone: what its screens kept goes too. */
        fun wipe(context: Context) {
            synchronized(waiting) { waiting.clear() }
            dir(context).deleteRecursively()
        }

        /** As when the process stops: only the files are left. For tests. */
        internal fun forget() = synchronized(waiting) { waiting.clear() }

        // The app was swiped away: Android threw the marks away, the files are still there.
        private fun clean(context: Context) {
            val files = dir(context).listFiles() ?: return
            synchronized(waiting) { for (f in files) if (f.name !in waiting) f.delete() }
        }

        // A parcel may only be read by the version of Android and of the app that wrote it.
        private fun version() = "${BuildConfig.VERSION_CODE} ${Build.FINGERPRINT}\n"

        private fun write(to: File, parcel: Parcel) {
            try {
                val state = parcel.marshall()
                to.parentFile?.mkdirs()
                to.outputStream().use { out ->
                    out.write(version().toByteArray())
                    out.write(state)
                }
            } catch (e: Throwable) {
                // No room on the phone or in memory, or something in it that only lives in memory: then the state is
                // there as long as the process is. Keeping it must never be what stops the app.
                Log.w("Tick", "state not written", e)
                to.delete()
            }
        }

        private fun read(from: File): Bundle? {
            val parcel = Parcel.obtain()
            return try {
                val all = from.readBytes()
                val version = version().toByteArray()
                val start = version.size
                if (all.size < start || !all.copyOf(start).contentEquals(version)) return null
                parcel.unmarshall(all, start, all.size - start)
                parcel.setDataPosition(0)
                // A bundle looks into itself only when it is asked something: a damaged file must fail here.
                parcel.readBundle(BigState::class.java.classLoader)?.apply { size() }
            } catch (e: Throwable) {
                Log.w("Tick", "state not read", e)
                null
            } finally {
                parcel.recycle()
            }
        }
    }
}
