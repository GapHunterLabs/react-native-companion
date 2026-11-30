package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files

/**
 * The toolchain lookups at their edges: PATH entries that aren't absolute, search order across folders and
 * extensions, a relative `sdk.dir`, and ports taken on one address family only.
 */
class ToolchainEdgeTest {

    // ---- executables ------------------------------------------------------------------------

    /**
     * A relative PATH entry (`.`, `node_modules\.bin`, an empty segment on Unix) resolves against the IDE's own working
     * folder, not the project: a file planted there must never be run as `npx`.
     */
    @Test
    fun relativePathEntriesAreNeverSearched() {
        assertNull(ExecutableResolver.find("npx", ".;node_modules\\.bin", ".CMD", true) { true })
        assertNull(ExecutableResolver.find("npx", ".:bin", null, false) { true })
        val real = File("C:\\nodejs", "npx.cmd").path
        assertEquals(real, ExecutableResolver.find("npx", ".;C:\\nodejs", ".CMD", true) { it.path == real || !it.isAbsolute }?.path)
    }

    @Test
    fun anAbsoluteFolderIsJudgedByThePathsOwnOs() {
        for (dir in listOf("C:\\nodejs", "c:/tools", "\\\\server\\share\\bin")) assertTrue(dir, ExecutableResolver.isAbsoluteFolder(dir, isWindows = true))
        for (dir in listOf("C:", "C:nodejs", "\\Windows", ".", "bin", "node_modules\\.bin", "/usr/bin")) {
            assertFalse(dir, ExecutableResolver.isAbsoluteFolder(dir, isWindows = true))
        }
        assertTrue(ExecutableResolver.isAbsoluteFolder("/usr/local/bin", isWindows = false))
        for (dir in listOf(".", "bin", "C:\\nodejs", "~/bin")) assertFalse(dir, ExecutableResolver.isAbsoluteFolder(dir, isWindows = false))
    }

    @Test
    fun anAbsoluteSdkDirWithSpacesAroundIsKeptAsWritten() {
        val app = Files.createTempDirectory("rnc-sdk-abs").toFile()
        try {
            File(app, "android").mkdirs()
            val sdk = File(app, "Android Sdk").apply { mkdirs() }
            File(app, "android/local.properties").writeText("sdk.dir=  " + sdk.path.replace("\\", "\\\\").replace(":", "\\:") + "  \n")
            assertEquals(sdk, AndroidSdkLocator.sdkDirFromLocalProperties(File(app, "android/local.properties")))
        } finally {
            app.deleteRecursively()
        }
    }

    @Test
    fun windowsSearchesEachFolderForEveryExtensionBeforeTheNextFolder() {
        val first = File("C:\\a", "yarn.cmd").path
        val second = File("C:\\b", "yarn.exe").path
        val found = ExecutableResolver.find("yarn", "C:\\a;C:\\b", ".COM;.EXE;.BAT;.CMD", true) { it.path == first || it.path == second }
        assertEquals("the earlier folder wins even with a later extension", first, found?.path)
    }

    @Test
    fun anEmptyOrMissingPathextFallsBackToTheWindowsDefault() {
        val cmd = File("C:\\nodejs", "npx.cmd").path
        for (pathExt in listOf(null, "", "  ", ";;")) {
            assertEquals("PATHEXT=[$pathExt]", cmd, ExecutableResolver.find("npx", "C:\\nodejs", pathExt, true) { it.path == cmd }?.path)
        }
    }

    @Test
    fun unixIgnoresPathextAndQuotesAroundEntriesAreStripped() {
        val bin = File("/opt/node bin", "npx").path
        assertEquals(bin, ExecutableResolver.find("npx", "\"/opt/node bin\"", ".CMD", false) { it.path == bin }?.path)
    }

    // ---- Android SDK ------------------------------------------------------------------------

    /** Gradle reads a relative `sdk.dir` against the `android/` folder, not against whatever folder the IDE runs in. */
    @Test
    fun aRelativeSdkDirIsResolvedAgainstTheAndroidFolder() {
        val app = Files.createTempDirectory("rnc-sdk").toFile()
        try {
            File(app, "android").mkdirs()
            File(app, "android/local.properties").writeText("sdk.dir=../tools/sdk\n")
            assertEquals(File(app, "android/../tools/sdk").canonicalFile, AndroidSdkLocator.sdkDirFromLocalProperties(File(app, "android/local.properties"))?.canonicalFile)
        } finally {
            app.deleteRecursively()
        }
    }

    @Test
    fun theDefaultFolderNeedsItsVariableOrHome() {
        assertEquals(emptyList<File>(), AndroidSdkLocator.candidates(emptyMap(), null, "Windows 11", "C:\\Users\\me"))
        assertEquals(emptyList<File>(), AndroidSdkLocator.candidates(emptyMap(), null, "Linux", ""))
        assertEquals(listOf(File("/home/me", "Android/Sdk")), AndroidSdkLocator.candidates(emptyMap(), null, "FreeBSD", "/home/me"))
    }

    @Test
    fun adbAndTheEmulatorAreLookedUpWithEachPlatformsFileName() {
        val sdk = Files.createTempDirectory("rnc-sdk-tools").toFile()
        try {
            File(sdk, "platform-tools").mkdirs()
            File(sdk, "emulator").mkdirs()
            File(sdk, "platform-tools/adb.exe").writeText("")
            File(sdk, "emulator/emulator").writeText("")
            assertEquals(File(sdk, "platform-tools/adb.exe"), AndroidSdkLocator.adb(sdk, isWindows = true))
            assertNull(AndroidSdkLocator.adb(sdk, isWindows = false))
            assertEquals(File(sdk, "emulator/emulator"), AndroidSdkLocator.emulator(sdk, isWindows = false))
            assertNull(AndroidSdkLocator.emulator(sdk, isWindows = true))
            assertNull(AndroidSdkLocator.adb(null))
        } finally {
            sdk.deleteRecursively()
        }
    }

    // ---- ports ------------------------------------------------------------------------------

    @Test
    fun aPortTakenOnlyOnIpv4LoopbackIsBusy() {
        ServerSocket().use { server ->
            server.bind(InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0))
            assertFalse(PortProbe.isFree(server.localPort))
        }
    }

    @Test
    fun aPortTakenOnlyOnIpv6LoopbackIsBusy() {
        val server = runCatching { ServerSocket().apply { bind(InetSocketAddress(InetAddress.getByName("::1"), 0)) } }.getOrNull()
        assumeTrue("IPv6 loopback isn't available here", server != null)
        server!!.use { assertFalse(PortProbe.isFree(it.localPort)) }
    }

    @Test
    fun aPortTakenOnEveryInterfaceIsBusy() {
        ServerSocket().use { server ->
            server.bind(InetSocketAddress(0))
            assertFalse(PortProbe.isFree(server.localPort))
        }
    }
}
