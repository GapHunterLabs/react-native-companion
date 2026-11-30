package dev.gaphunter.reactnativecompanion.runner

import dev.gaphunter.reactnativecompanion.logs.SecretMasker
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * [EnvProfileDiscovery.isProfileName] is a guard, not only a filter: it decides which file the session export reads
 * to mask secrets and which `env` a shared team preset may name. A name that passes is a bare file name in the app
 * folder, never a path.
 */
class EnvProfileNameTest {
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = Files.createTempDirectory("rnc-env-").toFile()
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
    }

    private fun touch(vararg names: String) = names.forEach { File(dir, it).writeText("API_KEY=abc123\n") }

    @Test
    fun profilesReactNativeConfigReadsAreAccepted() {
        for (name in listOf(".env", ".env.staging", ".env.production", ".env.local", ".env.dev-eu_2", ".env.staging.local")) {
            assertTrue(name, EnvProfileDiscovery.isProfileName(name))
        }
    }

    @Test
    fun templatesInAnyCaseAndDirenvAreNotProfiles() {
        for (name in listOf(".env.example", ".env.sample", ".env.template", ".env.dist", ".env.defaults", ".env.EXAMPLE",
            ".env.staging.example", ".envrc")) {
            assertFalse(name, EnvProfileDiscovery.isProfileName(name))
        }
    }

    @Test
    fun pathsAndOddNamesNeverPass() {
        for (name in listOf("", "env", ".env.", ".env..x", ". env", ".env prod", ".env/prod", "../.env", "..\\.env", "sub/.env",
            "C:\\app\\.env", "/etc/.env", ".env/../../secret", ".env.prodé", ".env\u0000.x", ".env\n", "x.env", ".env.staging ")) {
            assertFalse(name.replace("\u0000", "<NUL>").replace("\n", "<LF>"), EnvProfileDiscovery.isProfileName(name))
        }
    }

    /** react-native-config reads `.env` in lower case; on Windows `.ENV` is the same file, but it isn't offered. */
    @Test
    fun theDotEnvPrefixIsLowerCaseOnly() {
        assertFalse(EnvProfileDiscovery.isProfileName(".ENV"))
        assertFalse(EnvProfileDiscovery.isProfileName(".Env.staging"))
    }

    @Test
    fun discoverLeavesOutTemplatesDirenvAndOtherFiles() {
        touch(".env", ".env.staging", ".env.example", ".env.sample", ".envrc", "env", "app.env", "README.md")
        assertEquals(listOf(".env", ".env.staging"), EnvProfileDiscovery.discover(dir.path))
    }

    @Test
    fun discoverReadsOnlyTheAppFolderNotItsSubfolders() {
        File(dir, "android").mkdirs()
        File(dir, "android/.env.release").writeText("X=1\n")
        touch(".env")
        assertEquals(listOf(".env"), EnvProfileDiscovery.discover(dir.path))
    }

    @Test
    fun discoverOnAFileInsteadOfAFolderIsEmpty() {
        touch(".env")
        assertEquals(emptyList<String>(), EnvProfileDiscovery.discover(File(dir, ".env").path))
    }

    @Test
    fun theExportNeverReadsAFileOutsideTheAppFolder() {
        val app = File(dir, "app").apply { mkdirs() }
        File(dir, ".env").writeText("API_KEY=outside-secret-value\n")
        File(app, ".env.staging").writeText("API_KEY=inside-secret-value\n")
        assertEquals(emptyList<String>(), SecretMasker.secretsFromEnvFile(app, "../.env"))
        assertEquals(emptyList<String>(), SecretMasker.secretsFromEnvFile(app, "..\\.env"))
        assertEquals(emptyList<String>(), SecretMasker.secretsFromEnvFile(app, null))
        assertTrue(SecretMasker.secretsFromEnvFile(app, ".env.staging").contains("inside-secret-value"))
    }
}
