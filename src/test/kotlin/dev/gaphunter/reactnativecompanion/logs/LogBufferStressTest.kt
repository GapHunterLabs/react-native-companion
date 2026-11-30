package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Output a real build can produce: hundreds of thousands of lines, two reader threads at once, a runaway line with no
 * newline, `\r\n` split between chunks. Budgets are generous (a busy i3 laptop runs these) and only catch an order of
 * magnitude, such as an accidental quadratic copy.
 */
class LogBufferStressTest {

    @Test
    fun aHundredThousandLinesKeepTheLastCapacityAndCountTheRest() {
        val buffer = LogBuffer()
        val started = System.nanoTime()
        val chunk = StringBuilder()
        for (i in 0 until 100_000) {
            chunk.append("BUILD line ").append(i).append('\n')
            if (chunk.length > 4_000) {
                buffer.append(chunk.toString(), stderr = false)
                chunk.setLength(0)
            }
        }
        buffer.append(chunk.toString(), stderr = false)
        val ms = (System.nanoTime() - started) / 1_000_000
        val lines = buffer.snapshot()
        assertEquals(LogBuffer.DEFAULT_CAPACITY, lines.size)
        assertEquals(100_000L - LogBuffer.DEFAULT_CAPACITY, buffer.dropped)
        assertEquals("BUILD line 80000", lines.first().text)
        assertEquals("BUILD line 99999", lines.last().text)
        assertTrue("took $ms ms", ms < 5_000)
    }

    @Test
    fun twoStreamsAtOnceLoseNoLineAndKeepEachStreamInOrder() {
        val buffer = LogBuffer(capacity = 200_000)
        val pool = Executors.newFixedThreadPool(2)
        val go = CountDownLatch(1)
        for (stderr in listOf(false, true)) {
            pool.submit {
                go.await()
                // Chunks that end mid-line, as a pipe delivers them.
                val text = (0 until 50_000).joinToString("") { "${if (stderr) "err" else "out"} $it\n" }
                text.chunked(777).forEach { buffer.append(it, stderr) }
            }
        }
        go.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(60, TimeUnit.SECONDS))
        val lines = buffer.snapshot()
        assertEquals(100_000, lines.size)
        assertEquals(0L, buffer.dropped)
        for (stderr in listOf(false, true)) {
            val mine = lines.filter { it.stderr == stderr }.map { it.text }
            assertEquals((0 until 50_000).map { "${if (stderr) "err" else "out"} $it" }, mine)
        }
    }

    @Test
    fun aRunawayLineWithoutANewlineStaysCapped() {
        val buffer = LogBuffer()
        val mb = "x".repeat(1_000_000)
        repeat(10) { buffer.append(mb, stderr = false) }
        assertEquals("nothing completed yet", 0, buffer.snapshot().size)
        buffer.append("\nnext\n", stderr = false)
        val lines = buffer.snapshot()
        assertEquals(LogBuffer.MAX_LINE, lines[0].text.length)
        assertEquals("next", lines[1].text)
    }

    @Test
    fun crlfSplitBetweenChunksIsOneLineEnding() {
        val buffer = LogBuffer()
        buffer.append("first\r", stderr = false)
        buffer.append("\nsecond\r\n", stderr = false)
        assertEquals(listOf("first", "second"), buffer.snapshot().map { it.text })
    }

    @Test
    fun theLastLineWithoutANewlineIsKeptWhenTheProcessEnds() {
        val buffer = LogBuffer(capacity = 3)
        buffer.append("a\nb\nc\nd\ntail", stderr = false)
        buffer.finish()
        assertEquals(listOf("c", "d", "tail"), buffer.snapshot().map { it.text })
        assertEquals(2L, buffer.dropped)
    }
}
