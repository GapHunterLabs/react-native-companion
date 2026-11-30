package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Check Environment at its edges: a rule that holds for every combination of facts (a warning or a failure always
 * says how to fix it), which advice wins when devices are in mixed states, a phone on Wi-Fi, and version strings as
 * real tools print them.
 */
class DoctorEdgeTest {

    private val a32 = AndroidDevice("R58RA0HDETE", "device", "SM_A325M")

    private fun facts(
        os: Doctor.Os = Doctor.Os.WINDOWS,
        node: String? = "v22.23.4\n",
        pm: PackageManager = PackageManager.NPM,
        pmFound: Boolean = true,
        deps: Boolean = true,
        sdk: String? = "C:\\Sdk",
        adb: Boolean = true,
        devices: List<AndroidDevice>? = listOf(a32),
        java: String? = "openjdk version \"21.0.11\" 2025-04-15 LTS",
        xcrun: Boolean = false,
        sims: List<IosSimulator>? = null,
        port: Int = 8081,
        portFree: Boolean? = true,
        androidHome: Boolean = true,
    ) = Doctor.Facts(os, node, pm, pmFound, deps, sdk, adb, devices, java, xcrun, sims, port, portFree, androidHome)

    private fun check(f: Doctor.Facts, label: String) = Doctor.evaluate(f).single { it.label == label }

    @Test
    fun everyWarningAndFailureSaysHowToFixIt() {
        val nodes = listOf(null, "garbage", "v16.20.0", "v18.20.0", "v22.1.0")
        val javas = listOf(null, "nonsense", "java version \"1.8.0_391\"", "openjdk version \"21.0.1\"")
        val deviceSets = listOf(null, emptyList(), listOf(a32), listOf(AndroidDevice("X", "unauthorized")),
            listOf(AndroidDevice("X", "offline")), listOf(AndroidDevice("X", "no permissions")))
        var combinations = 0
        for (os in Doctor.Os.entries) for (node in nodes) for (java in javas) for (devices in deviceSets)
            for (pmFound in listOf(true, false)) for (adb in listOf(true, false)) for (portFree in listOf(null, true, false)) {
                val f = facts(os = os, node = node, java = java, devices = devices, pmFound = pmFound, adb = adb, portFree = portFree,
                    deps = pmFound, sdk = if (adb) "C:\\Sdk" else null, xcrun = adb, sims = if (adb) emptyList() else null)
                for (c in Doctor.evaluate(f)) {
                    if (c.status == Doctor.Status.WARNING || c.status == Doctor.Status.ERROR) {
                        assertNotNull("${c.label}: ${c.detail} has no fix ($os)", c.fix)
                        assertTrue("${c.label}: empty fix", c.fix!!.isNotBlank())
                    }
                }
                combinations++
            }
        assertTrue(combinations > 1_000)
    }

    @Test
    fun checksComeInAFixedOrderWithUniqueLabels() {
        val labels = Doctor.evaluate(facts(deps = false)).map { it.label }
        assertEquals(listOf("Node.js", "Package manager", "Dependencies", "Android SDK", "Android devices", "Java", "iOS", "Dev server port"), labels)
        assertEquals("Dependencies only shows when it's a problem", false, "Dependencies" in Doctor.evaluate(facts()).map { it.label })
    }

    @Test
    fun withMixedDeviceStatesTheBlockingOneWinsAndCountsAreRight() {
        val mixed = listOf(a32, AndroidDevice("A", "unauthorized"), AndroidDevice("B", "offline"), AndroidDevice("C", "no permissions"))
        val c = check(facts(devices = mixed), "Android devices")
        assertEquals("1 ready, 1 unauthorized", c.detail)
        val noUnauthorized = check(facts(devices = mixed.filter { it.state != "unauthorized" }), "Android devices")
        assertEquals("1 ready, 1 without permissions", noUnauthorized.detail)
        val onlyOffline = check(facts(devices = listOf(a32, AndroidDevice("B", "offline"), AndroidDevice("D", "offline"))), "Android devices")
        assertEquals("1 ready, 2 offline", onlyOffline.detail)
        assertEquals("2 ready", check(facts(devices = listOf(a32, AndroidDevice("192.168.1.2:39323", "device"))), "Android devices").detail)
    }

    /** "Reconnect the cable" can't help a phone connected over Wi-Fi: wireless debugging reconnects with `adb connect`. */
    @Test
    fun anOfflinePhoneOnWifiGetsWirelessAdvice() {
        val fix = check(facts(devices = listOf(AndroidDevice("192.168.1.2:39323", "offline"))), "Android devices").fix!!
        assertTrue(fix, "adb connect" in fix && "Wireless debugging" in fix)
        assertFalse(fix, "cable" in fix)
    }

    @Test
    fun aCablePhoneKeepsTheCableAdviceAndBothTogetherGetBoth() {
        val usb = check(facts(devices = listOf(AndroidDevice("R58RA0HDETE", "offline"))), "Android devices").fix!!
        assertTrue(usb, "Reconnect the cable" in usb)
        assertFalse(usb, "adb connect" in usb)
        val both = check(facts(devices = listOf(AndroidDevice("R58RA0HDETE", "offline"), AndroidDevice("[2001:db8::1]:5555", "offline"))), "Android devices").fix!!
        assertTrue(both, "Reconnect the cable" in both && "adb connect" in both)
    }

    @Test
    fun wirelessSerialsAreToldApartFromUsbAndEmulators() {
        for (serial in listOf("192.168.1.2:39323", "[2001:db8::ad32]:39323", "adb-R58RA0HDETE-Ab12Cd._adb-tls-connect._tcp")) {
            assertTrue(serial, AndroidDevice(serial, "device").isWireless)
        }
        for (serial in listOf("R58RA0HDETE", "emulator-5554")) assertFalse(serial, AndroidDevice(serial, "device").isWireless)
    }

    @Test
    fun nodeVersionsAsToolsPrintThem() {
        assertEquals(22, Doctor.nodeMajor("v22.1.0\r\n"))
        assertEquals(22, Doctor.nodeMajor("22.1.0"))
        assertEquals(100, Doctor.nodeMajor("v100.0.0"))
        assertEquals(0, Doctor.nodeMajor("v0.10.48"))
        assertNull("no minor version", Doctor.nodeMajor("v22"))
        assertNull(Doctor.nodeMajor(""))
        assertNull(Doctor.nodeMajor(null))
        assertEquals(Doctor.Status.ERROR, check(facts(node = "v0.10.48"), "Node.js").status)
        assertEquals(Doctor.Status.WARNING, check(facts(node = "v22"), "Node.js").status)
    }

    @Test
    fun javaVersionsAsToolsPrintThem() {
        assertEquals(21, Doctor.javaMajor("Picked up JAVA_TOOL_OPTIONS: -Dfile.encoding=UTF-8\nopenjdk version \"21.0.1\" 2023-10-17"))
        assertEquals(25, Doctor.javaMajor("openjdk version \"25-ea\" 2025-09-16"))
        assertEquals(21, Doctor.javaMajor("openjdk version \"21\" 2023-09-19"))
        assertEquals(17, Doctor.javaMajor("openjdk version \"17.0.9+9\""))
        assertEquals(9, Doctor.javaMajor("java version \"9.0.4\""))
        assertEquals(8, Doctor.javaMajor("java version \"1.8.0_391\""))
        assertNull("the `--version` format has no quotes", Doctor.javaMajor("openjdk 21.0.1 2023-10-17"))
        assertNull(Doctor.javaMajor("java version \"\""))
        assertEquals(Doctor.Status.ERROR, check(facts(java = "java version \"9.0.4\""), "Java").status)
    }

    @Test
    fun theDevServerCheckNamesTheConfiguredPort() {
        assertEquals("8082 is in use", check(facts(port = 8082, portFree = false), "Dev server port").detail)
        assertEquals("8082 not checked", check(facts(port = 8082, portFree = null), "Dev server port").detail)
    }

    @Test
    fun theDependenciesFixUsesTheProjectsOwnManager() {
        for (pm in PackageManager.entries) {
            val fix = check(facts(pm = pm, deps = false), "Dependencies").fix!!
            assertTrue("$pm: $fix", Doctor.installCommand(pm) in fix)
            assertTrue(Doctor.installCommand(pm).startsWith(pm.displayName.lowercase()))
        }
    }

    @Test
    fun iosOnMacCountsOnlyIosSimulators() {
        val sims = listOf(
            IosSimulator("U1", "iPhone 15", "Booted", "iOS 17.0"),
            IosSimulator("U2", "iPad Air", "Shutdown", "iOS 17.0"),
            IosSimulator("U3", "Apple TV", "Booted", "tvOS 17.0"),
        )
        assertEquals("2 simulators, 1 booted", check(facts(os = Doctor.Os.MAC, xcrun = true, sims = sims), "iOS").detail)
        val tvOnly = check(facts(os = Doctor.Os.MAC, xcrun = true, sims = sims.takeLast(1)), "iOS")
        assertEquals(Doctor.Status.WARNING, tvOnly.status)
        assertEquals(Doctor.Status.INFO, check(facts(os = Doctor.Os.LINUX), "iOS").status)
    }
}
