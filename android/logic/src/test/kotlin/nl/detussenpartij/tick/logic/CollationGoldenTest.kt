package nl.detussenpartij.tick.logic

import org.junit.Test

/** [Collation] against `Intl.Collator` and `localeCompare` (golden/collation.json). */
class CollationGoldenTest {
    private val golden = Golden.load("collation")

    /** Two texts on the three levels: sensitivity 'base', 'accent' and 'variant'. */
    @Test fun pairs() = golden.each("pairs") { c ->
        val a = c.string("a")
        val b = c.string("b")
        c.expect(listOf(Collation.compareBase(a, b), Collation.compareAccent(a, b), Collation.compare(a, b)))
    }

    /** The same the other way round: the opposite. */
    @Test fun `pairs the other way round`() = golden.each("pairs") { c ->
        val a = c.string("a")
        val b = c.string("b")
        c.expect(listOf(-Collation.compareBase(b, a), -Collation.compareAccent(b, a), -Collation.compare(b, a)))
    }

    /** A whole list sorted with each level (a stable sort): where every text ends up. */
    @Test fun sorts() = golden.each("sorts") { c ->
        val list = c.strings("list")
        fun order(compare: (String, String) -> Int) = list.indices.sortedWith { i, j -> compare(list[i], list[j]) }
        c.expect(mapOf("base" to order(Collation::compareBase), "accent" to order(Collation::compareAccent), "variant" to order(Collation::compare)))
    }
}
