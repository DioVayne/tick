package nl.detussenpartij.tick.ui

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.design.AppLanguage
import nl.detussenpartij.tick.core.design.AppLocale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

/**
 * The language of the app on Android 12, where the app keeps it itself ([AppLocale]). `NextActivity` makes itself again
 * for as long as a screen does not [AppLocale.fits], and draws nothing until it does: a screen that was just made must
 * always fit, whatever languages the phone has.
 *
 * It runs on the Android of the other tests with only its number changed to 31; the choice among several languages of
 * the phone is Android's own code (`ResourcesImpl.updateConfiguration`), the same in both.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class Android12LanguageTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val number = Build.VERSION.SDK_INT
    private val locales = LocaleList.getDefault()
    private val system = Configuration(Resources.getSystem().configuration)
    private val own = Configuration(app.resources.configuration)

    @Before fun setUp() {
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", 31)
        assertFalse(AppLocale.byPhone)
    }

    @After fun tearDown() {
        AppLocale.set(app, AppLanguage.Auto)
        ReflectionHelpers.setStaticField(Build.VERSION::class.java, "SDK_INT", number)
        update(Resources.getSystem(), system)
        update(app.resources, own)
        LocaleList.setDefault(locales)
    }

    @Suppress("DEPRECATION")
    private fun update(resources: Resources, config: Configuration) = resources.updateConfiguration(config, resources.displayMetrics)

    /**
     * The phone is set to [languages], in this order, and speaks the first itself (its maker added it when Android does
     * not have it: that is why the system's list is put there as it is). Returns what Android gives a new screen of the app.
     */
    private fun phone(languages: String): Context {
        val config = { from: Configuration -> Configuration(from).apply { setLocales(LocaleList.forLanguageTags(languages)) } }
        Resources.getSystem().configuration.setLocales(LocaleList.forLanguageTags(languages))
        update(app.resources, config(app.resources.configuration))
        LocaleList.setDefault(app.resources.configuration.locales)
        return app.createConfigurationContext(config(Configuration()))
    }

    private fun language(context: Context) = context.resources.configuration.locales[0].language

    @Test fun `Android gives the app the first language of the phone that there are texts in`() {
        assertEquals("nl", language(phone("fy,nl")))
        assertEquals("the phone itself is Frisian", "fy", Resources.getSystem().configuration.locales[0].language)
        assertEquals("en", language(phone("lb,en")))
        assertEquals("one language, which nothing in the app has", "fy", language(phone("fy")))
        assertEquals("the libraries have it", "de", language(phone("de,nl")))
    }

    @Test fun `a screen that was just made fits, whatever the phone speaks and whatever was chosen`() {
        for (languages in listOf("nl", "en", "de", "de,en", "fr,nl", "nl,en", "en,nl", "de,fr,nl", "pt-BR,en-GB", "fy", "fy,nl", "lb,en", "fy,lb,nl,en")) {
            for (choice in AppLanguage.entries) for (before in AppLanguage.entries) {
                val base = phone(languages)
                AppLocale.set(app, before)
                val old = AppLocale.wrap(base)
                AppLocale.set(app, choice)
                val made = AppLocale.wrap(base)
                assertTrue("phone $languages, $choice after $before: made again for ever", AppLocale.fits(made))
                assertEquals("phone $languages, $choice", choice.tag ?: language(base), language(made))
                if (choice.tag != null && language(old) != choice.tag) assertFalse("$languages: $before is not $choice", AppLocale.fits(old))
            }
        }
    }

    @Test fun `back to the language of the phone, a screen in the chosen one is made again`() {
        val base = phone("fy,nl")
        AppLocale.set(app, AppLanguage.English)
        val english = AppLocale.wrap(base)
        assertEquals("en", language(english))
        AppLocale.set(app, AppLanguage.Auto)
        assertFalse(AppLocale.fits(english))
        assertTrue(AppLocale.fits(AppLocale.wrap(base)))
    }

    @Test fun `texts outside a screen and the dates speak the same language as the screens`() {
        val base = phone("fy,nl")
        val dutch = app.getString(R.string.today_title)
        AppLocale.set(app, AppLanguage.Auto)
        assertEquals("nl", language(app))
        assertEquals("the dates too", "nl", LocaleList.getDefault()[0].language)
        AppLocale.set(app, AppLanguage.English)
        assertEquals("en", LocaleList.getDefault()[0].language)
        assertFalse(dutch == app.getString(R.string.today_title))
        AppLocale.set(app, AppLanguage.Auto)
        assertEquals(language(base), language(app))
        assertEquals(dutch, app.getString(R.string.today_title))
        assertEquals("nl", LocaleList.getDefault()[0].language)
    }
}
