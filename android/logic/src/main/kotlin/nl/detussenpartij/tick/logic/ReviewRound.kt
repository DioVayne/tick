package nl.detussenpartij.tick.logic

/** How long a task was not looked at, in the unit the card names it in. */
data class ReviewAge(val unit: Unit, val n: Long) {
    enum class Unit { DAYS, WEEKS, MONTHS }
}

/** What someone chose for a card of the round. */
enum class ReviewChoice { PLANNED, TOP, KEPT, DELETED }

/** The numbers of the summary: how often each choice was made. */
data class ReviewTally(val planned: Int = 0, val top: Int = 0, val deleted: Int = 0, val kept: Int = 0) {
    operator fun plus(choice: ReviewChoice): ReviewTally = when (choice) {
        ReviewChoice.PLANNED -> copy(planned = planned + 1)
        ReviewChoice.TOP -> copy(top = top + 1)
        ReviewChoice.DELETED -> copy(deleted = deleted + 1)
        ReviewChoice.KEPT -> copy(kept = kept + 1)
    }

    val total: Int get() = planned + top + deleted + kept
}

/**
 * A round of Tidy up (the Tickmanager), as `round` in public/manager.js: the tasks that were old when it started
 * ([ids], fixed from then on), the card it is at ([index]) and what was chosen so far. A value: every step gives the
 * next round, so it is easy to keep across a rotation.
 */
data class ReviewRound(val ids: List<String>, val index: Int = 0, val tally: ReviewTally = ReviewTally()) {
    /**
     * The round at the first card from here whose task is still open (`nextIndex` in `showCard`): a task that was
     * ticked or deleted somewhere else meanwhile is passed over without counting.
     */
    fun settle(openIds: Set<String>): ReviewRound = Review.nextIndex(ids, index, openIds).let { if (it == index) this else copy(index = it) }

    /** No card left: the summary. */
    val finished: Boolean get() = index >= ids.size

    /** The id of the task on the card, or null when the round is [finished]. */
    val current: String? get() = ids.getOrNull(index)

    /** After a choice for the card (`done` in manager.js): counted, and on to the next one. */
    fun chose(choice: ReviewChoice): ReviewRound = copy(index = index + 1, tally = tally + choice)

    companion object {
        /** The longest description a card shows before it is cut off. */
        const val EXCERPT = 140

        /** A round over [ids], or null when there is nothing old (`startRound`). */
        fun start(ids: List<String>): ReviewRound? = if (ids.isEmpty()) null else ReviewRound(ids)

        /** The age of a task as the card says it (`ageText`): days under two weeks, weeks under 60 days, then months. */
        fun age(days: Long): ReviewAge = when {
            days < 14 -> ReviewAge(ReviewAge.Unit.DAYS, days)
            days < 60 -> ReviewAge(ReviewAge.Unit.WEEKS, Math.floorDiv(days, 7L))
            else -> ReviewAge(ReviewAge.Unit.MONTHS, Math.floorDiv(days, 30L))
        }

        /** The description on a card: trimmed, at most [EXCERPT] characters and then "…"; null when there is none. */
        fun excerpt(description: String?): String? {
            val text = Js.trim(description.orEmpty())
            if (text.isEmpty()) return null
            return if (text.length > EXCERPT) text.substring(0, EXCERPT).trimEnd() + "…" else text
        }

        /** A typed number of days (`saveDays`): a whole number from 1 to 365, or null when it is not. */
        fun days(typed: String): Int? = typed.trim().takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.length <= 3 }?.toIntOrNull()?.takeIf { it in 1..365 }
    }
}
