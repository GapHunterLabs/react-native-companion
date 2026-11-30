package dev.gaphunter.reactnativecompanion.runner

import com.intellij.execution.ExecutionException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File

class DoctorAndBootTest {

    private fun facts(
        os: Doctor.Os = Doctor.Os.WINDOWS,
        node: String? = "v22.23.4\n",
        pmFound: Boolean = true,
        deps: Boolean = true,
        sdk: String? = "C:\\Sdk",
        adb: Boolean = true,
        devices: List<AndroidDevice>? = listOf(AndroidDevice("R58RA0HDETE", "device", "SM_A325M")),
        java: String? = "openjdk version \"21.0.11\" 2025-04-15 LTS",
        xcrun: Boolean = false,
        sims: List<IosSimulator>? = null,
        portFree: Boolean? = true,
    ) = Doctor.Facts(os, node, PackageManager.NPM, pmFound, deps, sdk, adb, devices, java, xcrun, sims, 8081, portFree)

    private fun status(f: Doctor.Facts, label: String) = Doctor.evaluate(f).single { it.label == label }.status

    @Test
    fun `a ready Windows machine is all OK except iOS, which says why`() {
        val checks = Doctor.evaluate(facts())
        assertEquals(Doctor.Status.INFO, checks.single { it.label == "iOS" }.status)
        assertTrue(checks.single { it.label == "iOS" }.detail.contains("macOS"))
        assertTrue(checks.filter { it.label != "iOS" }.all { it.status == Doctor.Status.OK })
        assertTrue("no Dependencies line when they're installed", checks.none { it.label == "Dependencies" })
    }

    @Test
    fun `node versions at each boundary`() {
        assertEquals(Doctor.Status.ERROR, status(facts(node = null), "Node.js"))
        assertEquals(Doctor.Status.ERROR, status(facts(node = "v17.9.1"), "Node.js"))
        assertEquals(Doctor.Status.WARNING, status(facts(node = "v18.0.0"), "Node.js"))
        assertEquals(Doctor.Status.WARNING, status(facts(node = "v19.9.0"), "Node.js"))
        assertEquals(Doctor.Status.OK, status(facts(node = "v20.0.0"), "Node.js"))
        assertEquals(Doctor.Status.WARNING, status(facts(node = "garbage"), "Node.js"))
    }

    @Test
    fun `java versions at each boundary, old and new formats`() {
        assertEquals(Doctor.Status.WARNING, status(facts(java = null), "Java"))
        assertEquals(Doctor.Status.ERROR, status(facts(java = "java version \"1.8.0_391\""), "Java"))
        assertEquals(Doctor.Status.ERROR, status(facts(java = "openjdk version \"16.0.2\" 2021-07-20"), "Java"))
        assertEquals(Doctor.Status.OK, status(facts(java = "openjdk version \"17\" 2021-09-14"), "Java"))
        assertEquals(Doctor.Status.OK, status(facts(java = "openjdk version \"25.0.5\" 2026-10-21"), "Java"))
        assertEquals(Doctor.Status.WARNING, status(facts(java = "no version here"), "Java"))
        assertEquals(8, Doctor.javaMajor("java version \"1.8.0_391\""))
        assertEquals(21, Doctor.javaMajor("openjdk version \"21-ea\""))
        assertNull(Doctor.javaMajor(null))
        assertNull(Doctor.nodeMajor(""))
    }

    @Test
    fun `missing pieces each give a fix`() {
        val checks = Doctor.evaluate(facts(pmFound = false, deps = false, sdk = null, adb = false, portFree = false))
        listOf("Package manager", "Dependencies", "Android SDK", "Android devices", "Dev server port").forEach { label ->
            val c = checks.single { it.label == label }
            assertTrue("$label is flagged", c.status >= Doctor.Status.WARNING)
            assertTrue("$label has a fix", !c.fix.isNullOrBlank())
        }
        assertEquals(Doctor.Status.ERROR, checks.single { it.label == "Package manager" }.status)
        assertTrue(checks.single { it.label == "Dependencies" }.fix!!.contains("npm install"))
    }

    @Test
    fun `each android device state has its own advice`() {
        fun d(state: String) = facts(devices = listOf(AndroidDevice("X1", state)))
        assertTrue(Doctor.evaluate(d("unauthorized")).single { it.label == "Android devices" }.fix!!.contains("Allow USB debugging"))
        assertTrue(Doctor.evaluate(d("offline")).single { it.label == "Android devices" }.fix!!.contains("Reconnect"))
        assertTrue(Doctor.evaluate(d("no permissions")).single { it.label == "Android devices" }.fix!!.contains("udev"))
        assertEquals(Doctor.Status.INFO, status(facts(devices = emptyList()), "Android devices"))
        assertEquals(Doctor.Status.WARNING, status(facts(devices = null), "Android devices"))
    }

    @Test
    fun `macOS checks xcrun and the iOS simulators only`() {
        val iphone = IosSimulator("12345678-1234-1234-1234-123456789012", "iPhone 16", "Booted", "iOS 18.0")
        val tv = IosSimulator("22345678-1234-1234-1234-123456789012", "Apple TV", "Shutdown", "tvOS 18.0")
        assertEquals(Doctor.Status.WARNING, status(facts(os = Doctor.Os.MAC, xcrun = false), "iOS"))
        assertEquals(Doctor.Status.WARNING, status(facts(os = Doctor.Os.MAC, xcrun = true, sims = listOf(tv)), "iOS"))
        assertEquals(Doctor.Status.WARNING, status(facts(os = Doctor.Os.MAC, xcrun = true, sims = null), "iOS"))
        val ok = Doctor.evaluate(facts(os = Doctor.Os.MAC, xcrun = true, sims = listOf(iphone, tv))).single { it.label == "iOS" }
        assertEquals(Doctor.Status.OK, ok.status)
        assertEquals("1 simulators, 1 booted", ok.detail)
        assertEquals(Doctor.Status.INFO, status(facts(os = Doctor.Os.LINUX), "iOS"))
    }

    @Test
    fun `an SDK found without ANDROID_HOME says the plugin passes it`() {
        val c = Doctor.evaluate(facts().copy(androidHomeSet = false)).single { it.label == "Android SDK" }
        assertEquals(Doctor.Status.OK, c.status)
        assertTrue(c.detail.contains("ANDROID_HOME isn't set"))
        assertFalse(Doctor.evaluate(facts()).single { it.label == "Android SDK" }.detail.contains("ANDROID_HOME"))
    }

    @Test
    fun `the extra environment reaches the spec`() {
        val spec = ReactNativeCommandRunner.plan(PackageManager.NPM, listOf("expo", "run:android"), File("."), null, mapOf("ANDROID_HOME" to "/sdk"), resolve = { File("/bin/npx") })
        assertEquals(mapOf("ANDROID_HOME" to "/sdk"), spec.extraEnvironment)
        assertFalse("the display line never shows environment values", spec.displayLine.contains("/sdk"))
    }

    @Test
    fun `an unchecked port is not claimed free`() {
        assertEquals(Doctor.Status.INFO, status(facts(portFree = null), "Dev server port"))
    }

    // ---- planning a command -----------------------------------------------------------------

    @Test
    fun `a missing package manager fails before anything starts, naming it`() {
        try {
            ReactNativeCommandRunner.plan(PackageManager.PNPM, listOf("expo", "start"), File("."), resolve = { null })
            fail("expected an ExecutionException")
        } catch (e: ExecutionException) {
            assertTrue(e.message!!.contains("`pnpm`"))
        }
    }

    @Test
    fun `the plan puts the manager's prefix first and keeps arguments separate`() {
        val spec = ReactNativeCommandRunner.plan(PackageManager.PNPM, listOf("expo", "run:ios", "--device", "iPhone 15 Pro"), File("."), resolve = { File("/usr/bin/$it") })
        assertEquals(listOf("exec", "expo", "run:ios", "--device", "iPhone 15 Pro"), spec.arguments)
        assertEquals("pnpm exec expo run:ios --device \"iPhone 15 Pro\"", spec.displayLine)
    }

    @Test
    fun `the display line names the env file, never its values`() {
        val spec = ReactNativeCommandRunner.plan(PackageManager.NPM, listOf("react-native", "run-android"), File("."), ".env.staging", resolve = { File("C:\\nodejs\\npx.cmd") })
        assertEquals("ENVFILE=.env.staging npx react-native run-android", spec.displayLine)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `an env file that is a path is refused`() {
        ReactNativeCommandRunner.plan(PackageManager.NPM, listOf("react-native", "start"), File("."), "../.env", resolve = { File("/bin/npx") })
    }

    // ---- emulator boot wait -----------------------------------------------------------------

    private class FakeClock {
        var t = 0L
        val now: () -> Long = { t }
        val sleep: (Long) -> Unit = { t += it }
    }

    @Test
    fun `waits for a new emulator, then for boot completed`() {
        val clock = FakeClock()
        var calls = 0
        val result = EmulatorBoot.waitForBoot(
            before = setOf("R58RA0HDETE", "emulator-5554"),
            runAdb = { args ->
                calls++
                when {
                    args.first() == "devices" && clock.t < 4_000 -> "List of devices attached\nR58RA0HDETE device\nemulator-5554 device\n"
                    args.first() == "devices" -> "List of devices attached\nR58RA0HDETE device\nemulator-5554 device\nemulator-5556 offline\n"
                    args.contains("getprop") && clock.t < 10_000 -> "\n"
                    else -> "1\n"
                }
            },
            emulatorAlive = { true },
            now = clock.now,
            sleep = clock.sleep,
        )
        assertEquals("the already running emulator-5554 is never taken for the new one", EmulatorBoot.Result.Booted("emulator-5556"), result)
        assertTrue(calls > 3)
    }

    @Test
    fun `an emulator that exits ends the wait`() {
        val clock = FakeClock()
        val result = EmulatorBoot.waitForBoot(emptySet(), { "List of devices attached\n" }, { clock.t < 6_000 }, now = clock.now, sleep = clock.sleep)
        assertEquals(EmulatorBoot.Result.EmulatorExited, result)
    }

    @Test
    fun `the wait has a deadline even if adb never answers`() {
        val clock = FakeClock()
        val result = EmulatorBoot.waitForBoot(emptySet(), { null }, { true }, timeoutMs = 20_000, now = clock.now, sleep = clock.sleep)
        assertEquals(EmulatorBoot.Result.TimedOut, result)
        assertFalse(clock.t > 22_000)
    }

    @Test
    fun `an unauthorized new serial is not an emulator to wait for`() {
        assertNull(EmulatorBoot.newEmulatorSerial(emptySet(), listOf(AndroidDevice("emulator-5554", "unauthorized"))))
        assertNull(EmulatorBoot.newEmulatorSerial(emptySet(), listOf(AndroidDevice("R58RA0HDETE", "device"))))
        assertEquals("emulator-5554", EmulatorBoot.newEmulatorSerial(emptySet(), listOf(AndroidDevice("emulator-5554", "offline"))))
    }
}
