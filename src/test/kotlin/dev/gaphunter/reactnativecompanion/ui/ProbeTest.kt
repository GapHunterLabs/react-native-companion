package dev.gaphunter.reactnativecompanion.ui

import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.runner.ExecutableResolver
import dev.gaphunter.reactnativecompanion.runner.PackageManager
import dev.gaphunter.reactnativecompanion.runner.Platform
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * The read-only probes the panel runs, with real processes: `node` stands in for adb and the version checks.
 * Skipped where Node.js isn't installed. Facts that depend on this machine's hardware are checked as rules that hold
 * whatever is connected, not as exact values.
 */
class ProbeTest : BasePlatformTestCase() {

    private val node: String? = ExecutableResolver.find("node")?.path
    private lateinit var parent: File

    override fun setUp() {
        super.setUp()
        parent = createTempDirectory("rnc-probe-").toFile()
    }

    override fun tearDown() {
        try {
            parent.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun alive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    fun `test run captures stdout, stderr and the exit code`() {
        if (node == null) return
        val out = Probe.run(node, "-e", "console.log('out');console.error('err');process.exit(3)")!!
        assertEquals("out", out.stdout.trim())
        assertEquals("err", out.stderr.trim())
        assertEquals(3, out.exitCode)
    }

    fun `test an argument with spaces reaches the process as one argument`() {
        if (node == null) return
        val out = Probe.run(node, "-e", "console.log(process.argv.length + '|' + process.argv[1])", "two words here")!!
        assertEquals("2|two words here", out.stdout.trim())
    }

    fun `test a missing executable is null, never an exception`() {
        assertNull(Probe.run(File(parent, "no-such-tool.exe").path, "--version"))
        assertNull(Probe.run("definitely-not-a-real-tool-name", "--version"))
    }

    /** An adb that hangs must not leave a process behind for every Refresh. */
    fun `test a probe that times out is null and its process is gone`() {
        if (node == null) return
        val pidFile = File(parent, "pid.txt")
        val script = "require('fs').writeFileSync(${jsString(pidFile.path)}, String(process.pid)); setInterval(()=>{}, 1000)"
        val started = System.currentTimeMillis()
        assertNull(Probe.run(node, "-e", script, timeoutMs = 1_500))
        assertTrue("returned at the timeout", System.currentTimeMillis() - started < 10_000)
        val pid = pidFile.readText().trim().toLong()
        val deadline = System.currentTimeMillis() + 10_000
        while (alive(pid) && System.currentTimeMillis() < deadline) Thread.sleep(100)
        try {
            assertFalse("the timed-out process $pid is still alive", alive(pid))
        } finally {
            ProcessHandle.of(pid).ifPresent { it.destroyForcibly() }
        }
    }

    fun `test dependencies count in the app, hoisted to the root, or with Yarn Plug'n'Play`() {
        val root = File(parent, "project").apply { mkdirs() }
        val app = File(root, "apps/mobile").apply { mkdirs() }
        assertFalse(Probe.facts(app, root, PackageManager.NPM, 8081).dependenciesInstalled)
        File(root, "node_modules").mkdirs()
        assertTrue("hoisted to the monorepo root", Probe.facts(app, root, PackageManager.NPM, 8081).dependenciesInstalled)
        File(root, "node_modules").deleteRecursively()
        File(app, ".pnp.cjs").writeText("")
        assertTrue("Yarn Plug'n'Play", Probe.facts(app, root, PackageManager.YARN, 8081).dependenciesInstalled)
        File(app, ".pnp.cjs").delete()
        File(app, "node_modules").mkdirs()
        assertTrue(Probe.facts(app, root, PackageManager.NPM, 8081).dependenciesInstalled)
    }

    /** `project-other` shares the name prefix but is a sibling: its node_modules are not this project's. */
    fun `test node_modules in a sibling folder with the same name prefix don't count`() {
        val root = File(parent, "project").apply { mkdirs() }
        val sibling = File(parent, "project-other").apply { mkdirs() }
        File(sibling, "node_modules").mkdirs()
        val app = File(sibling, "app").apply { mkdirs() }
        assertFalse(Probe.facts(app, root, PackageManager.NPM, 8081).dependenciesInstalled)
    }

    fun `test the device list follows its rules whatever is connected`() {
        val d = Probe.devices(null)
        if (d.targets == null) {
            assertNull("no adb and no simctl: nothing is claimed", d.android)
            return
        }
        val usable = d.android.orEmpty().filter { it.isUsable }.map { it.serial }
        assertEquals(usable, d.targets!!.filter { it.platform == Platform.ANDROID }.map { it.id })
        assertEquals(d.android.orEmpty().count { it.state == "unauthorized" }, d.unauthorized)
        assertEquals(d.android.orEmpty().count { it.state == "offline" }, d.offline)
        assertTrue("iOS only on macOS", d.targets!!.none { it.platform == Platform.IOS } || System.getProperty("os.name").startsWith("Mac"))
    }

    fun `test the port check and the os are reported`() {
        val root = File(parent, "project").apply { mkdirs() }
        val f = Probe.facts(root, root, PackageManager.NPM, 8081)
        assertEquals(8081, f.devServerPort)
        assertNotNull("the port is always checked here", f.devServerPortFree)
        assertEquals(8081, Probe.defaultPort())
    }

    private fun jsString(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"
}
