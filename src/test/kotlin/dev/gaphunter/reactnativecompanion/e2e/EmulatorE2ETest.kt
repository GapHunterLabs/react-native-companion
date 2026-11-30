package dev.gaphunter.reactnativecompanion.e2e

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.DeviceOutputParser
import dev.gaphunter.reactnativecompanion.runner.EmulatorBoot
import dev.gaphunter.reactnativecompanion.ui.Probe
import dev.gaphunter.reactnativecompanion.ui.ProcessSession
import dev.gaphunter.reactnativecompanion.ui.SessionStep
import java.io.File

/**
 * Pro "Start Emulator" end to end: finds the emulator in the Android SDK,
 * lists the AVDs, starts one in a session and waits with [EmulatorBoot]
 * until Android has booted; then Stop shuts the emulator down. Opt-in:
 *
 * ```
 * RNC_E2E_AVD=<avd name> ./gradlew test --tests '*EmulatorE2ETest*'
 * ```
 *
 * RNC_E2E_EMULATOR_ARGS adds flags for a machine without a display (CI):
 * `-no-window -no-audio -gpu swiftshader_indirect`. The plugin itself
 * starts the emulator with `-avd <name>` only.
 */
class EmulatorE2ETest : BasePlatformTestCase() {

    fun `test the emulator starts, boots and stops`() {
        val avd = System.getenv("RNC_E2E_AVD") ?: return
        val extra = System.getenv("RNC_E2E_EMULATOR_ARGS")?.split(' ')?.filter { it.isNotBlank() }.orEmpty()

        val emulator = Probe.emulator(null)
        assertNotNull("the emulator is found in the Android SDK", emulator)
        val avds = DeviceOutputParser.parseAvdList(Probe.run(emulator!!, "-list-avds")!!.stdout)
        assertTrue("$avd is listed in $avds", avd in avds)
        val adb = Probe.adb(null)!!
        val before = DeviceOutputParser.parseAdbDevices(Probe.run(adb, "devices", "-l")!!.stdout).map { it.serial }.toSet()

        val session = ProcessSession(
            project, "Emulator · $avd",
            listOf(SessionStep(CommandSpec(emulator, listOf("-avd", avd) + extra, File(emulator).parentFile), null)),
            { emptyList() }, {}, {}, {}, {},
        )
        Disposer.register(testRootDisposable, session)
        session.start()

        val result = EmulatorBoot.waitForBoot(
            before = before,
            runAdb = { args -> Probe.run(adb, *args.toTypedArray(), timeoutMs = 10_000)?.takeIf { it.exitCode == 0 }?.stdout },
            emulatorAlive = { session.isRunning },
            timeoutMs = 600_000,
        )
        assertTrue("booted: $result\n" + session.buffer.snapshot().takeLast(40).joinToString("\n") { it.text }, result is EmulatorBoot.Result.Booted)
        val serial = (result as EmulatorBoot.Result.Booted).serial
        println("E2E: emulator booted as $serial")
        assertTrue(Probe.devices(null).targets.orEmpty().any { it.id == serial })

        session.stop()
        val deadline = System.currentTimeMillis() + 60_000
        while (session.isRunning && System.currentTimeMillis() < deadline) Thread.sleep(500)
        assertFalse("Stop shuts the emulator down", session.isRunning)
    }
}
