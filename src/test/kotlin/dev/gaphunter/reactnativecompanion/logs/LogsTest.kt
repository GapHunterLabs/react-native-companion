package dev.gaphunter.reactnativecompanion.logs

import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant

class LogsTest {

    // ---- levels -----------------------------------------------------------------------------

    @Test
    fun `real error lines from each tool are errors`() {
        listOf(
            " ERROR  Error: Unable to resolve module ./Foo from App.tsx",
            "e: file:///C:/app/android/app/src/main/java/com/app/MainActivity.kt:12:5 Unresolved reference: foo",
            "FAILURE: Build failed with an exception.",
            "BUILD FAILED in 1m 2s",
            "** BUILD FAILED **",
            "E/ReactNativeJS( 1234): TypeError: undefined is not an object",
            "11-24 20:42:01.123  1234  1250 E AndroidRuntime: FATAL EXCEPTION: main",
            "TypeError: Cannot read properties of undefined (reading 'map')",
            "src/App.tsx(12,5): error TS2322: Type 'string' is not assignable to type 'number'.",
        ).forEach { assertEquals(it, LogLevel.ERROR, LogLevel.classify(it)) }
    }

    @Test
    fun `warnings are warnings and plain lines are info`() {
        listOf(
            " WARN  Require cycle: src/a.ts -> src/b.ts -> src/a.ts",
            "w: file:///C:/app/x.kt:3:1 'foo' is deprecated",
            "W/ReactNativeJS( 1234): Possible unhandled promise",
            "warning: no rule to process file",
        ).forEach { assertEquals(it, LogLevel.WARNING, LogLevel.classify(it)) }
        listOf("Starting Metro Bundler", "BUILD SUCCESSFUL in 41s", "› Opening on Android...", "Found 0 errors.", "", "info Installing the app...")
            .forEach { assertEquals(it, LogLevel.INFO, LogLevel.classify(it)) }
    }

    @Test
    fun `a filter combines the level and the text, case-insensitive and literal`() {
        val f = LogFilter(LogLevel.WARNING, "metro")
        assertTrue(f.accepts("ERROR Metro has crashed"))
        assertFalse(f.accepts("Starting Metro Bundler"))
        assertFalse(f.accepts("ERROR Gradle"))
        assertTrue("a regex character is plain text", LogFilter(text = "(").accepts("foo (bar)"))
        assertFalse(LogFilter().isActive)
        assertTrue(LogFilter(text = "x").isActive)
    }

    // ---- buffer -----------------------------------------------------------------------------

    @Test
    fun `chunks that split lines are put back together, per stream`() {
        val b = LogBuffer()
        assertTrue(b.append("Bundl", false).isEmpty())
        assertTrue(b.append("ERR pa", true).isEmpty())
        assertEquals(listOf(LogLine("Bundling 100%", false)), b.append("ing 100%\r\nnext", false))
        assertEquals(listOf(LogLine("ERR partial", true)), b.append("rtial\n", true))
        assertEquals(listOf(LogLine("next", false)), b.finish())
        assertTrue(b.finish().isEmpty())
        assertEquals(3, b.snapshot().size)
    }

    @Test
    fun `the buffer keeps the newest lines and counts the dropped ones`() {
        val b = LogBuffer(capacity = 3)
        b.append("1\n2\n3\n4\n5\n", false)
        assertEquals(listOf("3", "4", "5"), b.snapshot().map { it.text })
        assertEquals(2, b.dropped)
        b.clear()
        assertEquals(0, b.dropped)
        assertTrue(b.snapshot().isEmpty())
    }

    @Test
    fun `a runaway line is cut at the limit`() {
        val b = LogBuffer()
        val line = b.append("x".repeat(LogBuffer.MAX_LINE + 500) + "\n", false).single()
        assertEquals(LogBuffer.MAX_LINE, line.text.length)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a buffer needs room for a line`() {
        LogBuffer(0)
    }

    // ---- secrets ----------------------------------------------------------------------------

    @Test
    fun `known token shapes are masked`() {
        val m = SecretMasker()
        val samples = listOf(
            "AKIAABCDEFGHIJKLMNOP",
            "ghp_" + "a".repeat(36),
            "github_pat_" + "b".repeat(50),
            "AIza" + "c".repeat(35),
            "xoxb-1234567890-abcdefghij",
            "sk_live_" + "d".repeat(24),
            "npm_" + "e".repeat(36),
            "eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTY3ODkwIn0.dozjgNryP4J3jVmNHl0w5N_XgL0n3I9PlFUP0THsR8U",
        )
        samples.forEach { secret ->
            val out = m.mask("value: $secret end")
            assertFalse("$secret was not masked: $out", out.contains(secret))
            assertTrue(out.contains(SecretMasker.MASK))
        }
        assertEquals("Authorization: Bearer ${SecretMasker.MASK}", m.mask("Authorization: Bearer abcdefghijklmnop123"))
    }

    @Test
    fun `key value pairs keep the key and lose the value`() {
        val m = SecretMasker()
        assertEquals("API_KEY=${SecretMasker.MASK}", m.mask("API_KEY=sup3rs3cret"))
        assertEquals("\"password\": \"${SecretMasker.MASK}\"", m.mask("\"password\": \"hunter22\""))
        assertEquals("CLIENT_SECRET = ${SecretMasker.MASK}", m.mask("CLIENT_SECRET = abc123xyz"))
        assertEquals("https://deploy:${SecretMasker.MASK}@registry.example.com", m.mask("https://deploy:p4ss@registry.example.com"))
    }

    @Test
    fun `ordinary output is left alone`() {
        val m = SecretMasker()
        listOf(
            "Starting Metro Bundler on port 8081",
            "BUILD SUCCESSFUL in 41s",
            "info Installing the app on R58RA0HDETE",
            "http://localhost:8081/index.bundle?platform=android",
            "tokens: 12",
        ).forEach { assertEquals(it, m.mask(it)) }
    }

    @Test
    fun `secret values of the selected env file are masked in any shape, others are not read`() {
        val dir = Files.createTempDirectory("rnc-mask").toFile()
        try {
            File(dir, ".env.staging").writeText(
                "# comment\nAPI_URL=https://staging.example.com\nSENTRY_AUTH_TOKEN=\"abcdef123456\"\nexport PAYMENTS_SECRET=zyx987654\nSHORT_TOKEN=abc\n",
            )
            val secrets = SecretMasker.secretsFromEnvFile(dir, ".env.staging")
            assertEquals(listOf("abcdef123456", "zyx987654"), secrets)
            val m = SecretMasker(secrets)
            assertEquals("config {sentry: ${SecretMasker.MASK}}", m.mask("config {sentry: abcdef123456}"))
            assertEquals("loaded https://staging.example.com", m.mask("loaded https://staging.example.com"))
            assertTrue(SecretMasker.secretsFromEnvFile(dir, "../.env.staging").isEmpty())
            assertTrue(SecretMasker.secretsFromEnvFile(dir, null).isEmpty())
            assertTrue(SecretMasker.secretsFromEnvFile(dir, ".env.missing").isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `a value that contains another known value is masked whole`() {
        val m = SecretMasker(listOf("abcdef", "abcdef-longer-secret"))
        assertEquals("x ${SecretMasker.MASK} y", m.mask("x abcdef-longer-secret y"))
    }

    // ---- export -----------------------------------------------------------------------------

    private val summary = SessionSummary(
        title = "Run Android · SM A325M",
        command = "npx expo run:android --device R58RA0HDETE",
        appDirectory = "apps/mobile",
        packageManager = "npm",
        toolchain = "Expo",
        device = "SM A325M (R58RA0HDETE)",
        envFile = ".env.staging",
        startedAt = Instant.parse("2026-11-24T20:00:00Z"),
        endedAt = Instant.parse("2026-11-24T20:03:12Z"),
        exitCode = 0,
        pluginVersion = "2026.1.0",
        ideVersion = "IntelliJ IDEA 2025.2.6",
        os = "Windows 10 10.0",
    )
    private val lines = listOf(LogLine("info API_KEY=sup3rs3cret", false), LogLine("BUILD SUCCESSFUL", false), LogLine(" ERROR boom", true))

    @Test
    fun `markdown export masks secrets and says so`() {
        val md = SessionExport.render(SessionExport.Format.MARKDOWN, summary, lines, 0, SecretMasker())
        assertFalse(md.contains("sup3rs3cret"))
        assertTrue(md.contains("API_KEY=${SecretMasker.MASK}"))
        assertTrue(md.contains("| Duration | 3 min 12 s |"))
        assertTrue(md.contains("finished (exit code 0)"))
        assertTrue(md.contains("`.env.staging` (values not included)"))
        assertTrue(md.contains("Review the file before sharing it"))
        assertFalse(md.contains("aren't included"))
    }

    @Test
    fun `markdown export notes dropped lines and survives fences in the log`() {
        val md = SessionExport.render(SessionExport.Format.MARKDOWN, summary.copy(endedAt = null, exitCode = null), listOf(LogLine("```", false)), 42, SecretMasker())
        assertTrue(md.contains("The first 42 lines aren't included"))
        assertTrue(md.contains("still running"))
        assertTrue(md.contains("~~~~"))
    }

    @Test
    fun `json export is valid, masked, and keeps levels and streams`() {
        val json = SessionExport.render(SessionExport.Format.JSON, summary.copy(exitCode = 1), lines, 3, SecretMasker())
        val root = JsonParser.parseString(json).asJsonObject
        assertEquals(1, root.get("exitCode").asInt)
        assertEquals(3, root.get("droppedLines").asLong)
        assertTrue(root.get("secretsMasked").asBoolean)
        val arr = root.getAsJsonArray("lines")
        assertEquals("info API_KEY=${SecretMasker.MASK}", arr[0].asJsonObject.get("text").asString)
        assertEquals("error", arr[2].asJsonObject.get("level").asString)
        assertEquals("stderr", arr[2].asJsonObject.get("stream").asString)
        assertFalse(json.contains("sup3rs3cret"))
    }

    @Test
    fun `a secret in the command line or device label is masked too`() {
        val s = summary.copy(command = "npx expo start --token=abcdefghij123")
        val md = SessionExport.render(SessionExport.Format.MARKDOWN, s, emptyList(), 0, SecretMasker())
        assertFalse(md.contains("abcdefghij123"))
    }

    // ---- file links -------------------------------------------------------------------------

    @Test
    fun `references from each tool are found with line and column`() {
        fun one(text: String) = FileLinkFinder.find(text).single()
        one("Error: Unable to resolve module (src/App.tsx:12:5)").let {
            assertEquals("src/App.tsx", it.path); assertEquals(12, it.line); assertEquals(5, it.column)
        }
        one("e: file:///C:/app/android/app/src/main/java/com/app/MainActivity.kt:12:5 Unresolved").let {
            assertEquals("/C:/app/android/app/src/main/java/com/app/MainActivity.kt", it.path)
        }
        one("e: file:///Users/me/app/android/x.kt:3:1 foo").let { assertEquals("/Users/me/app/android/x.kt", it.path) }
        one("C:\\app\\android\\app\\src\\main\\java\\com\\app\\MainApplication.java:31: error: cannot find symbol").let {
            assertEquals("C:\\app\\android\\app\\src\\main\\java\\com\\app\\MainApplication.java", it.path); assertNull(it.column)
        }
        one("/Users/me/app/ios/App/AppDelegate.mm:12:5: error: use of undeclared identifier").let { assertEquals(12, it.line) }
        one("src/App.tsx(12,5): error TS2322").let { assertEquals("src/App.tsx", it.path); assertEquals(5, it.column) }
        one("    at render (node_modules/react-native/index.js:120:14)").let { assertEquals(120, it.line) }
    }

    @Test
    fun `things that only look like references are not links`() {
        listOf(
            "Starting Metro Bundler on localhost:8081",
            "Took 12:30:45",
            "http://localhost:8081/index.bundle?platform=android:12",
            "version 1.2.3:4",
            "App.tsx:0:1",
            "",
        ).forEach { assertTrue(it, FileLinkFinder.find(it).isEmpty()) }
    }

    @Test
    fun `the link starts at the path, not at file colon slash slash`() {
        val text = "e: file:///C:/a/b.kt:1:2"
        val m = FileLinkFinder.find(text).single()
        assertEquals("/C:/a/b.kt:1:2", text.substring(m.start, m.end))
    }

    // ---- saved filters ----------------------------------------------------------------------

    @Test
    fun `saved filters round-trip and bad ones are refused`() {
        val saved = SavedFilter("Metro errors", LogFilter(LogLevel.ERROR, "metro"))
        assertEquals(saved, SavedFilters.decode(SavedFilters.encode(saved)))
        assertNull(SavedFilters.decode("garbage"))
        assertNull(SavedFilters.decode("a\u001FNOPE\u001Fb"))
        assertNull(SavedFilters.decode(" \u001FERROR\u001Fb"))
        listOf(
            SavedFilter("", LogFilter()),
            SavedFilter("x".repeat(SavedFilters.MAX_NAME + 1), LogFilter()),
            SavedFilter("tab\there", LogFilter()),
            SavedFilter("ok", LogFilter(text = "line\nbreak")),
            SavedFilter("ok", LogFilter(text = "y".repeat(LogFilter.MAX_TEXT + 1))),
        ).forEach {
            try {
                SavedFilters.encode(it)
                throw AssertionError("accepted $it")
            } catch (e: SavedFilters.InvalidFilter) {
                // expected
            }
        }
    }

    @Test
    fun `saving replaces by name and keeps the newest`() {
        val list = (1..SavedFilters.MAX_SAVED).map { SavedFilter("f$it", LogFilter()) }
        val replaced = SavedFilters.upsert(list, SavedFilter("F3", LogFilter(LogLevel.ERROR)))
        assertEquals(SavedFilters.MAX_SAVED, replaced.size)
        assertEquals("F3", replaced.last().name)
        val grown = SavedFilters.upsert(list, SavedFilter("new", LogFilter()))
        assertEquals(SavedFilters.MAX_SAVED, grown.size)
        assertEquals("f2", grown.first().name)
    }
}
