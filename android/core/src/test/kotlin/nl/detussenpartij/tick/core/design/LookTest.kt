package nl.detussenpartij.tick.core.design

import android.content.Context
import android.content.res.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The look the user chose (Settings → Display): what is kept on the phone, and what the phone itself is told. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LookTest {
    private val app: Context get() = RuntimeEnvironment.getApplication()

    /** Reads and writes on the calling thread, so a test sees the result at once. */
    private val scope = CoroutineScope(Dispatchers.Unconfined)

    /** A phone that keeps the language itself (Android 13 and later), or one that leaves it to the app. */
    private class Phone(val keepsLanguage: Boolean, var has: AppLanguage = AppLanguage.Auto) : LookHost {
        val nights = mutableListOf<ThemeMode>()
        val languages = mutableListOf<AppLanguage>()
        override fun language(stored: AppLanguage) = if (keepsLanguage) has else stored
        override fun setLanguage(language: AppLanguage) {
            languages += language
            has = language
        }

        override fun setNight(mode: ThemeMode, told: ThemeMode?): ThemeMode? {
            if (told != mode) nights += mode
            return mode
        }
    }

    @Test fun `the stored words are read back, and an unknown word is the value of a new install`() {
        assertEquals(Look(), PrefsLookStore.parse(null, null, null, null, null))
        assertEquals(
            Look(ThemeMode.Dark, "retro", TextSize.XL, RowDensity.Roomy, AppLanguage.Dutch),
            PrefsLookStore.parse("dark", "retro", "xl", "roomy", "nl"),
        )
        assertEquals(Look(), PrefsLookStore.parse("sepia", "neon", "xxl", "tight", "de"))
        assertEquals(TextSize.S, PrefsLookStore.parse(null, null, "S", null, null).textSize)
        assertEquals(RowDensity.Compact, PrefsLookStore.parse(null, null, null, "Compact", null).density)
    }

    @Test fun `a language tag gives the language the app has texts in`() {
        assertEquals(AppLanguage.Dutch, AppLanguage.of("nl"))
        assertEquals(AppLanguage.Dutch, AppLanguage.of("nl-NL"))
        assertEquals(AppLanguage.Dutch, AppLanguage.of("NL_be"))
        assertEquals(AppLanguage.English, AppLanguage.of("en-GB"))
        assertEquals("a language without texts follows the phone", AppLanguage.Auto, AppLanguage.of("de-DE"))
        assertEquals(AppLanguage.Auto, AppLanguage.of(null))
        assertEquals(AppLanguage.Auto, AppLanguage.of(""))
        assertNull(AppLanguage.Auto.tag)
    }

    /** What a screen is wrapped in before Android 13. */
    @Test fun `only the language is laid over a screen, the rest stays the phone's`() {
        RuntimeEnvironment.setQualifiers("+en-night")
        RuntimeEnvironment.setFontScale(1.3f)
        try {
            val dutch = AppLocale.inLanguage(app, "nl")
            assertEquals("nl", dutch.resources.configuration.locales[0].language)
            assertEquals("en", app.resources.configuration.locales[0].language)
            assertEquals(app.resources.configuration.uiMode, dutch.resources.configuration.uiMode)
            assertEquals(Configuration.UI_MODE_NIGHT_YES, dutch.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
            assertEquals(1.3f, dutch.resources.configuration.fontScale, 0.001f)
            assertEquals(app.resources.configuration.screenWidthDp, dutch.resources.configuration.screenWidthDp)
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }

    @Test fun `a change is there at once and after a restart`() {
        val phone = Phone(keepsLanguage = false)
        val first = PrefsLookStore(app, scope, phone)
        assertTrue("read on the scope it was given", first.loaded.value)
        assertEquals(Look(), first.look.value)
        first.change { it.copy(palette = "retro", textSize = TextSize.L, density = RowDensity.Compact) }
        first.setMode(ThemeMode.Dark)
        first.change { it.copy(language = AppLanguage.Dutch) }
        val want = Look(ThemeMode.Dark, "retro", TextSize.L, RowDensity.Compact, AppLanguage.Dutch)
        assertEquals(want, first.look.value)
        assertEquals(ThemeMode.Dark, first.mode.value)
        // The next start of the app.
        val again = PrefsLookStore(app, scope, Phone(keepsLanguage = false))
        assertEquals(want, again.look.value)
        assertEquals(ThemeMode.Dark, again.mode.value)
    }

    @Test fun `the counter is on until it is switched off, and that is kept`() {
        val store = PrefsLookStore(app, scope, Phone(keepsLanguage = false))
        assertTrue(store.look.value.counter)
        store.change { it.copy(counter = false) }
        assertEquals(false, PrefsLookStore(app, scope, Phone(keepsLanguage = false)).look.value.counter)
        store.change { it.copy(counter = true) }
        assertTrue(PrefsLookStore(app, scope, Phone(keepsLanguage = false)).look.value.counter)
    }

    @Test fun `the phone hears the theme and the language when they change, and only then`() {
        val phone = Phone(keepsLanguage = false)
        val store = PrefsLookStore(app, scope, phone)
        assertEquals("a new install: the phone is told to follow its own theme, once", listOf(ThemeMode.Auto), phone.nights)
        store.change { it.copy(textSize = TextSize.XL) }
        store.change { it.copy(palette = "retro") }
        assertEquals(listOf(ThemeMode.Auto), phone.nights)
        assertEquals(emptyList<AppLanguage>(), phone.languages)
        store.setMode(ThemeMode.Dark)
        store.setMode(ThemeMode.Dark)
        store.change { it.copy(language = AppLanguage.English) }
        assertEquals(listOf(ThemeMode.Auto, ThemeMode.Dark), phone.nights)
        assertEquals(listOf(AppLanguage.English), phone.languages)
        // The next start: the phone knows the theme already.
        val next = Phone(keepsLanguage = false)
        PrefsLookStore(app, scope, next)
        assertEquals(emptyList<ThemeMode>(), next.nights)
    }

    /** A theme chosen in a version of the app that did not tell the phone yet. */
    @Test fun `a theme from an older version is told to the phone at the first start`() {
        app.getSharedPreferences(PrefsLookStore.FILE, Context.MODE_PRIVATE).edit().putString(PrefsLookStore.THEME, "dark").commit()
        val phone = Phone(keepsLanguage = false)
        val store = PrefsLookStore(app, scope, phone)
        assertEquals(ThemeMode.Dark, store.mode.value)
        assertEquals(listOf(ThemeMode.Dark), phone.nights)
    }

    @Test fun `on a phone that keeps the language itself, the phone's answer counts`() {
        val phone = Phone(keepsLanguage = true, has = AppLanguage.Dutch)
        val store = PrefsLookStore(app, scope, phone)
        assertEquals("what the phone's own App language setting says", AppLanguage.Dutch, store.look.value.language)
        // Changed in the phone's settings while the app was in the background.
        phone.has = AppLanguage.English
        store.refreshLanguage()
        assertEquals(AppLanguage.English, store.look.value.language)
        assertEquals("asking is not telling", emptyList<AppLanguage>(), phone.languages)
        store.change { it.copy(language = AppLanguage.Auto) }
        assertEquals(listOf(AppLanguage.Auto), phone.languages)
        assertEquals(AppLanguage.Auto, PrefsLookStore(app, scope, phone).look.value.language)
    }

    @Test fun `a store in memory is ready at once`() {
        val look = MemoryLookStore(Look(palette = "retro"))
        assertTrue(look.loaded.value)
        look.change { it.copy(textSize = TextSize.S, mode = ThemeMode.Light) }
        assertEquals(Look(ThemeMode.Light, "retro", TextSize.S), look.look.value)
        assertEquals(ThemeMode.Light, look.mode.value)
        assertEquals(ThemeMode.Dark, MemoryLookStore(ThemeMode.Dark).look.value.mode)
        assertFalse(AppLocale.byPhone && !AppLocale.fits(app))
    }
}
