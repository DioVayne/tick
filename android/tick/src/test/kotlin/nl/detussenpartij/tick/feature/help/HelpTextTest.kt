package nl.detussenpartij.tick.feature.help

import android.content.Context
import android.content.res.Configuration
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.feature.calendar.CalendarText
import nl.detussenpartij.tick.logic.BusyChoice
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.util.Locale

/** What the sentences of Help (and a few hints) send you to is there, under that name, in both languages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HelpTextTest {
    private fun both(check: Context.(lang: String) -> Unit) = listOf("en", "nl").forEach { lang ->
        val app = RuntimeEnvironment.getApplication()
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocale(Locale.forLanguageTag(lang)) }).check(lang)
    }

    @Test fun `no card names a button the app does not have`() = both { lang ->
        for (card in HelpCards.groups.flatMap { it.cards }) {
            val text = getString(card.text)
            for (gone in listOf("\u22ef", "three dots", "drie puntjes", "ight-click", "echtsklik", " /)", "list on the left", "lijst links")) {
                assertFalse("$lang, ${getString(card.title)}: \"$gone\" in: $text", gone in text)
            }
        }
    }

    @Test fun `the cards name the buttons and pages as they are called`() = both { lang ->
        fun has(text: Int, vararg names: Int) = names.forEach { assertTrue("$lang: \"${getString(it)}\" in: ${getString(text)}", getString(it) in getString(text)) }
        val cards = HelpCards.groups.flatMap { it.cards }.associate { it.title to it.text }
        has(cards.getValue(R.string.help_list_h), R.string.ui_new_list_button)
        has(cards.getValue(R.string.help_sharelist_h), R.string.slist_share_menu)
        has(cards.getValue(R.string.help_menu_h), R.string.bb_more, R.string.set_title, R.string.ui_completed)
        has(cards.getValue(R.string.help_bar_h), R.string.bb_more, R.string.today_title, R.string.mgr_title)
        has(cards.getValue(R.string.help_theme_h), R.string.set_title, R.string.set_display)
        has(R.string.nat_widget_off_hint, R.string.set_title, R.string.set_advanced, R.string.nat_features)
        has(CalendarText.explain(BusyChoice.FEED), R.string.set_title, R.string.nat_group_time)
    }
}
