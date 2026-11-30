package dev.gaphunter.reactnativecompanion.runner

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

/**
 * Package manager detection and app discovery at their edges: two lockfiles in one folder, a sibling folder that
 * shares the project's name as a prefix, libraries that only peer-depend on React Native, exact limits and links.
 */
class ProjectLayoutEdgeTest {
    private lateinit var parent: File
    private lateinit var root: File

    @Before
    fun create() {
        parent = Files.createTempDirectory("rnc-layout-edge").toFile()
        root = File(parent, "project").apply { mkdirs() }
    }

    @After
    fun delete() {
        parent.deleteRecursively()
    }

    private fun write(path: String, text: String = "{}", base: File = root) = File(base, path).apply { parentFile.mkdirs(); writeText(text) }

    private val app = """{"dependencies": {"react-native": "0.88.1"}}"""

    // ---- package manager --------------------------------------------------------------------

    @Test
    fun twoLockfilesInOneFolderFollowAFixedOrder() {
        write("package.json", app)
        write("package-lock.json", "")
        write("yarn.lock", "")
        assertEquals(PackageManager.YARN, PackageManager.detect(root, root))
        write("pnpm-lock.yaml", "")
        assertEquals(PackageManager.PNPM, PackageManager.detect(root, root))
        write("bun.lock", "")
        assertEquals(PackageManager.BUN, PackageManager.detect(root, root))
    }

    @Test
    fun anUnknownPackageManagerFieldFallsBackToTheLockfile() {
        write("package.json", """{"packageManager": "deno@2.1.0", "dependencies": {"react-native": "0.88.1"}}""")
        write("yarn.lock", "")
        assertEquals(PackageManager.YARN, PackageManager.detect(root, root))
    }

    @Test
    fun theFieldAtTheWorkspaceRootCountsWhenTheAppHasNone() {
        write("package.json", """{"packageManager": "pnpm@9.12.0", "workspaces": ["apps/*"]}""")
        write("apps/mobile/package.json", app)
        assertEquals(PackageManager.PNPM, PackageManager.detect(File(root, "apps/mobile"), root))
    }

    @Test
    fun theAppsOwnAnswerWinsOverTheWorkspaceRoot() {
        write("yarn.lock", "")
        write("apps/mobile/package.json", """{"packageManager": "bun@1.2.0", "dependencies": {"react-native": "0.88.1"}}""")
        assertEquals(PackageManager.BUN, PackageManager.detect(File(root, "apps/mobile"), root))
    }

    /**
     * `project-other` starts with `project` as text but is a sibling, not a subfolder. The walk must stop at the
     * project's own boundary, as [AppDirectoryDiscovery.resolve] does with a separator.
     */
    @Test
    fun aSiblingFolderThatSharesTheNamePrefixIsOutsideTheProject() {
        val sibling = File(parent, "project-other").apply { mkdirs() }
        write("yarn.lock", "", base = sibling)
        val inside = File(sibling, "sub").apply { mkdirs() }
        assertEquals(PackageManager.NPM, PackageManager.detect(inside, root))
    }

    // ---- app folders ------------------------------------------------------------------------

    @Test
    fun aLibraryThatOnlyPeerDependsOnReactNativeIsNotAnApp() {
        write("package.json", """{"workspaces": ["apps/*", "packages/*"]}""")
        write("apps/mobile/package.json", app)
        write("packages/ui/package.json", """{"name": "@acme/ui", "peerDependencies": {"react-native": "*"}}""")
        assertEquals(listOf("apps/mobile"), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun anExpoConfigObjectOrASimilarNameIsNotADependency() {
        write("a/package.json", """{"expo": {"install": {"exclude": ["react-native"]}}}""")
        write("b/package.json", """{"dependencies": {"react-native-web": "0.21.0", "expo-router": "5.0.0"}}""")
        write("c/package.json", """{"devDependencies": {"expo": "~58.0.0"}}""")
        assertEquals(listOf("c"), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun everySkippedFolderIsNeverSearched() {
        for (name in listOf("node_modules", ".git", "android", "ios", "build", "dist", "out", ".expo", "Pods", ".gradle", ".idea",
            "vendor", "coverage", ".yarn", ".turbo", ".next", ".nx", "web-build", "tmp")) {
            write("$name/app/package.json", app)
        }
        assertEquals(emptyList<String>(), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun exactlyTheMaximumNumberOfAppsAreAllFoundWithTheRootFirst() {
        write("package.json", app)
        (1 until AppDirectoryDiscovery.MAX_RESULTS).forEach { write("apps/app${"%02d".format(it)}/package.json", app) }
        val found = AppDirectoryDiscovery.discover(root)
        assertEquals(AppDirectoryDiscovery.MAX_RESULTS, found.size)
        assertEquals(".", found.first())
        assertEquals(found.drop(1).sorted(), found.drop(1))
    }

    @Test
    fun aPackageJsonOverOneMegabyteIsNotRead() {
        write("big/package.json", app.dropLast(1) + ", \"x\": \"" + "a".repeat(1_000_000) + "\"}")
        write("small/package.json", app)
        assertEquals(listOf("small"), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun aLinkedFolderIsNotFollowed() {
        val outside = File(parent, "elsewhere").apply { mkdirs() }
        write("app/package.json", app, base = outside)
        val link = File(root, "linked").toPath()
        val made = runCatching { Files.createSymbolicLink(link, outside.toPath()) }.isSuccess
        assumeTrue("symbolic links need Developer Mode or admin rights on Windows", made)
        assertEquals(emptyList<String>(), AppDirectoryDiscovery.discover(root))
    }

    // ---- inside the project -----------------------------------------------------------------

    @Test
    fun insideComparesWholePathSegmentsAndHandlesADriveRoot() {
        assertTrue(isInside(root, root))
        assertTrue(isInside(File(root, "apps/mobile"), root))
        assertFalse(isInside(File(parent, "project-other"), root))
        assertFalse(isInside(File(parent, "project-other/sub"), root))
        assertFalse(isInside(parent, root))
        val drive = File(File.separator).absoluteFile // C:\ on Windows, / elsewhere: its path already ends in a separator
        assertTrue(isInside(File(drive, "Users"), drive))
    }

    @Test
    fun aFolderOutsideTheProjectIsDetectedFromTheProjectRoot() {
        write("pnpm-lock.yaml", "")
        val sibling = File(parent, "project-other").apply { mkdirs() }
        write("yarn.lock", "", base = sibling)
        assertEquals(PackageManager.PNPM, PackageManager.detect(sibling, root))
    }

    // ---- resolve ----------------------------------------------------------------------------

    @Test
    fun resolveAcceptsEquivalentSpellingsInsideTheProject() {
        write("apps/mobile/package.json", app)
        val expected = File(root, "apps/mobile").canonicalFile
        // A backslash separates folders on Windows only; elsewhere it can be part of a folder name. Presets normalise it
        // before they get here (see TeamPresetsEdgeTest).
        val windowsOnly = if (File.separatorChar == '\\') listOf("apps\\mobile") else emptyList()
        for (path in listOf("apps/mobile", "apps/mobile/", "./apps/mobile", "apps/../apps/mobile", "apps/./mobile") + windowsOnly) {
            assertEquals(path, expected, AppDirectoryDiscovery.resolve(root, path))
        }
    }

    /** A preset written on Windows (`apps\mobile`) finds its folder on macOS and Linux too. */
    @Test
    fun aPresetWithABackslashFindsItsFolderOnEveryOs() {
        write("apps/mobile/package.json", app)
        val preset = dev.gaphunter.reactnativecompanion.presets.TeamPresets.parse(
            """{"version": 1, "presets": [{"name": "x", "action": "start", "app": "apps\\mobile"}]}""", root,
        ).single()
        assertEquals("apps/mobile", preset.app)
    }

    @Test
    fun theExecutableNameIgnoresWhichOsWroteThePath() {
        assertEquals("npx.cmd", executableName("C:\\nodejs\\npx.cmd"))
        assertEquals("npx", executableName("/usr/local/bin/npx"))
        assertEquals("yarn.bat", executableName("C:/Yarn/yarn.bat"))
        assertEquals("bun", executableName("bun"))
    }

    @Test
    fun resolveRefusesASiblingWithTheSameNamePrefixAFileAndDeviceNames() {
        File(parent, "project-evil").mkdirs()
        write("apps/package.json", app)
        for (path in listOf("../project-evil", "apps/package.json", "NUL", "CON", "apps/AUX", "C:", "\\\\server\\share", "")) {
            val resolved = AppDirectoryDiscovery.resolve(root, path)
            if (path.isEmpty()) assertEquals(root.canonicalFile, resolved) else assertNull(path, resolved)
        }
    }
}
