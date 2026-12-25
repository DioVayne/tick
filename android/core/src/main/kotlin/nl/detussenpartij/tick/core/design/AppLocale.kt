package nl.detussenpartij.tick.core.design

import android.app.LocaleManager
import android.app.UiModeManager
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * [LookHost] on a phone: tells Android the theme and the language the user chose in the app.
 *
 * The theme goes to `UiModeManager.setApplicationNightMode`: Android remembers it for the app, so the window it shows
 * while the app starts, and every screen of the app that is not drawn by Compose, already have the right colours.
 * The language goes through [AppLocale].
 */
class AndroidLookHost(context: Context) : LookHost {
    private val app = context.applicationContext ?: context

    override fun language(stored: AppLanguage): AppLanguage = AppLocale.read(app, stored)

    override fun setLanguage(language: AppLanguage) = AppLocale.set(app, language)

    override fun setNight(mode: ThemeMode, told: ThemeMode?): ThemeMode? {
        if (told == mode) return told
        return try {
            val night = when (mode) {
                ThemeMode.Auto -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.Light -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.Dark -> UiModeManager.MODE_NIGHT_YES
            }
            app.getSystemService(UiModeManager::class.java)?.setApplicationNightMode(night)
            mode
        } catch (_: RuntimeException) {
            told
        }
    }
}

/**
 * The language of the app on the phone.
 *
 * From Android 13 on the phone keeps a language per app ([byPhone]): the app asks and tells `LocaleManager`, Android
 * gives every screen, notification and widget of the app that language, and the phone's own "App language" setting
 * shows the same choice (`res/xml/locales_config.xml` names the languages). Nothing is stored in the app.
 *
 * Before Android 13 (the app runs from 12) the app does it itself: the choice is kept with the look, every screen
 * wraps its context in it ([wrap], from `attachBaseContext`) and the texts read outside a screen (a notification, the
 * widget) come from the application's resources, which are set to it ([applyToApp], again after the phone's own
 * settings changed).
 */
object AppLocale {
    /** Does the phone keep the app's language itself? */
    val byPhone: Boolean get() = Build.VERSION.SDK_INT >= 33

    @Volatile private var chosen: AppLanguage? = null
    private val known = CountDownLatch(1)

    /** The language that counts now; called when the look is read, off the main thread. */
    fun read(app: Context, stored: AppLanguage): AppLanguage {
        val now = if (Build.VERSION.SDK_INT >= 33) fromPhone(app) else stored
        chosen = now
        known.countDown()
        applyToApp(app)
        return now
    }

    /** The user chose [language] in the app. */
    fun set(app: Context, language: AppLanguage) {
        chosen = language
        known.countDown()
        if (Build.VERSION.SDK_INT >= 33) toPhone(app, language) else applyToApp(app)
    }

    /** The app's language as the phone has it; ask again when the app comes back from the phone's settings. */
    fun now(app: Context, stored: AppLanguage): AppLanguage = if (Build.VERSION.SDK_INT >= 33) fromPhone(app) else stored

    @RequiresApi(33)
    private fun fromPhone(app: Context): AppLanguage = try {
        val locales = app.getSystemService(LocaleManager::class.java)?.applicationLocales
        AppLanguage.of(if (locales == null || locales.isEmpty) null else locales[0].toLanguageTag())
    } catch (_: RuntimeException) {
        AppLanguage.Auto
    }

    @RequiresApi(33)
    private fun toPhone(app: Context, language: AppLanguage) {
        try {
            app.getSystemService(LocaleManager::class.java)?.applicationLocales =
                if (language.tag == null) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(language.tag)
        } catch (_: RuntimeException) {
            // The phone keeps the language it had.
        }
    }

    /**
     * [base] in the language of the app, for `attachBaseContext` of a screen. Before Android 13 only, and only once
     * the choice is known; otherwise [base] itself (see [fits] for a screen that started before that).
     */
    fun wrap(base: Context): Context {
        if (byPhone) return base
        val tag = chosen?.tag ?: return base
        return inLanguage(base, tag)
    }

    /**
     * [base] with its texts in the language [tag]. Only the language is laid over it: light or dark, the font scale
     * and the size of the window stay the phone's, also when they change later.
     */
    fun inLanguage(base: Context, tag: String): Context {
        val only = Configuration()
        only.setLocales(LocaleList.forLanguageTags(tag))
        return base.createConfigurationContext(only)
    }

    /**
     * [wrap] for the small screens outside the app itself (Quick add, the widget's settings), which may be the first
     * thing of a start: before Android 13 it waits a moment for the choice to be read. It is read in a few
     * milliseconds; after [WAIT_MS] the screen comes up in the phone's language.
     */
    fun wrapWaiting(base: Context): Context {
        if (!byPhone && chosen == null) {
            try {
                known.await(WAIT_MS, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        return wrap(base)
    }

    /** Does [context] (a screen) speak the language of the app? False: the screen must be made again. */
    fun fits(context: Context): Boolean {
        if (byPhone) return true
        val want = chosen ?: return true
        val has = context.resources.configuration.locales[0].language
        return has == languageFor(want, Resources.getSystem().configuration.locales[0].language)
    }

    /**
     * Sets the application's own resources (a notification, the widget) and the default locale (dates, the language
     * pushes are asked in) to the language of the app. Before Android 13 only; cheap when nothing changed.
     */
    @Suppress("DEPRECATION") // Before Android 13 there is no other way to give the application's resources a language.
    fun applyToApp(app: Context) {
        if (byPhone) return
        val want = chosen ?: return
        val system = Resources.getSystem().configuration.locales
        val locales = if (want.tag == null) system else LocaleList.forLanguageTags(want.tag)
        val resources = app.resources
        if (resources.configuration.locales != locales) {
            val config = Configuration(resources.configuration)
            config.setLocales(locales)
            resources.updateConfiguration(config, resources.displayMetrics)
        }
        if (LocaleList.getDefault() != locales) LocaleList.setDefault(locales)
    }

    /** The language a screen must have: the chosen one, or the phone's ([system]) for [AppLanguage.Auto]. */
    fun languageFor(chosen: AppLanguage, system: String): String = chosen.tag ?: system

    private const val WAIT_MS = 150L
}
