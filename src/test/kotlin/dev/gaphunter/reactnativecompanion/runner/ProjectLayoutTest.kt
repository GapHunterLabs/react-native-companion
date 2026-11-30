package dev.gaphunter.reactnativecompanion.runner

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ProjectLayoutTest {
    private lateinit var root: File

    @Before
    fun create() {
        root = Files.createTempDirectory("rnc-layout").toFile()
    }

    @After
    fun delete() {
        root.deleteRecursively()
    }

    private fun write(path: String, text: String = "{}") = File(root, path).apply { parentFile.mkdirs(); writeText(text) }

    private val app = """{"dependencies": {"react-native": "0.88.1"}}"""
    private val expoApp = """{"dependencies": {"expo": "~58.0.0"}}"""

    // ---- package manager --------------------------------------------------------------------

    @Test
    fun `each lockfile picks its manager`() {
        val cases = mapOf(
            "package-lock.json" to PackageManager.NPM,
            "npm-shrinkwrap.json" to PackageManager.NPM,
            "yarn.lock" to PackageManager.YARN,
            "pnpm-lock.yaml" to PackageManager.PNPM,
            "bun.lockb" to PackageManager.BUN,
            "bun.lock" to PackageManager.BUN,
        )
        for ((lock, expected) in cases) {
            root.listFiles()?.forEach { it.deleteRecursively() }
            write("package.json", app)
            write(lock, "")
            assertEquals(lock, expected, PackageManager.detect(root, root))
        }
    }

    @Test
    fun `the packageManager field wins over a lockfile`() {
        write("package.json", """{"packageManager": "pnpm@9.12.0", "dependencies": {"react-native": "0.88.1"}}""")
        write("yarn.lock", "")
        assertEquals(PackageManager.PNPM, PackageManager.detect(root, root))
    }

    @Test
    fun `a workspace app uses the lockfile at the monorepo root`() {
        write("package.json", """{"workspaces": ["apps/*"]}""")
        write("pnpm-lock.yaml", "")
        write("apps/mobile/package.json", app)
        assertEquals(PackageManager.PNPM, PackageManager.detect(File(root, "apps/mobile"), root))
    }

    @Test
    fun `the walk never goes above the project root`() {
        write("yarn.lock", "")
        val project = File(root, "project").apply { mkdirs() }
        File(project, "package.json").writeText(app)
        assertEquals("a lockfile outside the project doesn't count", PackageManager.NPM, PackageManager.detect(project, project))
    }

    @Test
    fun `no lockfile and no field means npm, and a bad package json is not a crash`() {
        write("package.json", "{ not json")
        assertEquals(PackageManager.NPM, PackageManager.detect(root, root))
    }

    @Test
    fun `each manager runs a local binary its own way`() {
        assertEquals(emptyList<String>(), PackageManager.NPM.prefix)
        assertEquals("npx", PackageManager.NPM.executable)
        assertEquals(listOf("exec"), PackageManager.PNPM.prefix)
        assertEquals(listOf("x"), PackageManager.BUN.prefix)
        assertEquals(emptyList<String>(), PackageManager.YARN.prefix)
    }

    // ---- app folders ------------------------------------------------------------------------

    @Test
    fun `a single app at the root is found as dot`() {
        write("package.json", app)
        assertEquals(listOf("."), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun `apps inside a monorepo are found, libraries and node_modules are not`() {
        write("package.json", """{"workspaces": ["apps/*", "packages/*"]}""")
        write("apps/mobile/package.json", expoApp)
        write("apps/admin/package.json", app)
        write("packages/ui/package.json", """{"dependencies": {"react": "19.3.0"}}""")
        write("node_modules/some-lib/package.json", app)
        write("apps/mobile/android/app/package.json", app)
        assertEquals(listOf("apps/admin", "apps/mobile"), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun `depth is bounded`() {
        write("a/b/c/d/package.json", app) // depth 4: found
        write("a/b/c/d/e/package.json", app) // depth 5: not searched
        assertEquals(listOf("a/b/c/d"), AppDirectoryDiscovery.discover(root))
    }

    @Test
    fun `the number of apps is bounded`() {
        (1..AppDirectoryDiscovery.MAX_RESULTS + 5).forEach { write("apps/app$it/package.json", app) }
        assertEquals(AppDirectoryDiscovery.MAX_RESULTS, AppDirectoryDiscovery.discover(root).size)
    }

    @Test
    fun `a missing root is an empty list`() {
        assertTrue(AppDirectoryDiscovery.discover(File(root, "missing")).isEmpty())
    }

    @Test
    fun `resolve refuses paths that leave the project`() {
        write("apps/mobile/package.json", app)
        File(root.parentFile, "outside-${root.name}").mkdirs()
        assertEquals(File(root, "apps/mobile").canonicalFile, AppDirectoryDiscovery.resolve(root, "apps/mobile"))
        assertEquals(root.canonicalFile, AppDirectoryDiscovery.resolve(root, "."))
        assertNull(AppDirectoryDiscovery.resolve(root, "../outside-${root.name}"))
        assertNull(AppDirectoryDiscovery.resolve(root, "apps/../../outside-${root.name}"))
        assertNull(AppDirectoryDiscovery.resolve(root, "apps/missing"))
        assertNull(AppDirectoryDiscovery.resolve(root, File(root.parentFile, "outside-${root.name}").path))
        File(root.parentFile, "outside-${root.name}").deleteRecursively()
    }

    // ---- .env profiles ----------------------------------------------------------------------

    @Test
    fun `templates and direnv files are not profiles`() {
        listOf(".env", ".env.staging", ".envrc", ".env.example", ".env.sample", ".env.template", ".env.dist", ".env.defaults", ".env.Example", "env.production")
            .forEach { write(it, "A=1") }
        assertEquals(listOf(".env", ".env.staging"), EnvProfileDiscovery.discover(root.path))
    }

    @Test
    fun `a profile name is a bare file name`() {
        assertTrue(EnvProfileDiscovery.isProfileName(".env.production.local"))
        listOf("", ".env/../secrets", "../.env", ".env.staging/x", ".env\\x", ".env..", ".env.", ".env stage", "/etc/.env")
            .forEach { assertTrue("'$it' must be refused", !EnvProfileDiscovery.isProfileName(it)) }
    }
}
