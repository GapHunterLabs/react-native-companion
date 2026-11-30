package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Saved filters as stored in the project's settings: every level and awkward text round-trips, the limits are
 * inclusive, malformed stored values are skipped, and saving keeps a predictable order.
 */
class SavedFiltersEdgeTest {

    private val sep = "\u001F"

    @Test
    fun everyLevelAndAwkwardTextRoundTrip() {
        val texts = listOf("", "  spaced  ", "ñandú", "🐞 bug", "say \"hi\"", "C:\\app\\x.kt", "(src/[id].tsx", "%PATH%")
        for (level in LogLevel.entries) for (text in texts) {
            val saved = SavedFilter("f", LogFilter(level, text))
            assertEquals("$level [$text]", saved, SavedFilters.decode(SavedFilters.encode(saved)))
        }
    }

    @Test
    fun theLimitsAreInclusive() {
        val longest = SavedFilter("n".repeat(SavedFilters.MAX_NAME), LogFilter(LogLevel.WARNING, "t".repeat(LogFilter.MAX_TEXT)))
        assertEquals(longest, SavedFilters.decode(SavedFilters.encode(longest)))
        val emoji = SavedFilter("🐞".repeat(SavedFilters.MAX_NAME / 2), LogFilter())
        assertEquals("an emoji counts as two characters", emoji, SavedFilters.decode(SavedFilters.encode(emoji)))
    }

    @Test
    fun malformedStoredValuesAreSkipped() {
        for (value in listOf(
            "",
            "only-name",
            "a${sep}ERROR",
            "a${sep}ERROR${sep}b${sep}extra",
            "a${sep}error${sep}b", // the level is stored by its exact name
            "a${sep}${sep}b",
            "${sep}ERROR${sep}b",
            "a${sep}ERROR${sep}" + "y".repeat(LogFilter.MAX_TEXT + 1),
            "a${sep}ERROR${sep}line\nbreak",
        )) {
            assertNull(value.replace(sep, "<US>").replace("\n", "<LF>"), SavedFilters.decode(value))
        }
    }

    @Test
    fun saveMovesTheReplacedFilterLastAndKeepsTheOthersInOrder() {
        val list = listOf("a", "b", "c").map { SavedFilter(it, LogFilter()) }
        val after = SavedFilters.upsert(list, SavedFilter("B", LogFilter(LogLevel.ERROR)))
        assertEquals(listOf("a", "c", "B"), after.map { it.name })
        assertEquals(LogLevel.ERROR, after.last().filter.minimum)
    }

    @Test
    fun overTheLimitTheOldestGoesFirst() {
        val full = (1..SavedFilters.MAX_SAVED).map { SavedFilter("f$it", LogFilter()) }
        val after = SavedFilters.upsert(full, SavedFilter("new", LogFilter()))
        assertEquals((2..SavedFilters.MAX_SAVED).map { "f$it" } + "new", after.map { it.name })
    }

    /** An older version or a hand-edited settings file can hold more than the limit: saving trims it. */
    @Test
    fun aStoredListOverTheLimitIsTrimmedOnTheNextSave() {
        val tooMany = (1..SavedFilters.MAX_SAVED + 5).map { SavedFilter("f$it", LogFilter()) }
        val after = SavedFilters.upsert(tooMany, SavedFilter("new", LogFilter()))
        assertEquals(SavedFilters.MAX_SAVED, after.size)
        assertEquals("new", after.last().name)
        assertEquals("f7", after.first().name)
    }
}
