package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * The log buffer at its edges: the exact line and capacity limits, a cut that falls inside an emoji, clearing in the
 * middle of a line, and what each call hands back.
 */
class LogBufferEdgeTest {

    @Test
    fun aLineAtTheLimitIsKeptWholeAndOneOverIsCut() {
        val b = LogBuffer()
        b.append("x".repeat(LogBuffer.MAX_LINE) + "\n" + "y".repeat(LogBuffer.MAX_LINE + 1) + "\n", stderr = false)
        val lines = b.snapshot().map { it.text }
        assertEquals(LogBuffer.MAX_LINE, lines[0].length)
        assertEquals(LogBuffer.MAX_LINE, lines[1].length)
    }

    /**
     * An emoji is two UTF-16 units. A cut between them would leave half a character, which an exported file shows as
     * "?" or "\ud83d": the cut never splits a pair.
     */
    @Test
    fun theCutNeverSplitsAnEmoji() {
        val b = LogBuffer()
        b.append("a".repeat(LogBuffer.MAX_LINE - 1) + "🐞tail\n", stderr = false)
        val text = b.snapshot().single().text
        assertTrue(text.length <= LogBuffer.MAX_LINE)
        assertFalse("ends with half a character", Character.isHighSurrogate(text.last()))
        assertTrue("every surrogate has its pair", text.indices.all { i ->
            val c = text[i]
            when {
                Character.isHighSurrogate(c) -> i + 1 < text.length && Character.isLowSurrogate(text[i + 1])
                Character.isLowSurrogate(c) -> i > 0 && Character.isHighSurrogate(text[i - 1])
                else -> true
            }
        })
    }

    @Test
    fun aCutLineKeepsNothingAfterTheCharacterThatDidntFit() {
        val b = LogBuffer()
        b.append("a".repeat(LogBuffer.MAX_LINE - 1) + "🐞tail\nnext\n", stderr = false)
        assertEquals(listOf("a".repeat(LogBuffer.MAX_LINE - 1), "next"), b.snapshot().map { it.text })
    }

    @Test
    fun anEmojiThatFitsExactlyIsKeptWhole() {
        val b = LogBuffer()
        b.append("a".repeat(LogBuffer.MAX_LINE - 2) + "🐞\n", stderr = false)
        val text = b.snapshot().single().text
        assertEquals(LogBuffer.MAX_LINE, text.length)
        assertTrue(text.endsWith("🐞"))
    }

    @Test
    fun anEmojiSplitBetweenTwoChunksIsJoinedAndAnOrphanHalfIsDropped() {
        val b = LogBuffer()
        val bug = "🐞"
        b.append("x" + bug[0], stderr = false)
        b.append(bug[1] + "y\n", stderr = false)
        b.append("z" + bug[1] + "w\n", stderr = false)
        assertEquals(listOf("x🐞y", "zw"), b.snapshot().map { it.text })
    }

    @Test
    fun capacityMustBePositiveAndOneKeepsTheLastLine() {
        for (capacity in listOf(0, -1)) {
            try {
                LogBuffer(capacity)
                fail("capacity $capacity was accepted")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message, e.message!!.contains("capacity"))
            }
        }
        val one = LogBuffer(capacity = 1)
        one.append("a\nb\nc\n", stderr = false)
        assertEquals(listOf("c"), one.snapshot().map { it.text })
        assertEquals(2L, one.dropped)
    }

    @Test
    fun clearDropsAHalfLineAndResetsTheCount() {
        val b = LogBuffer(capacity = 2)
        b.append("1\n2\n3\nhalf", stderr = false)
        assertEquals(1L, b.dropped)
        b.clear()
        b.append(" line\n", stderr = false)
        assertEquals("the half line before Clear doesn't come back", listOf(" line"), b.snapshot().map { it.text })
        assertEquals(0L, b.dropped)
    }

    @Test
    fun emptyChunksAndBareNewlines() {
        val b = LogBuffer()
        assertEquals(emptyList<LogLine>(), b.append("", stderr = false))
        assertEquals(listOf(""), b.append("\n", stderr = false).map { it.text })
        assertEquals(listOf("", ""), b.append("\r\n\n", stderr = true).map { it.text })
        assertEquals(3, b.snapshot().size)
    }

    @Test
    fun finishFlushesBothStreamsAndAppendReturnsWhatItCompleted() {
        val b = LogBuffer()
        assertEquals(listOf("first"), b.append("first\nsec", stderr = false).map { it.text })
        b.append("err half", stderr = true)
        val flushed = b.finish()
        assertEquals(listOf("sec" to false, "err half" to true), flushed.map { it.text to it.stderr })
        assertEquals(emptyList<LogLine>(), b.finish())
    }

    @Test
    fun aSnapshotIsACopy() {
        val b = LogBuffer()
        b.append("a\n", stderr = false)
        val before = b.snapshot()
        b.append("b\n", stderr = false)
        assertEquals(listOf("a"), before.map { it.text })
        assertEquals(listOf("a", "b"), b.snapshot().map { it.text })
    }
}
