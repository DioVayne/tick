package nl.detussenpartij.tick.feature.places

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.places.PlaceRules
import nl.detussenpartij.tick.core.places.TaskPlace

/** The words around a place that are made of parts (public/places.js): a radius, "Station +2", "3 places". */
internal class PlaceTexts(private val context: Context) {
    /**
     * `formatRadius`: "500 m" or "1,2 km" (the decimal sign is a text of its own, so it follows the language).
     * The number and its unit stay on one line (a no-break space), also in a narrow line with big letters.
     */
    fun radius(metres: Int): String {
        val km = PlaceRules.radiusText(metres).km ?: return "$metres${NBSP}m"
        return context.getString(R.string.places_km, km.replace(".", context.getString(R.string.places_decimal))).replace(' ', NBSP)
    }

    /** `placeShort`: the first name, with "+n" for the others. */
    fun short(place: TaskPlace): String =
        if (place.spots.size > 1) context.getString(R.string.places_and_more, place.first.name, (place.spots.size - 1).toString()) else place.first.name

    /** "3 places" (`places.count`). */
    fun count(n: Int): String = context.getString(R.string.places_count, n.toString())

    companion object {
        private const val NBSP = '\u00A0'

        @Composable
        fun remember(): PlaceTexts {
            val context = LocalContext.current
            // The configuration is read so a change of language gives new words.
            val config = LocalConfiguration.current
            return remember(context, config) { PlaceTexts(context) }
        }
    }
}
