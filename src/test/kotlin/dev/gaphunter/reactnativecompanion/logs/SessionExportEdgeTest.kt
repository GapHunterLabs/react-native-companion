package dev.gaphunter.reactnativecompanion.logs

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

/**
 * The exported file read the way its readers read it: a Markdown table a device name can't break, a log block no
 * line can close early, a result that never says "null", and JSON that stays valid whatever the log holds.
 */
class SessionExportEdgeTest {

    private val start = Instant.parse("2026-11-29T20:00:00Z")

    private fun summary(
        title: String = "Run iOS · QA phone",
        device: String? = "iPhone 15 Pro",
        appDirectory: String = "apps/mobile",
        endedAt: Instant? = start.plusSeconds(75),
        exitCode: Int? = 0,
    ) = SessionSummary(
        title = title, command = "npx react-native run-ios --udid X", appDirectory = appDirectory, packageManager = "npm",
        toolchain = "React Native CLI", device = device, envFile = null, startedAt = start, endedAt = endedAt, exitCode = exitCode,
        pluginVersion = "2026.1.0", ideVersion = "IntelliJ IDEA 2025.2", os = "Windows 10 10.0",
    )

    private fun md(s: SessionSummary, lines: List<String> = listOf("info ok")) =
        SessionExport.render(SessionExport.Format.MARKDOWN, s, lines.map { LogLine(it, false) }, 0, SecretMasker())

    private fun json(s: SessionSummary, lines: List<LogLine>) =
        SessionExport.render(SessionExport.Format.JSON, s, lines, 0, SecretMasker())

    private fun tableRows(markdown: String) = markdown.lines().filter { it.startsWith("| ") && !it.startsWith("| |") }

    /** Simulator names are the user's own: "QA | iPhone" must stay one cell. */
    @Test
    fun aPipeOrABacktickInAFieldDoesNotBreakTheTable() {
        val text = md(summary(title = "Run iOS · QA | iPhone", device = "QA | iPhone", appDirectory = "apps/`weird`"))
        for (row in tableRows(text)) {
            val unescaped = Regex("""(?<!\\)\|""").findAll(row).count()
            assertEquals("a table row has exactly 3 cell borders: $row", 3, unescaped)
        }
        assertTrue(text, text.contains("QA \\| iPhone"))
    }

    /** A log that holds both ``` and ~~~~ lines still sits in one block: the fence is longer than any run inside. */
    @Test
    fun noLogLineCanCloseTheBlockEarly() {
        val log = listOf("```", "~~~~", "~~~~~~", "````````", "after the fences")
        val text = md(summary(), log)
        val lines = text.lines()
        val open = lines.indexOfFirst { it.startsWith("```") || it.startsWith("~~~") }
        val fence = lines[open]
        val close = lines.indexOfLast { it == fence }
        assertTrue("one opening and one closing fence", close > open)
        assertEquals(log, lines.subList(open + 1, close))
        for (line in log) assertFalse("$line would close the block opened by $fence", line.trimEnd() == fence || (line.startsWith(fence) && line.all { it == fence[0] }))
    }

    /** A command that couldn't start ends without an exit code: the result says so, never "exit code null". */
    @Test
    fun aRunThatNeverStartedSaysSoInsteadOfNull() {
        val text = md(summary(exitCode = null))
        assertFalse(text, "null" in text)
        assertTrue(text, text.contains("| Result | failed to start |"))
        val root = JsonParser.parseString(json(summary(exitCode = null), emptyList())).asJsonObject
        assertFalse(root.has("exitCode"))
    }

    @Test
    fun durationsAtTheirBoundaries() {
        assertEquals("0 s", SessionExport.formatDuration(Duration.ZERO))
        assertEquals("59 s", SessionExport.formatDuration(Duration.ofSeconds(59)))
        assertEquals("1 min 0 s", SessionExport.formatDuration(Duration.ofSeconds(60)))
        assertEquals("62 min 5 s", SessionExport.formatDuration(Duration.ofSeconds(3725)))
        assertEquals("a clock that moved back is never negative", "0 s", SessionExport.formatDuration(Duration.ofSeconds(-30)))
        assertTrue(md(summary(endedAt = start.minusSeconds(10))).contains("| Duration | 0 s |"))
    }

    @Test
    fun jsonStaysValidWhateverTheLogHolds() {
        val odd = listOf(
            LogLine("quote \" backslash \\ tab \t end", false),
            LogLine("<script>alert(1)</script> & ampersand", true),
            LogLine("emoji ✅ ñ 中文", false),
            LogLine("control \u0001 bell \u0007", false),
            LogLine("", false),
        )
        val root = JsonParser.parseString(json(summary(), odd)).asJsonObject
        val texts = root.getAsJsonArray("lines").map { it.asJsonObject.get("text").asString }
        assertEquals(odd.map { it.text }, texts)
        assertEquals("stderr", root.getAsJsonArray("lines")[1].asJsonObject.get("stream").asString)
    }

    @Test
    fun anEmptySessionExportsCleanly() {
        val text = md(summary(), emptyList())
        assertTrue(text.trimEnd().endsWith("```"))
        assertEquals(0, JsonParser.parseString(json(summary(), emptyList())).asJsonObject.getAsJsonArray("lines").size())
    }

    @Test
    fun theSameSessionExportsTheSameBytes() {
        val lines = listOf("info a", "API_KEY=sup3rs3cret")
        assertEquals(md(summary(), lines), md(summary(), lines))
        val ll = lines.map { LogLine(it, false) }
        assertEquals(json(summary(), ll), json(summary(), ll))
    }
}
