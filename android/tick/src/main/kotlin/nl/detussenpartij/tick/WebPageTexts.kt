package nl.detussenpartij.tick

import nl.detussenpartij.tick.core.web.WebTexts

/** The app's texts for the page host of `:core` (it has none of its own). */
internal val WebPageTexts = webPageTexts(R.string.nat_web_relogin)

/** With [relogin] for a login that cannot open the page. */
internal fun webPageTexts(relogin: Int) = WebTexts(
    back = R.string.nat_back,
    close = R.string.nat_web_close,
    loading = R.string.nat_web_loading,
    offline = R.string.nat_web_offline,
    failed = R.string.nat_web_failed,
    retry = R.string.render_retry,
    relogin = relogin,
    reloginNote = R.string.nat_web_relogin_note,
    reloginButton = R.string.nat_web_relogin_button,
    fileAgain = R.string.nat_web_file_again,
)
