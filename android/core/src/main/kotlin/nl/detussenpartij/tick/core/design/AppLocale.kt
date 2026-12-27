package nl.detussenpartij.tick.core.design

import android.app.LocaleManager
import android.app.UiModeManager
import android.content.Context
import android.content.ContextWrapper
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
 * gives every screen of the app that language, and the phone's own "App language" setting shows the same choice
 * (`res/xml/locales_config.xml` names the languages). Nothing is stored in the app. The process itself has that language
 * only as long as a screen of it is there: a start without one (a tap on the widget, its alarm, a button of a
 * notification) is in the phone's own language, and an app that lives on gets that back when its last screen closes. So
 * the texts read outside a screen (a notification, the widget, a toast) are kept right by the app itself ([applyToApp],
 * at every start and after every such change).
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

    /** The languages of the phone itself. */
    @RequiresApi(33)
    private fun ofPhone(app: Context): LocaleList = try {
        app.getSystemService(LocaleManager::class.java)?.systemLocales
    } catch (_: RuntimeException) {
        null
    } ?: Resources.getSystem().configuration.locales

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
        return InLanguage(inLanguage(base, tag), tag)
    }

    /** What [wrap] makes: [fits] sees by it which language was laid over a screen, if any. */
    private class InLanguage(base: Context, val tag: String) : ContextWrapper(base)

    /** The language [wrap] laid over [context], or null when it was left as the phone gives it. */
    private tailrec fun laidOver(context: Context?): String? = when (context) {
        is InLanguage -> context.tag
        is ContextWrapper -> laidOver(context.baseContext)
        else -> null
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
        waitForChoice()
        return wrap(base)
    }

    /** [applyToApp] for work in the background that may be the first thing of a start; it waits as [wrapWaiting] does. */
    fun applyWaiting(app: Context) {
        waitForChoice()
        applyToApp(app)
    }

    private fun waitForChoice() {
        if (byPhone || chosen != null) return
        try {
            known.await(WAIT_MS, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }

    /**
     * Does [context] (a screen) speak the language of the app? False: the screen must be made again. A screen that was
     * just made through [wrap] always fits, so that happens once.
     *
     * With [AppLanguage.Auto] a screen fits when nothing was laid over it. Its language is not compared with the
     * phone's: of the languages a phone is set to, Android gives the app the first that the app or one of its libraries
     * has texts in, and the system the first that the system has. On a phone whose maker added Frisian, set to Frisian
     * and then Dutch, that is Dutch and Frisian: those two never become equal.
     */
    fun fits(context: Context): Boolean {
        if (byPhone) return true
        val want = chosen ?: return true
        val laid = laidOver(context)
        // Also when the phone happens to speak the chosen language: nothing to make again.
        return laid == want.tag || (want.tag != null && context.resources.configuration.locales[0].language == want.tag)
    }

    /**
     * Sets the application's own resources (a notification, the widget) and the default locale (dates, the language
     * pushes are asked in) to the language of the app. Cheap when they have it already, as from Android 13 on while a
     * screen of the app is there.
     */
    @Synchronized
    fun applyToApp(app: Context) {
        val want = (if (Build.VERSION.SDK_INT >= 33) fromPhone(app) else chosen) ?: return
        val resources = app.resources
        if (want.tag == null) {
            // Never told otherwise: Android already chose, from the languages of the phone, the first there are texts in.
            if (!told) return
            told = false
            update(resources, if (Build.VERSION.SDK_INT >= 33) ofPhone(app) else Resources.getSystem().configuration.locales)
            // What Android made of them for the app: the dates in the same language as the texts.
            LocaleList.setDefault(resources.configuration.locales)
            return
        }
        // Android gave the app its language itself, with the phone's other languages after it: that stays as it is.
        if (byPhone && resources.configuration.locales[0].language == want.tag && LocaleList.getDefault()[0].language == want.tag) return
        told = true
        val locales = LocaleList.forLanguageTags(want.tag)
        if (resources.configuration.locales != locales) update(resources, locales)
        if (LocaleList.getDefault() != locales) LocaleList.setDefault(locales)
    }

    /** Did [applyToApp] give the application another language than the phone does? */
    @Volatile private var told = false

    @Suppress("DEPRECATION") // There is no other way to give the application's own resources a language.
    private fun update(resources: Resources, locales: LocaleList) {
        val config = Configuration(resources.configuration)
        config.setLocales(locales)
        resources.updateConfiguration(config, resources.displayMetrics)
    }

    private const val WAIT_MS = 150L
}
