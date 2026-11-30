package dev.gaphunter.reactnativecompanion.presets

import dev.gaphunter.reactnativecompanion.runner.Action
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The team presets file at its edges: exact limits, JSON that a lenient parser accepts, how Windows editors save
 * it, and names that look the same. The file is shared through version control, so it is as trusted as the build
 * scripts next to it; the checks are about a preset never running something other than what it reads as.
 */
class TeamPresetsEdgeTest {
    private lateinit var root: File

    @Before
    fun create() {
        root = Files.createTempDirectory("rnc-presets-").toFile()
        File(root, "apps/mobile").mkdirs()
    }

    @After
    fun delete() {
        root.deleteRecursively()
    }

    private fun one(preset: String) = """{"version": 1, "presets": [$preset]}"""

    private fun parse(json: String) = TeamPresets.parse(json, root)

    private fun fails(json: String, expected: String) {
        try {
            parse(json)
            fail("accepted, expected \"$expected\": $json")
        } catch (e: TeamPresets.InvalidPresets) {
            assertTrue("${e.message} should contain \"$expected\"", e.message!!.contains(expected))
        }
    }

    @Test
    fun everyActionNameRoundTrips() {
        for (action in Action.entries) {
            assertEquals(action, parse(one("""{"name": "x", "action": "${action.presetName}"}"""))[0].action)
        }
    }

    @Test
    fun limitsAreInclusive() {
        val fifty = (1..TeamPresets.MAX_PRESETS).joinToString(",") { """{"name": "p$it", "action": "start"}""" }
        assertEquals(TeamPresets.MAX_PRESETS, parse("""{"version": 1, "presets": [$fifty]}""").size)
        val twenty = (1..TeamPresets.MAX_ARGS).joinToString(",") { "\"--a$it\"" }
        assertEquals(TeamPresets.MAX_ARGS, parse(one("""{"name": "x", "action": "start", "args": [$twenty]}"""))[0].options.extraArgs.size)
        val longArg = "--" + "a".repeat(TeamPresets.MAX_ARG_LENGTH - 2)
        assertEquals(listOf(longArg), parse(one("""{"name": "x", "action": "start", "args": ["$longArg"]}"""))[0].options.extraArgs)
        val longName = "n".repeat(TeamPresets.MAX_NAME_LENGTH)
        assertEquals(longName, parse(one("""{"name": "$longName", "action": "start"}"""))[0].name)
    }

    @Test
    fun theFileSizeLimitIsInclusive() {
        val body = one("""{"name": "x", "action": "start"}""")
        val file = File(root, TeamPresets.FILE_NAME)
        file.writeText(body + " ".repeat(TeamPresets.MAX_FILE_BYTES - body.length))
        assertEquals(TeamPresets.MAX_FILE_BYTES.toLong(), file.length())
        assertEquals(1, TeamPresets.load(root).size)
        file.appendText(" ")
        try {
            TeamPresets.load(root)
            fail("one byte over the limit was read")
        } catch (e: TeamPresets.InvalidPresets) {
            assertTrue(e.message, e.message!!.contains("larger than"))
        }
    }

    @Test
    fun numbersAreWholeAndFinite() {
        fails(one("""{"name": "x", "action": "start", "port": NaN}"""), "port must be")
        fails(one("""{"name": "x", "action": "start", "port": Infinity}"""), "port must be")
        fails(one("""{"name": "x", "action": "start", "port": -8081}"""), "port must be")
        fails(one("""{"name": "x", "action": "start", "port": "8082"}"""), "port must be")
        assertEquals(10_000, parse(one("""{"name": "x", "action": "start", "port": 1e4}"""))[0].options.port)
        assertEquals(8082, parse(one("""{"name": "x", "action": "start", "port": 8082.0}"""))[0].options.port)
        fails("""{"version": "1", "presets": []}""", "\"version\" must be 1")
        assertEquals(0, parse("""{"version": 1.0, "presets": []}""").size)
    }

    @Test
    fun nullMeansAbsentOnlyWhereAbsentHasAMeaning() {
        val p = parse(one("""{"name": "x", "action": "start", "app": null, "env": null}"""))[0]
        assertEquals(".", p.app)
        assertNull(p.env)
        fails(one("""{"name": null, "action": "start"}"""), "presets[0].name is required")
        fails(one("""{"name": "x", "action": null}"""), "presets[0].action is required")
        fails(one("""{"name": "x", "action": "start", "clearCache": null}"""), "clearCache must be true or false")
        fails(one("""{"name": "x", "action": "start", "args": null}"""), "args must be an array")
        fails(one("""{"name": "x", "action": "start", "port": null}"""), "port must be")
    }

    @Test
    fun appFoldersAreNormalized() {
        for ((written, kept) in listOf("apps/mobile/" to "apps/mobile", "apps\\mobile" to "apps/mobile", "" to ".", "." to ".")) {
            assertEquals(written, kept, parse(one("""{"name": "x", "action": "start", "app": "${written.replace("\\", "\\\\")}"}"""))[0].app)
        }
    }

    /** Notepad and some Windows editors save UTF-8 with a byte-order mark; the team's file must still load. */
    @Test
    fun aFileSavedWithAByteOrderMarkLoads() {
        File(root, TeamPresets.FILE_NAME).writeText("\uFEFF" + one("""{"name": "Dev", "action": "start"}"""))
        assertEquals(listOf("Dev"), TeamPresets.load(root).map { it.name })
    }

    /** A repeated key keeps only one value; a reviewer reading the first one would expect another command. */
    @Test
    fun aRepeatedKeyIsAnError() {
        fails(one("""{"name": "Dev", "action": "start", "action": "release-android"}"""), "presets[0]")
        fails("""{"version": 1, "version": 1, "presets": []}""", "version")
    }

    /** A hostile file nested thousands of levels deep is an error, never a stack overflow in the IDE. */
    @Test
    fun aDeeplyNestedFileIsAnErrorNotACrash() {
        val deep = "[".repeat(10_000) + "]".repeat(10_000)
        try {
            parse("""{"version": 1, "presets": [{"name": "x", "action": "start", "args": $deep}]}""")
            fail("accepted")
        } catch (e: TeamPresets.InvalidPresets) {
            // either the parser or the repeated-key walk refuses it; both name the file
            assertTrue(e.message, e.message!!.contains(TeamPresets.FILE_NAME) || e.message!!.contains("args"))
        }
    }

    /** Deeper than the file ever needs, but shallow enough for the JSON parser: only the plugin's own limit refuses it. */
    @Test
    fun nestingBeyondTheLimitIsRefusedByName() {
        val deep = "[".repeat(TeamPresets.MAX_DEPTH + 8) + "]".repeat(TeamPresets.MAX_DEPTH + 8)
        fails("""{"version": 1, "presets": [{"name": "x", "action": "start", "args": $deep}]}""", "nested more than ${TeamPresets.MAX_DEPTH} levels")
    }

    @Test
    fun theSameKeyInTwoDifferentPresetsIsFine() {
        assertEquals(2, parse("""{"version": 1, "presets": [{"name": "a", "action": "start"}, {"name": "b", "action": "start"}]}""").size)
    }

    /** "Dev" and "Dev " look the same in the preset list. */
    @Test
    fun namesThatDifferOnlyBySurroundingSpacesAreDuplicates() {
        fails("""{"version": 1, "presets": [{"name": "Dev", "action": "start"}, {"name": "Dev ", "action": "start"}]}""", "two presets are named")
    }
}
