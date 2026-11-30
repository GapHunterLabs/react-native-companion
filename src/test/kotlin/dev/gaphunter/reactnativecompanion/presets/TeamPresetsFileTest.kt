package dev.gaphunter.reactnativecompanion.presets

import dev.gaphunter.reactnativecompanion.runner.Action
import dev.gaphunter.reactnativecompanion.runner.CommandPlan
import dev.gaphunter.reactnativecompanion.runner.ProjectKind
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * The team presets file as a shared, version-controlled file: how Windows editors save it, names a teammate could
 * make look like another preset, comments teams write in it, options that don't apply to an action.
 */
class TeamPresetsFileTest {
    private lateinit var root: File

    @Before
    fun create() {
        root = Files.createTempDirectory("rnc-presets-file").toFile()
    }

    @After
    fun delete() {
        root.deleteRecursively()
    }

    private fun write(text: String) = File(root, TeamPresets.FILE_NAME).writeText(text)

    private fun one(preset: String) = """{"version": 1, "presets": [$preset]}"""

    @Test
    fun windowsLineEndingsAndNonAsciiNamesLoad() {
        write("{\r\n  \"version\": 1,\r\n  \"presets\": [\r\n    {\"name\": \"Producción\", \"action\": \"release-android\"},\r\n" +
            "    {\"name\": \"Staging 🚀\", \"action\": \"start\"}\r\n  ]\r\n}\r\n")
        assertEquals(listOf("Producción", "Staging 🚀"), TeamPresets.load(root).map { it.name })
    }

    /**
     * The file is shared through git: a zero-width space makes "Deploy" and "Deploy" two presets that look the same, and
     * a right-to-left override makes a name read backwards in the tab. Names with invisible formatting characters are
     * refused.
     */
    @Test
    fun namesWithInvisibleFormattingCharactersAreRefused() {
        for (name in listOf("Deploy\u200B", "\u202Eesaeler", "Dev\u2066x\u2069", "\uFEFFStart", "Run\u00ADAndroid")) {
            try {
                TeamPresets.parse(one("""{"name": "${name}", "action": "start"}"""), root)
                fail("accepted a name with U+" + name.first { Character.getType(it) == Character.FORMAT.toInt() }.code.toString(16))
            } catch (e: TeamPresets.InvalidPresets) {
                assertTrue(e.message, e.message!!.contains("presets[0].name"))
            }
        }
    }

    /** Teams document their presets with comments; the lenient parser has always read them. */
    @Test
    fun commentsInTheFileAreRead() {
        write("{\n  // shared by the mobile team\n  \"version\": 1,\n  \"presets\": [\n    /* the nightly run */ {\"name\": \"Nightly\", \"action\": \"run-android\"}\n  ]\n}\n")
        assertEquals(listOf("Nightly"), TeamPresets.load(root).map { it.name })
    }

    /** An option that doesn't apply to its action is accepted and never reaches the command, as CommandPlan documents. */
    @Test
    fun optionsThatDontApplyToTheActionNeverReachTheCommand() {
        val run = TeamPresets.parse(one("""{"name": "x", "action": "run-android", "installRelease": true, "devClient": true}"""), root).single()
        assertEquals(listOf("react-native", "run-android"), CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, run.action, null, run.options))
        val release = TeamPresets.parse(one("""{"name": "y", "action": "release-android", "devClient": true, "clearCache": true}"""), root).single()
        assertEquals(listOf("react-native", "build-android", "--mode=release"),
            CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, Action.RELEASE_ANDROID, null, release.options))
    }

    @Test
    fun aFolderNamedLikeTheFileIsNoPresets() {
        File(root, TeamPresets.FILE_NAME).mkdirs()
        assertEquals(emptyList<Preset>(), TeamPresets.load(root))
    }
}
