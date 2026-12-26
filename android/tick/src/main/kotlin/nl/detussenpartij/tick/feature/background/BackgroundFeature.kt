package nl.detussenpartij.tick.feature.background

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import nl.detussenpartij.tick.R
import nl.detussenpartij.tick.core.background.BackgroundPhoto
import nl.detussenpartij.tick.core.data.LocalRepository
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.design.Backdrop
import nl.detussenpartij.tick.core.feature.Feature
import nl.detussenpartij.tick.core.feature.FeatureContext
import nl.detussenpartij.tick.core.sync.SyncHooks
import java.io.File

/**
 * The background photo of the account behind the lists, as the web app has it ([BackgroundPhoto]: fetched once, kept
 * for offline, gone with the login). Only on a Tick that keeps files (`attachments` in `/config.js`), as the row of the
 * web app's own Settings. Its switch hides the photo on this phone alone; choosing and removing it is for the whole
 * account and is done on the Tick's own page (the row "Background photo", a page of the feature `webpages`).
 */
object BackgroundFeature : Feature {
    override val id = "background"
    override val name: (@Composable () -> String) = { stringResource(R.string.set_background) }
    override val about: (@Composable () -> String) = { stringResource(R.string.nat_line_background) }

    init {
        SyncHooks.accountWiped += { context -> root(context.filesDir).deleteRecursively() }
    }

    internal fun root(files: File) = File(files, BackgroundPhoto.FOLDER)

    override fun available(ctx: FeatureContext): Boolean = ctx.server.flag("attachments")

    override fun stop() {
        TickCore.peek()?.repository?.background?.forget()
    }

    override val backdrop: (@Composable () -> Backdrop?) = {
        val photo = LocalRepository.current.background
        val context = LocalContext.current.applicationContext
        val window = LocalWindowInfo.current.containerSize
        // The same photo serves the phone upright and on its side.
        val short = minOf(window.width, window.height)
        val long = maxOf(window.width, window.height)
        if (long > 0) LaunchedEffect(photo, short, long) { photo.watch(short, long) { root(context.filesDir) } }
        val shown by photo.shown.collectAsStateWithLifecycle()
        shown?.let { remember(it) { Backdrop(it.image) } }
    }
}
