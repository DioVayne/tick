package nl.detussenpartij.tick.core.nav

/**
 * What [Dest.TASK] is opened with: the id of the task, and whether its reminder picker opens at once (the button
 * "Another time" of a notification).
 */
data class TaskArg(val id: String, val pickWhen: Boolean = false) {
    /** As the `arg` of [Navigator.open]. */
    val arg: String get() = if (pickWhen) id + WHEN else id

    companion object {
        private const val WHEN = "\u0000when"

        fun parse(arg: String?): TaskArg? = when {
            arg.isNullOrEmpty() -> null
            arg.endsWith(WHEN) -> arg.removeSuffix(WHEN).takeIf { it.isNotEmpty() }?.let { TaskArg(it, pickWhen = true) }
            else -> TaskArg(arg)
        }
    }
}
