package nl.detussenpartij.tick.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import nl.detussenpartij.tick.core.design.AppLocale

/**
 * The language changed: the phone's, or (from Android 13 on) the one the phone keeps for this app, chosen in the app
 * or in the phone's own settings. What the app shows outside its screens is in the old language until it is made
 * again: the names of the notification channels and the widget. Every feature that has such texts hears it
 * (`Feature.onLanguageChanged`).
 */
class LocaleChangedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_LOCALE_CHANGED) return
        val app = context.applicationContext as? TickApp ?: return
        AppLocale.applyToApp(app)
        app.features.languageChanged()
    }
}
