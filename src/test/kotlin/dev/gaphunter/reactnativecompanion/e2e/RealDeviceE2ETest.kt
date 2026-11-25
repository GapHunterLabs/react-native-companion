package dev.gaphunter.reactnativecompanion.e2e

import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.runner.Action
import dev.gaphunter.reactnativecompanion.runner.CommandPlan
import dev.gaphunter.reactnativecompanion.runner.Doctor
import dev.gaphunter.reactnativecompanion.runner.PackageManager
import dev.gaphunter.reactnativecompanion.runner.Platform
import dev.gaphunter.reactnativecompanion.runner.PortProbe
import dev.gaphunter.reactnativecompanion.runner.ProjectKind
import dev.gaphunter.reactnativecompanion.runner.ReactNativeCommandRunner
import dev.gaphunter.reactnativecompanion.runner.RunOptions
import dev.gaphunter.reactnativecompanion.ui.Probe
import dev.gaphunter.reactnativecompanion.ui.ProcessSession
import dev.gaphunter.reactnativecompanion.ui.SessionStep
import java.io.File

/**
 * End to end on a real device, emulator or simulator, with a real React
 * Native or Expo app: the same planning the tool window's buttons use, real
 * `npx`, real Gradle or Xcode, real `adb` or `simctl`. Opt-in, because it
 * needs the device and takes minutes:
 *
 * ```
 * RNC_E2E_APP=/path/to/app RNC_E2E_DEVICE=<adb serial | simulator udid | auto> \
 *   RNC_E2E_PACKAGE=<application id> ./gradlew test --tests '*RealDeviceE2ETest*'
 * ```
 *
 * RNC_E2E_PLATFORM is `android` (default) or `ios`; `auto` picks the first
 * device of that platform the picker would list. RNC_E2E_MINUTES is the
 * build timeout (default 45).
 */
class RealDeviceE2ETest : BasePlatformTestCase() {

    private val appPath: String? = System.getenv("RNC_E2E_APP")
    private val wanted: String? = System.getenv("RNC_E2E_DEVICE") ?: System.getenv("RNC_E2E_SERIAL")
    private val packageId: String? = System.getenv("RNC_E2E_PACKAGE")
    private val platform = if (System.getenv("RNC_E2E_PLATFORM") == "ios") Platform.IOS else Platform.ANDROID
    private val minutes: Long = System.getenv("RNC_E2E_MINUTES")?.toLongOrNull() ?: 45

    private fun waitUntil(timeoutMs: Long, what: String, s: ProcessSession?, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what\n" + (s?.let { tail(it) } ?: ""))
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(1_000)
        }
    }

    private fun tail(s: ProcessSession) = s.buffer.snapshot().takeLast(80).joinToString("\n") { it.text }

    private fun session(title: String, step: SessionStep): ProcessSession {
        val s = ProcessSession(project, title, listOf(step), { emptyList() }, {}, {}, {}, {})
        Disposer.register(testRootDisposable, s)
        return s
    }

    private fun installed(id: String, pkg: String, adb: String?): Boolean = when (platform) {
        Platform.ANDROID -> Probe.run(adb!!, "-s", id, "shell", "pm", "list", "packages", pkg)?.stdout?.lines()?.any { it.trim() == "package:$pkg" } == true
        Platform.IOS -> Probe.run("xcrun", "simctl", "get_app_container", id, pkg)?.exitCode == 0
    }

    /** The app is open: a process of it runs on the device. */
    private fun running(id: String, pkg: String, adb: String?): Boolean = when (platform) {
        Platform.ANDROID -> Probe.run(adb!!, "-s", id, "shell", "pidof", pkg)?.stdout?.trim()?.isNotEmpty() == true
        Platform.IOS -> Probe.run("xcrun", "simctl", "spawn", id, "launchctl", "list")?.stdout?.contains("UIKitApplication:$pkg") == true
    }

    fun `test run on the device, the app opens, then stop leaves no dev server behind`() {
        val app = appPath?.let { File(it) } ?: return
        val wanted = wanted ?: return
        assertTrue("app folder $app", File(app, "package.json").isFile)
        if (platform == Platform.IOS) assertTrue("iOS needs macOS", SystemInfo.isMac)

        val kind = ProjectKind.detect(File(app, "package.json").readText())
        val pm = PackageManager.detect(app, app)

        // The environment check as the user would see it.
        val checks = Doctor.evaluate(Probe.facts(app, app, pm, CommandPlan.DEFAULT_PORT))
        println("E2E environment check:\n" + checks.joinToString("\n") { "[${it.status.mark}] ${it.label}: ${it.detail}" })
        assertEquals(Doctor.Status.OK, checks.single { it.label == "Node.js" }.status)
        assertEquals(Doctor.Status.OK, checks.single { it.label == "Package manager" }.status)
        if (platform == Platform.IOS) assertEquals(Doctor.Status.OK, checks.single { it.label == "iOS" }.status)

        // The device as the picker would list it.
        val devices = Probe.devices(app)
        val candidates = devices.targets.orEmpty().filter { it.platform == platform }
        val device = if (wanted == "auto") candidates.firstOrNull { it.name.startsWith("iPhone") } ?: candidates.firstOrNull() else candidates.firstOrNull { it.id == wanted }
        assertNotNull("the picker lists $wanted: ${devices.android ?: devices.ios}", device)
        device!!
        println("E2E device: $device (${device.id})")

        assertTrue("port 8081 must be free before the test", PortProbe.isFree(CommandPlan.DEFAULT_PORT))
        val adb = if (platform == Platform.ANDROID) Probe.adb(app)!! else null
        val environment = Probe.commandEnvironment(app)
        println("E2E extra environment: $environment")
        if (packageId != null && adb != null) Probe.run(adb, "-s", device.id, "uninstall", packageId)

        // React Native CLI: the plugin's flow is "Start Dev Server" first; otherwise
        // run-android opens Metro in its own terminal window, outside the IDE.
        val server = if (kind == ProjectKind.REACT_NATIVE_CLI) {
            val start = ReactNativeCommandRunner.plan(pm, CommandPlan.npxArguments(kind, Action.START, null, RunOptions()), app, null, environment)
            session("Dev Server", SessionStep(start, null)).also {
                it.start()
                waitUntil(180_000, "the dev server", it) { !PortProbe.isFree(CommandPlan.DEFAULT_PORT) }
            }
        } else {
            null
        }

        val action = if (platform == Platform.ANDROID) Action.RUN_ANDROID else Action.RUN_IOS
        // As the panel does: with its own dev server running, the run uses it instead of starting another.
        val runOptions = if (server != null) CommandPlan.withRunningDevServer(RunOptions(), CommandPlan.DEFAULT_PORT) else RunOptions()
        val spec = ReactNativeCommandRunner.plan(pm, CommandPlan.npxArguments(kind, action, device, runOptions), app, null, environment)
        println("E2E command: ${spec.displayLine}  (${spec.executable})")
        val run = session(action.label, SessionStep(spec, device.name))
        val started = System.currentTimeMillis()
        run.start()

        waitUntil(minutes * 60_000, "the app to be installed and open", run) {
            check(run.state != ProcessSession.State.FAILED) { "run failed:\n" + tail(run) }
            if (kind == ProjectKind.REACT_NATIVE_CLI) {
                check(run.state != ProcessSession.State.STOPPED) { "run stopped:\n" + tail(run) }
            }
            packageId == null || (installed(device.id, packageId, adb) && running(device.id, packageId, adb))
        }
        println("E2E: installed and open after ${(System.currentTimeMillis() - started) / 1000} s")
        if (kind == ProjectKind.REACT_NATIVE_CLI) {
            waitUntil(120_000, "the run command to finish", run) { !run.isRunning }
            assertEquals("the run command's result\n" + tail(run), ProcessSession.State.FINISHED, run.state)
        } else {
            assertTrue("expo run keeps its bundler running", run.isRunning)
            assertFalse("the bundler listens on 8081", PortProbe.isFree(CommandPlan.DEFAULT_PORT))
        }

        // Stop everything the way the user would: the dev server must not survive.
        run.stop()
        server?.stop()
        waitUntil(30_000, "the sessions to stop", run) { !run.isRunning && server?.isRunning != true }
        waitUntil(30_000, "port 8081 to be free again", run) { PortProbe.isFree(CommandPlan.DEFAULT_PORT) }
        println("E2E output tail:\n" + tail(run))
    }
}
