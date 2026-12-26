package nl.detussenpartij.tick

import android.content.Context
import androidx.compose.runtime.mutableIntStateOf

/**
 * "Leave it" at the warning about the battery (`PhoneNotice`): the person keeps Android's limit on purpose, so the
 * battery no longer raises that card on this phone. Kept with the phone, not with the account. It ends when the phone
 * allows it once ([saw]): when that is taken away later, it is news again.
 */
internal object BatteryChoice {
    private const val FILE = "tick_phone"
    private const val LEFT = "battery_left"

    /** Goes up with every change, so a screen that asked [left] draws again. */
    private val changes = mutableIntStateOf(0)

    /** Has the phone read what is kept here, so that nobody waits for it later. Off the main thread. */
    fun load(context: Context) {
        prefs(context).contains(LEFT)
    }

    fun left(context: Context): Boolean {
        changes.intValue
        return prefs(context).getBoolean(LEFT, false)
    }

    fun leave(context: Context) = set(context, true)

    /** The battery was looked at, and Tick is [allowed] to go on in the background (or not). Cheap; called at every look and after every sync. */
    fun saw(context: Context, allowed: Boolean) {
        if (allowed && prefs(context).getBoolean(LEFT, false)) set(context, false)
    }

    private fun set(context: Context, left: Boolean) {
        prefs(context).edit().putBoolean(LEFT, left).apply()
        changes.intValue++
    }

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
