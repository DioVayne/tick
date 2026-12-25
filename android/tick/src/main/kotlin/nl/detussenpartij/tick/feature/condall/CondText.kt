package nl.detussenpartij.tick.feature.condall

import android.content.Context
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.conditions.Combo
import nl.detussenpartij.tick.core.conditions.CondRules
import nl.detussenpartij.tick.core.conditions.CondView
import nl.detussenpartij.tick.core.places.TaskPlace

/**
 * The sentences of "combining conditions", as public/condall.js makes them. A text of the app takes its variables in
 * the order of the English sentence (tools/i18n-android.mjs), which differs per sentence: this is the one place that
 * knows the order.
 */
internal class CondText(private val context: Context) {
    /** `placeText`: "Station" or "Station or one of the 2 other places". */
    fun place(place: TaskPlace): String =
        if (place.spots.size > 1) context.getString(R.string.condall_place_more, place.first.name, (place.spots.size - 1).toString()) else place.first.name

    /**
     * `summary`: what Tick will do.
     *
     * @param time the reminder as text, or null without one (only place + trigger can be without).
     * @param trigger the names of the triggers, joined with "or".
     */
    fun summary(kind: Combo, all: Boolean, time: String?, place: TaskPlace?, trigger: String?): String {
        val w = time.orEmpty()
        val p = place?.let(::place).orEmpty()
        val t = trigger.orEmpty()
        fun s(id: Int, vararg args: String): String = context.getString(id, *args)
        return when (CondRules.summaryKey(kind, all, exit = place?.exit == true, time = time != null)) {
            "sum_all_arrive" -> s(R.string.condall_sum_all_arrive, p, w)
            "sum_all_leave" -> s(R.string.condall_sum_all_leave, p, w)
            "sum_all_ha" -> s(R.string.condall_sum_all_ha, t, w)
            "sum_each_arrive" -> s(R.string.condall_sum_each_arrive, w, p)
            "sum_each_leave" -> s(R.string.condall_sum_each_leave, w, p)
            "sum_each_ha" -> s(R.string.condall_sum_each_ha, w, t)
            "sum_all_both_arrive" -> s(R.string.condall_sum_all_both_arrive, p, w, t)
            "sum_all_both_leave" -> s(R.string.condall_sum_all_both_leave, p, w, t)
            "sum_all_both_arrive_any" -> s(R.string.condall_sum_all_both_arrive_any, p, t)
            "sum_all_both_leave_any" -> s(R.string.condall_sum_all_both_leave_any, p, t)
            "sum_each_both_arrive" -> s(R.string.condall_sum_each_both_arrive, w, p, t)
            "sum_each_both_leave" -> s(R.string.condall_sum_each_both_leave, w, p, t)
            "sum_each_both_arrive_any" -> s(R.string.condall_sum_each_both_arrive_any, p, t)
            else -> s(R.string.condall_sum_each_both_leave_any, p, t)
        }
    }

    /** What is said about a trigger that already counts and waits for the rest; null without one. [at]: since when. */
    fun held(view: CondView, at: String): String? {
        val held = view.held ?: return null
        return when (CondRules.heldKey(view)) {
            "held" -> context.getString(R.string.condall_held, held.name, at)
            "held_now" -> context.getString(R.string.condall_held_now, held.name, at)
            "held_place" -> context.getString(R.string.condall_held_place, at)
            else -> context.getString(R.string.condall_held_now_place, at)
        }
    }
}
