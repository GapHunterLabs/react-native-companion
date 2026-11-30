package dev.gaphunter.reactnativecompanion

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The version the plugin reports about itself (session exports, error reports) comes from a resource the build
 * expands. These tests keep the template, the expanded file and the reported value in step.
 */
class BuildInfoTest {

    private val resource = "/dev/gaphunter/reactnativecompanion/build.properties"

    @Test
    fun theSourceTemplateKeepsThePlaceholder() {
        // A value typed in by hand would stop following the version in gradle.properties.
        assertEquals("version=\${version}", File("src/main/resources$resource").readText().trim())
    }

    @Test
    fun thePackagedResourceIsExpanded() {
        val text = BuildInfo::class.java.getResourceAsStream(resource)!!.use { it.readBytes().toString(Charsets.UTF_8) }.trim()
        assertFalse(text, text.contains("\${"))
        assertEquals("version=${BuildInfo.version}", text)
    }

    @Test
    fun theVersionFollowsTheCatalogsCalendarFormat() {
        assertNotEquals("the fallback means the resource wasn't expanded", "unknown", BuildInfo.version)
        assertTrue(BuildInfo.version, Regex("""^\d{4}\.\d+\.\d+$""").matches(BuildInfo.version))
    }

    @Test
    fun theVersionIsReadOnce() {
        assertSame(BuildInfo.version, BuildInfo.version)
    }

    @Test
    fun pluginXmlDoesNotHardcodeAnotherVersion() {
        val xml = File("src/main/resources/META-INF/plugin.xml").readText()
        val written = Regex("""<version>\s*([^<]+?)\s*</version>""").find(xml)?.groupValues?.get(1)
        assertTrue("plugin.xml says $written, the build says ${BuildInfo.version}", written == null || written == BuildInfo.version)
    }
}
