package dev.gaphunter.reactnativecompanion.presets

import dev.gaphunter.reactnativecompanion.runner.Action
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class TeamPresetsTest {
    private lateinit var root: File

    @Before
    fun create() {
        root = Files.createTempDirectory("rnc-presets").toFile()
        File(root, "apps/mobile").mkdirs()
    }

    @After
    fun delete() {
        root.deleteRecursively()
    }

    private fun fails(json: String, expected: String) {
        try {
            TeamPresets.parse(json, root)
            fail("accepted: $json")
        } catch (e: TeamPresets.InvalidPresets) {
            assertTrue("'${e.message}' should mention '$expected'", e.message!!.contains(expected))
        }
    }

    private fun one(preset: String) = """{"version": 1, "presets": [$preset]}"""

    @Test
    fun `a full valid file`() {
        val presets = TeamPresets.parse(
            """
            {
              "version": 1,
              "presets": [
                {"name": "Staging on device", "action": "release-android", "app": "apps/mobile", "env": ".env.staging",
                 "installRelease": true, "args": ["--active-arch-only"]},
                {"name": "Dev client", "action": "start", "app": "apps/mobile/", "devClient": true, "clearCache": true, "port": 8082}
              ]
            }
            """.trimIndent(),
            root,
        )
        assertEquals(2, presets.size)
        assertEquals(Action.RELEASE_ANDROID, presets[0].action)
        assertEquals(".env.staging", presets[0].env)
        assertTrue(presets[0].options.installRelease)
        assertEquals(listOf("--active-arch-only"), presets[0].options.extraArgs)
        assertEquals("apps/mobile", presets[1].app)
        assertEquals(8082, presets[1].options.port)
        assertTrue(presets[1].options.devClient && presets[1].options.clearCache)
    }

    @Test
    fun `an absent file is no presets, not an error`() {
        assertTrue(TeamPresets.load(root).isEmpty())
    }

    @Test
    fun `the file's shape is checked`() {
        fails("not json", "isn't valid JSON")
        fails("[]", "must be a JSON object")
        fails("""{"presets": []}""", "\"version\" must be 1")
        fails("""{"version": 2, "presets": []}""", "\"version\" must be 1")
        fails("""{"version": 1.5, "presets": []}""", "\"version\" must be 1")
        fails("""{"version": 1}""", "\"presets\" must be an array")
        fails("""{"version": 1, "presets": {}}""", "\"presets\" must be an array")
        fails("""{"version": 1, "presets": [], "extra": true}""", "unknown key \"extra\"")
        fails(one("1"), "presets[0] must be an object")
    }

    @Test
    fun `each member names itself when it's wrong`() {
        fails(one("""{"action": "start"}"""), "presets[0].name is required")
        fails(one("""{"name": "", "action": "start"}"""), "presets[0].name must be")
        fails(one("""{"name": "${"n".repeat(61)}", "action": "start"}"""), "presets[0].name must be")
        fails(one("""{"name": 3, "action": "start"}"""), "presets[0].name must be a string")
        fails(one("""{"name": "x"}"""), "presets[0].action is required")
        fails(one("""{"name": "x", "action": "run-windows"}"""), "presets[0].action must be one of")
        fails(one("""{"name": "x", "action": "start", "clearCahce": true}"""), "presets[0]: unknown key \"clearCahce\"")
        fails(one("""{"name": "x", "action": "start", "clearCache": "yes"}"""), "presets[0].clearCache must be true or false")
        fails("""{"version": 1, "presets": [{"name": "a", "action": "start"}, {"name": "b", "action": "start", "port": "8082"}]}""", "presets[1].port")
    }

    @Test
    fun `port bounds`() {
        fails(one("""{"name": "x", "action": "start", "port": 1023}"""), "port must be")
        fails(one("""{"name": "x", "action": "start", "port": 65536}"""), "port must be")
        fails(one("""{"name": "x", "action": "start", "port": 8081.5}"""), "port must be")
        assertEquals(1024, TeamPresets.parse(one("""{"name": "x", "action": "start", "port": 1024}"""), root)[0].options.port)
        assertEquals(65535, TeamPresets.parse(one("""{"name": "x", "action": "start", "port": 65535}"""), root)[0].options.port)
    }

    @Test
    fun `the app folder must stay inside the project`() {
        fails(one("""{"name": "x", "action": "start", "app": "../other"}"""), "inside the project")
        fails(one("""{"name": "x", "action": "start", "app": "apps/../../other"}"""), "inside the project")
        fails(one("""{"name": "x", "action": "start", "app": "/etc"}"""), "inside the project")
        fails(one("""{"name": "x", "action": "start", "app": "C:/Windows"}"""), "inside the project")
        fails(one("""{"name": "x", "action": "start", "app": "\\\\server\\share"}"""), "inside the project")
        fails(one("""{"name": "x", "action": "start", "app": "apps/missing"}"""), "doesn't exist")
    }

    @Test
    fun `the env file must be a profile name`() {
        fails(one("""{"name": "x", "action": "start", "env": "../.env"}"""), "presets[0].env")
        fails(one("""{"name": "x", "action": "start", "env": "config/.env.staging"}"""), "presets[0].env")
        fails(one("""{"name": "x", "action": "start", "env": ".env.example"}"""), "presets[0].env")
    }

    @Test
    fun `args are flags only, without anything a shell would read`() {
        listOf("&calc", "--x&calc", "--a|b", "--a>b", "--a b", "--a\tb", "-x^y", "--%PATH%", "--\"q\"", "--a;b", "--a`b`", "--\$(x)", "value").forEach { arg ->
            val escaped = arg.replace("\\", "\\\\").replace("\"", "\\\"").replace("\t", "\\t")
            fails(one("""{"name": "x", "action": "start", "args": ["$escaped"]}"""), "presets[0].args[0]")
        }
        fails(one("""{"name": "x", "action": "start", "args": "--a"}"""), "args must be an array")
        fails(one("""{"name": "x", "action": "start", "args": [1]}"""), "args[0] must be a string")
        fails(one("""{"name": "x", "action": "start", "args": ["--${"a".repeat(199)}"]}"""), "longer than")
        val many = (1..TeamPresets.MAX_ARGS + 1).joinToString(",") { "\"--a$it\"" }
        fails(one("""{"name": "x", "action": "start", "args": [$many]}"""), "maximum is ${TeamPresets.MAX_ARGS}")
        assertEquals(
            listOf("--mode=stagingDebug", "--appId=com.acme.app", "-p", "--extra-params=-PreactNativeArchitectures=arm64-v8a"),
            TeamPresets.parse(one("""{"name": "x", "action": "run-android", "args": ["--mode=stagingDebug", "--appId=com.acme.app", "-p", "--extra-params=-PreactNativeArchitectures=arm64-v8a"]}"""), root)[0].options.extraArgs,
        )
    }

    @Test
    fun `names are unique and the count is bounded`() {
        fails("""{"version": 1, "presets": [{"name": "Dev", "action": "start"}, {"name": "dev", "action": "start"}]}""", "two presets are named")
        val many = (1..TeamPresets.MAX_PRESETS + 1).joinToString(",") { """{"name": "p$it", "action": "start"}""" }
        fails("""{"version": 1, "presets": [$many]}""", "maximum is ${TeamPresets.MAX_PRESETS}")
    }

    @Test
    fun `a huge file is refused before parsing`() {
        File(root, TeamPresets.FILE_NAME).writeText(" ".repeat(TeamPresets.MAX_FILE_BYTES + 1))
        try {
            TeamPresets.load(root)
            fail("accepted a huge file")
        } catch (e: TeamPresets.InvalidPresets) {
            assertTrue(e.message!!.contains("larger than"))
        }
    }
}
