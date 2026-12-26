package nl.detussenpartij.tick.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nl.detussenpartij.tick.core.nav.Navigator

/**
 * A place in the app that the back stack can hold. Every kind is `@Serializable`, so the stack survives a rotation
 * and the system stopping the app in the background. Give a new kind a `@SerialName` and never change it.
 */
@Serializable
sealed interface Screen {
    /**
     * A screen contributed by a feature ([nl.detussenpartij.tick.core.feature.Destination]), by its id; [arg] is
     * passed to its content (a task id, a list id).
     */
    @Serializable
    @SerialName("destination")
    data class Destination(val id: String, val arg: String? = null) : Screen
}

/**
 * The app's navigation: a list of screens with the current one on top. No navigation library: screens are plain
 * values, the shell draws the top one and the system's back gesture pops it ([Shell]).
 *
 * It is Compose state: reading [current] or [canGoBack] in a composable redraws it when the stack changes.
 */
@Stable
class BackStack(screens: List<Screen>) : Navigator {
    constructor(start: Screen) : this(listOf(start))

    private val stack = mutableStateListOf<Screen>().apply {
        require(screens.isNotEmpty()) { "a back stack starts with a screen" }
        addAll(screens)
    }

    /** The screen on top: the one the user sees. */
    val current: Screen get() = stack.last()

    /** Is there a screen to go back to? When not, back leaves the app. */
    val canGoBack: Boolean get() = stack.size > 1

    /** The whole stack, the start screen first. */
    val screens: List<Screen> get() = stack.toList()

    /**
     * Open [screen] on top of the current one. Opening the screen that is already on top does nothing. The stack is
     * part of the state the system keeps of the app, which has a limit: past [MAX] screens the oldest one after the
     * start screen goes.
     */
    fun push(screen: Screen) {
        if (screen == current) return
        stack.add(screen)
        while (stack.size > MAX) stack.removeAt(1)
    }

    /** Go back one screen; false (and nothing happens) on the start screen. */
    fun pop(): Boolean {
        if (!canGoBack) return false
        stack.removeAt(stack.lastIndex)
        return true
    }

    /** Go back until [screen] is on top; false (and nothing happens) when it is not in the stack. */
    fun popTo(screen: Screen): Boolean {
        val at = stack.lastIndexOf(screen)
        if (at < 0) return false
        while (stack.lastIndex > at) stack.removeAt(stack.lastIndex)
        return true
    }

    /** Go to another main screen (the bottom bar): [screen] becomes the start screen and everything on top closes. */
    fun switchTo(screen: Screen) {
        if (stack.size == 1 && current == screen) return
        stack.clear()
        stack.add(screen)
    }

    /** Exactly these screens, the start screen first; when it is so already nothing changes. */
    fun show(screens: List<Screen>) {
        require(screens.isNotEmpty()) { "a back stack starts with a screen" }
        if (stack.toList() == screens) return
        stack.clear()
        stack.addAll(screens.takeLast(MAX))
    }

    override fun open(id: String, arg: String?) = push(Screen.Destination(id, arg))
    override fun back(): Boolean = pop()

    /** The screen that was opened last of those; never the only one left. No screen stands twice in a row afterwards. */
    override fun close(id: String, arg: String?): Boolean {
        val at = stack.lastIndexOf(Screen.Destination(id, arg))
        if (at < 0 || !canGoBack) return false
        stack.removeAt(at)
        if (at in 1..stack.lastIndex && stack[at - 1] == stack[at]) stack.removeAt(at)
        return true
    }

    /** No screen stands twice in a row afterwards, and when nothing is left the stack starts at [id] without an argument. */
    override fun replace(id: String, arg: String?, to: String?) {
        val old = Screen.Destination(id, arg)
        if (old !in stack) return
        val next = stack.mapNotNull { if (it == old) to?.let { now -> Screen.Destination(id, now) } else it }
        val tidy = next.filterIndexed { i, screen -> i == 0 || next[i - 1] != screen }.ifEmpty { listOf(Screen.Destination(id)) }
        stack.clear()
        stack.addAll(tidy)
    }

    companion object {
        /** More screens than anyone goes back through. */
        const val MAX = 50

        private val json = Json { ignoreUnknownKeys = true }

        /** The stack as text and back. */
        fun encode(stack: BackStack): String = json.encodeToString(stack.screens)

        /** Null when [saved] cannot be read, for example a screen from an older version that no longer exists. */
        fun decode(saved: String): BackStack? =
            runCatching { json.decodeFromString<List<Screen>>(saved) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let(::BackStack)

        val Saver: Saver<BackStack, String> = Saver(save = { encode(it) }, restore = { decode(it) })
    }
}

/** The back stack of this screen of the app, starting at [start] and kept across rotation and process death. */
@Composable
fun rememberBackStack(start: Screen): BackStack = rememberSaveable(saver = BackStack.Saver) { BackStack(start) }
