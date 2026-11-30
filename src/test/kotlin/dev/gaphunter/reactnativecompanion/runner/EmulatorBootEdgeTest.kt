package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Waiting for an emulator to boot, with a fake clock and a scripted adb: two new emulators at once, an emulator that
 * dies before adb sees it, getprop output as adb prints it on Windows, a serial that goes away, and the AVD list as
 * newer emulators print it (log lines mixed in).
 */
class EmulatorBootEdgeTest {

    private class FakeClock {
        var t = 0L
        val now: () -> Long = { t }
        val sleep: (Long) -> Unit = { t += it }
    }

    private fun devices(vararg lines: String) = "List of devices attached\n" + lines.joinToString("\n") + "\n"

    @Test
    fun withTwoNewEmulatorsTheFirstOneAdbListsIsTaken() {
        val clock = FakeClock()
        val result = EmulatorBoot.waitForBoot(
            before = emptySet(),
            runAdb = { args -> if (args.first() == "devices") devices("emulator-5556 offline", "emulator-5558 device") else "1\n" },
            emulatorAlive = { true }, now = clock.now, sleep = clock.sleep,
        )
        assertEquals(EmulatorBoot.Result.Booted("emulator-5556"), result)
    }

    @Test
    fun anEmulatorThatDiesBeforeAdbSeesItEndsTheWaitWithoutCallingAdb() {
        val clock = FakeClock()
        var calls = 0
        val result = EmulatorBoot.waitForBoot(emptySet(), { calls++; devices() }, { false }, now = clock.now, sleep = clock.sleep)
        assertEquals(EmulatorBoot.Result.EmulatorExited, result)
        assertEquals(0, calls)
    }

    @Test
    fun getpropOutputAsAdbPrintsIt() {
        assertTrue(DeviceOutputParser.isBootCompleted("1\r\n"))
        assertTrue(DeviceOutputParser.isBootCompleted("  1  "))
        for (out in listOf("", "\r\n", "0", "error: device offline", "11", "1\n1")) {
            assertFalse("[$out]", DeviceOutputParser.isBootCompleted(out))
        }
    }

    @Test
    fun anOfflineAnswerKeepsWaitingUntilTheEmulatorIsReady() {
        val clock = FakeClock()
        val result = EmulatorBoot.waitForBoot(
            before = emptySet(),
            runAdb = { args ->
                when {
                    args.first() == "devices" -> devices("emulator-5554 offline")
                    clock.t < 8_000 -> "error: device offline\n"
                    else -> "1\r\n"
                }
            },
            emulatorAlive = { true }, now = clock.now, sleep = clock.sleep,
        )
        assertEquals(EmulatorBoot.Result.Booted("emulator-5554"), result)
        assertTrue(clock.t >= 8_000)
    }

    /** Once found, a serial that adb stops answering for is not booted: the wait ends at its deadline. */
    @Test
    fun aSerialThatGoesAwayIsNeverReportedBooted() {
        val clock = FakeClock()
        val result = EmulatorBoot.waitForBoot(
            before = emptySet(),
            runAdb = { args -> if (args.first() == "devices") devices("emulator-5554 offline") else null },
            emulatorAlive = { true }, timeoutMs = 30_000, now = clock.now, sleep = clock.sleep,
        )
        assertEquals(EmulatorBoot.Result.TimedOut, result)
    }

    @Test
    fun aWirelessPhoneOrAnMdnsNameIsNotANewEmulator() {
        val now = listOf(AndroidDevice("192.168.1.2:39323", "device"), AndroidDevice("adb-R58RA0HDETE-Ab12Cd._adb-tls-connect._tcp", "device"))
        assertEquals(null, EmulatorBoot.newEmulatorSerial(emptySet(), now))
    }

    /** A wait with no time to wait is a mistake in the caller: it fails fast instead of reporting a timeout. */
    @Test
    fun aZeroOrNegativeTimeoutIsRefused() {
        for (timeout in listOf(0L, -1L)) {
            try {
                EmulatorBoot.waitForBoot(emptySet(), { devices() }, { true }, timeoutMs = timeout)
                fail("timeout $timeout was accepted")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message, e.message!!.contains("timeout"))
            }
        }
    }

    @Test
    fun theAvdListSkipsLogLinesAndRepeats() {
        val output = "INFO    | Storing crashdata in: C:\\Users\\me\\AppData\\Local\\Temp\\AndroidEmulator\\emu-crash.db\r\n" +
            "WARNING | unexpected system image feature string\r\n" +
            "Pixel_8_API_35\r\n" +
            "Medium_Phone.API-36\r\n" +
            "Pixel_8_API_35\r\n" +
            "\r\n"
        assertEquals(listOf("Pixel_8_API_35", "Medium_Phone.API-36"), DeviceOutputParser.parseAvdList(output))
        assertEquals(emptyList<String>(), DeviceOutputParser.parseAvdList(""))
        assertEquals("a name with spaces can't be an AVD", emptyList<String>(), DeviceOutputParser.parseAvdList("Pixel 8\n"))
    }
}
