package nl.detussenpartij.tick

import kotlinx.coroutines.cancel
import nl.detussenpartij.tick.core.data.TickCore
import nl.detussenpartij.tick.core.sync.Aftermath
import nl.detussenpartij.tick.feature.attachments.AttachHub
import org.robolectric.internal.ClassTracker
import org.robolectric.internal.ShadowProvider
import org.robolectric.util.ReflectionHelpers

/**
 * After every test the app of that test stops: Robolectric calls [reset] when it clears away its own things (it finds
 * this class through `META-INF/services`). It gives no shadows.
 *
 * On a phone a process has one app and one data layer, for as long as it lives, so they are kept in static fields. Here
 * hundreds of tests share a process and each has a new app. Without this the first data layer stayed for all of them,
 * with every app of every test still listening to it, and with each app the texts and pictures Robolectric had read for
 * it: 765 apps and 300 MB at the end of a round, until some test that asked for a large piece of memory did not get it.
 */
class LetGo : ShadowProvider {
    override fun reset(classes: ClassTracker?) {
        // First what still works for that app. The main thread does nothing more for it, so this does not wait for ever.
        val wait = { over: () -> Boolean ->
            val until = System.nanoTime() + 5_000_000_000
            while (!over() && System.nanoTime() < until) Thread.sleep(1)
            if (!over()) println("LetGo: what the test left does not end" + atWork())
        }
        widgetAtRest(wait)
        for (worker in listOf(LegacyWidget.worker, LegacyLocation.worker, LegacyPhone.worker)) worker.submit {}.let { last -> wait { last.isDone } }
        TickCore.peek()?.scope?.cancel()
        ReflectionHelpers.setStaticField(TickCore::class.java, "instance", null)
        ReflectionHelpers.setStaticField(LegacyTasks::class.java, "own", null)
        // What a feature hangs there it does once per process; the data layer does it for every app.
        Aftermath.resume.removeIf { it.javaClass.name.startsWith(TickCore::class.java.name) }
        ReflectionHelpers.getStaticField<MutableMap<*, *>>(AttachHub::class.java, "hubs").clear()
        // The recorder of every app calls the one that was there before it: one chain through all apps of the round.
        Thread.setDefaultUncaughtExceptionHandler(null)
    }

    override fun getProvidedPackageNames(): Array<String> = emptyArray()

    override fun getShadows(): Collection<Map.Entry<String, String>> = emptyList()
}
