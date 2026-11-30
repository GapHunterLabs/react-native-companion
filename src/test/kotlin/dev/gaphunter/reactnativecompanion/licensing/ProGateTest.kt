package dev.gaphunter.reactnativecompanion.licensing

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

class ProGateTest {
    private lateinit var originalCheck: () -> Boolean?
    private lateinit var originalRequest: (String) -> Unit
    private val requests = mutableListOf<String>()

    @Before
    fun remember() {
        originalCheck = ProGate.licenseCheck
        originalRequest = ProGate.licenseRequest
        ProGate.licenseRequest = { requests += it }
    }

    @After
    fun restore() {
        ProGate.licenseCheck = originalCheck
        ProGate.licenseRequest = originalRequest
    }

    @Test
    fun `only an explicit true opens the gate`() {
        ProGate.licenseCheck = { true }
        assertTrue(ProGate.isOpen())
        ProGate.licenseCheck = { false }
        assertFalse(ProGate.isOpen())
        ProGate.licenseCheck = { null }
        assertFalse("an uninitialized license facade keeps Pro closed", ProGate.isOpen())
    }

    @Test
    fun `a closed gate asks for a license naming the feature, an open one never asks`() {
        ProGate.licenseCheck = { false }
        assertFalse(ProGate.allow("Team presets"))
        assertEquals(1, requests.size)
        assertTrue(requests.single().startsWith("Team presets is part of React Native Companion Pro"))
        ProGate.licenseCheck = { true }
        assertTrue(ProGate.allow("Team presets"))
        assertEquals(1, requests.size)
    }

    @Test
    fun `the license is read on every use, not once`() {
        var licensed = false
        ProGate.licenseCheck = { licensed }
        assertEquals("Run Preset (Pro)", ProGate.label("Run Preset"))
        licensed = true
        assertEquals("Run Preset", ProGate.label("Run Preset"))
        assertTrue(ProGate.allow("Run Preset"))
        licensed = false
        assertFalse(ProGate.allow("Run Preset"))
    }

    /**
     * PRODUCT_CODE as compiled into CheckLicense. A `const val` is copied into this test class when it compiles, so
     * reading it directly compares against a stale copy whenever only CheckLicense was recompiled.
     */
    private fun compiledProductCode(): String = CheckLicense::class.java.getField("PRODUCT_CODE").get(null) as String

    @Test
    fun `plugin xml descriptor and PRODUCT_CODE agree`() {
        val xml = File("src/main/resources/META-INF/plugin.xml").readText()
        val code = Regex("""<product-descriptor\s+code="([^"]+)"""").find(xml)?.groupValues?.get(1)
        if (code == null) {
            assertEquals("no descriptor yet: the code must stay the placeholder no license matches", CheckLicense.PENDING_PRODUCT_CODE, compiledProductCode())
        } else {
            assertEquals(code, compiledProductCode())
            assertTrue("Freemium: the free features must keep working without a license", Regex("""<product-descriptor[^>]*optional="true"""").containsMatchIn(xml))
        }
    }

    /**
     * Marketplace rejects an update whose release-version doesn't share the leading digits of the plugin version
     * (2026.1.x -> 20261), and the release date has to be a real yyyyMMdd date.
     */
    @Test
    fun `the descriptor release version matches the plugin version`() {
        val xml = File("src/main/resources/META-INF/plugin.xml").readText()
        val descriptor = Regex("""<product-descriptor[^>]*/>""").find(xml)?.value ?: return
        val version = File("gradle.properties").readLines().first { it.startsWith("version") }.substringAfter("=").trim()
        val (year, minor) = Regex("""^(\d{4})\.(\d+)\.""").find(version)!!.destructured
        val releaseVersion = Regex("""release-version="(\d+)"""").find(descriptor)?.groupValues?.get(1)
        assertEquals("release-version for $version", year + minor, releaseVersion)
        val date = Regex("""release-date="(\d{8})"""").find(descriptor)?.groupValues?.get(1)
        assertTrue("release-date must be yyyyMMdd", date != null)
        java.time.LocalDate.parse(date, java.time.format.DateTimeFormatter.BASIC_ISO_DATE)
    }

    @Test
    fun `the build writes the plugin version into the jar`() {
        val expected = File("gradle.properties").readLines().first { it.startsWith("version") }.substringAfter("=").trim()
        assertEquals(expected, dev.gaphunter.reactnativecompanion.BuildInfo.version)
    }

    @Test
    fun `plugin xml reports errors through Marketplace`() {
        val xml = File("src/main/resources/META-INF/plugin.xml").readText()
        assertTrue(xml.contains("com.intellij.diagnostic.JetBrainsMarketplaceErrorReportSubmitter"))
    }
}
