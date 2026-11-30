package dev.gaphunter.reactnativecompanion.logs

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The masker as an attacker of the export would read it: every test asserts that no fragment of the secret survives,
 * not only that a mask appears. The export masks one console line at a time, so multi-line secrets are tested through
 * [SessionExport.render], the way they leave the IDE.
 */
class SecretMaskerLeakTest {
    private lateinit var dir: File
    private val m = SecretMasker()

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("rnc-leak-").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun leaks(masked: String, vararg fragments: String) = fragments.filter { it in masked }

    @Test
    fun aQuotedPasswordWithSpacesIsMaskedWhole() {
        val out = m.mask("""{"password": "correct horse battery staple"}""")
        assertEquals(out, emptyList<String>(), leaks(out, "correct", "horse", "battery", "staple"))
    }

    @Test
    fun aPasswordWithCommasSemicolonsAndQuotesIsMaskedWhole() {
        for ((line, parts) in listOf(
            "DB_PASSWORD=abc,def;ghi" to arrayOf("abc", "def", "ghi"),
            "password='p4ss;w0rd'" to arrayOf("p4ss", "w0rd"),
            """{"password":"a\"bcdefg"}""" to arrayOf("bcdefg"),
        )) {
            val out = m.mask(line)
            assertEquals("$line -> $out", emptyList<String>(), leaks(out, *parts))
        }
    }

    @Test
    fun basicAuthorizationIsMasked() {
        val out = m.mask("Authorization: Basic dXNlcjpodW50ZXIyMg==")
        assertFalse(out, "dXNlcjpodW50ZXIyMg" in out)
    }

    @Test
    fun keysThatNameACredentialWithoutTheWordSecretAreMasked() {
        for (line in listOf("AUTH_HEADER=Zx81kQ2mP0", "credentials=Zx81kQ2mP0", "SIGNING_KEY=Zx81kQ2mP0", "KEYSTORE_PASS=Zx81kQ2mP0")) {
            assertFalse("$line -> ${m.mask(line)}", "Zx81kQ2mP0" in m.mask(line))
        }
    }

    @Test
    fun ordinaryQuotedValuesAndClosingBracketsStayReadable() {
        assertEquals("""{"name": "two words", "port": 8081}""", m.mask("""{"name": "two words", "port": 8081}"""))
        assertEquals("config {apiKey: ${SecretMasker.MASK}}", m.mask("config {apiKey: Zx81kQ2mP0ab}"))
        assertEquals("tokens: 12", m.mask("tokens: 12"))
        assertEquals("Authorization: Basic ${SecretMasker.MASK}", m.mask("Authorization: Basic dXNlcjpodW50ZXIyMg=="))
        assertEquals("Basic setup complete", m.mask("Basic setup complete"))
    }

    @Test
    fun maskingLinesTwiceChangesNothingAndLinesAfterTheKeyAreBack() {
        val lines = listOf("before API_KEY=abc123", "-----BEGIN RSA PRIVATE KEY-----", "MIIEvQIBADANBgkqhkiG9w0BAQEF", "-----END RSA PRIVATE KEY-----", "after")
        val once = m.maskLines(lines)
        assertEquals(listOf("before API_KEY=${SecretMasker.MASK}", "-----BEGIN RSA PRIVATE KEY-----", SecretMasker.MASK,
            SecretMasker.MASK + "-----END RSA PRIVATE KEY-----", "after"), once)
        assertEquals(once, m.maskLines(once))
    }

    @Test
    fun maskingTwiceChangesNothing() {
        for (line in listOf("API_KEY=sup3rs3cret", "Authorization: Bearer abcdefghijklmnop123", "https://u:p4ss@host/x")) {
            val once = m.mask(line)
            assertEquals(line, once, m.mask(once))
        }
    }

    @Test
    fun knownValuesAreMatchedLiterallyNotAsPatterns() {
        val k = SecretMasker(listOf("a.b*c+(d)"))
        assertEquals("x ${SecretMasker.MASK} y", k.mask("x a.b*c+(d) y"))
        assertEquals("aXbbbc+d", k.mask("aXbbbc+d"))
    }

    @Test
    fun aPrivateKeyOnSeveralLinesLeavesNoBodyLineInTheExport() {
        val body = listOf("MIIEvQIBADANBgkqhkiG9w0BAQEFAASCBKcwggSjAgEAAoIBAQC7", "kq2mZp7Lc4dW1Tt9QxV8rN3bH6yF0gJ5sA2eR9uI4oP7lK1jM8nB")
        val lines = (listOf("-----BEGIN PRIVATE KEY-----") + body + "-----END PRIVATE KEY-----").map { LogLine(it, false) }
        val summary = SessionSummary(
            title = "t", command = "c", appDirectory = ".", packageManager = "npm", toolchain = "Expo", device = null, envFile = null,
            startedAt = java.time.Instant.EPOCH, endedAt = null, exitCode = null, pluginVersion = "x", ideVersion = "x", os = "x",
        )
        for (format in SessionExport.Format.entries) {
            val out = SessionExport.render(format, summary, lines, 0, m)
            assertEquals(format.name, emptyList<String>(), leaks(out, *body.toTypedArray()))
        }
    }

    @Test
    fun anEnvValueWithAnInlineCommentIsMaskedWhereTheAppPrintsIt() {
        File(dir, ".env").writeText("API_KEY=Zx81kQ2mP0ab # rotated in May\n")
        val k = SecretMasker(SecretMasker.secretsFromEnvFile(dir, ".env"))
        assertFalse(k.mask("config loaded {apiKey: Zx81kQ2mP0ab}").contains("Zx81kQ2mP0ab"))
    }

    @Test
    fun envFilesWithCrlfABomAndExportAreRead() {
        File(dir, ".env").writeText("\uFEFFAPI_KEY=Zx81kQ2mP0ab\r\nexport SENTRY_AUTH_TOKEN=Q9w8E7r6T5y4\r\n")
        assertEquals(listOf("Zx81kQ2mP0ab", "Q9w8E7r6T5y4"), SecretMasker.secretsFromEnvFile(dir, ".env"))
    }

    @Test
    fun anEnvFileOverTheSizeLimitIsNotRead() {
        val line = "API_KEY=Zx81kQ2mP0ab\n"
        File(dir, ".env").writeText(line + "#".repeat(1_000_000 - line.length) + "\n")
        assertTrue(SecretMasker.secretsFromEnvFile(dir, ".env").isEmpty())
        File(dir, ".env").writeText(line + "#".repeat(1_000_000 - line.length - 1) + "\n")
        assertEquals(listOf("Zx81kQ2mP0ab"), SecretMasker.secretsFromEnvFile(dir, ".env"))
    }

    @Test
    fun aFullBufferWithManyKnownValuesExportsInSeconds() {
        val secrets = (1..50).map { "Secret${it}Zx81kQ2mP0" }
        val k = SecretMasker(secrets)
        val lines = (0 until LogBuffer.DEFAULT_CAPACITY).map { "line $it uses ${secrets[it % 50]} and API_KEY=v$it" }
        val started = System.nanoTime()
        val out = lines.map { k.mask(it) }
        val ms = (System.nanoTime() - started) / 1_000_000
        assertTrue(out.none { line -> secrets.any { it in line } })
        assertTrue("took $ms ms", ms < 10_000)
    }
}
