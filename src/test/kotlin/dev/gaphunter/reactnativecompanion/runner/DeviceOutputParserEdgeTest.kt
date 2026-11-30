package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `adb devices -l` and `xcrun simctl list devices` as they come out on real machines: Windows line endings, daemon
 * chatter, an adb that only prints an error, every adb state, simulators mid-transition and with parentheses in
 * their names, unavailable runtimes.
 */
class DeviceOutputParserEdgeTest {

    @Test
    fun windowsLineEndingsAndDaemonMessagesAreHandled() {
        val out = "* daemon not running; starting now at tcp:5037\r\n* daemon started successfully\r\nList of devices attached\r\n" +
            "R58RA0HDETE            device product:a32ub model:SM_A325M device:a32 transport_id:4\r\n\r\n"
        assertEquals(listOf(AndroidDevice("R58RA0HDETE", "device", "SM_A325M")), DeviceOutputParser.parseAdbDevices(out))
    }

    /** An adb that only prints an error has no device list: its words are not serials. */
    @Test
    fun anAdbErrorWithoutTheListHeaderIsNoDevices() {
        for (out in listOf(
            "error: protocol fault (couldn't read status): connection reset",
            "adb server version (41) doesn't match this client (39); killing...\nerror: cannot connect to daemon",
            "cannot connect to daemon at tcp:5037: cannot connect to 127.0.0.1:5037",
        )) {
            assertEquals(out, emptyList<AndroidDevice>(), DeviceOutputParser.parseAdbDevices(out))
        }
    }

    @Test
    fun onlyTheDeviceStateIsUsable() {
        val states = listOf("device", "offline", "unauthorized", "recovery", "sideload", "bootloader", "authorizing", "connecting", "host", "rescue")
        val out = "List of devices attached\n" + states.mapIndexed { i, s -> "SERIAL$i\t$s" }.joinToString("\n")
        val devices = DeviceOutputParser.parseAdbDevices(out)
        assertEquals(states, devices.map { it.state })
        assertEquals(listOf("SERIAL0"), devices.filter { it.isUsable }.map { it.serial })
    }

    @Test
    fun aModelWithoutAValueIsNoModel() {
        val d = DeviceOutputParser.parseAdbDevices("List of devices attached\nX device product:p model: device:d\n").single()
        assertEquals(null, d.model)
        assertEquals("X", d.displayName)
    }

    @Test
    fun aThousandDevicesParseQuickly() {
        val out = "List of devices attached\n" + (1..1000).joinToString("\n") { "emulator-${5554 + it * 2}\tdevice" }
        val started = System.nanoTime()
        assertEquals(1000, DeviceOutputParser.parseAdbDevices(out).size)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    // ---- simctl ------------------------------------------------------------------------------

    @Test
    fun aNameWithParenthesesKeepsThemAndLowercaseUdidsCount() {
        val out = "== Devices ==\n-- iOS 18.2 --\n" +
            "    iPhone SE (3rd generation) (0C1B2A39-8E7D-4F6A-9B8C-7D6E5F4A3B2C) (Shutdown)\n" +
            "    iPad Pro (11-inch) (4th generation) (aabbccdd-1122-3344-5566-77889900aabb) (Booted)\n"
        val sims = DeviceOutputParser.parseSimctlDevices(out)
        assertEquals(listOf("iPhone SE (3rd generation)", "iPad Pro (11-inch) (4th generation)"), sims.map { it.name })
        assertEquals("aabbccdd-1122-3344-5566-77889900aabb", sims[1].udid)
        assertTrue(sims[1].isBooted)
    }

    /** A simulator shutting down or being created is still on the list, with its two-word state. */
    @Test
    fun aSimulatorMidTransitionIsStillListed() {
        val out = "-- iOS 18.2 --\n" +
            "    iPhone 16 (11111111-2222-3333-4444-555555555555) (Shutting Down)\n" +
            "    iPhone 16 Pro (66666666-7777-8888-9999-000000000000) (Booted)\n"
        val sims = DeviceOutputParser.parseSimctlDevices(out)
        assertEquals(listOf("Shutting Down", "Booted"), sims.map { it.state })
        assertFalse(sims[0].isBooted)
    }

    @Test
    fun anUnavailableRuntimeIsNotIos() {
        val out = "-- Unavailable: com.apple.CoreSimulator.SimRuntime.iOS-16-0 --\n" +
            "    iPhone 14 (AAAAAAAA-BBBB-CCCC-DDDD-EEEEEEEEEEEE) (Shutdown)\n" +
            "-- visionOS 2.0 --\n" +
            "    Apple Vision Pro (FFFFFFFF-0000-1111-2222-333333333333) (Shutdown)\n" +
            "-- iOS 18.2 --\n" +
            "    iPhone 16 (44444444-5555-6666-7777-888888888888) (Shutdown)\n"
        val sims = DeviceOutputParser.parseSimctlDevices(out)
        assertEquals(3, sims.size)
        assertEquals(listOf("iPhone 16"), sims.filter { it.isIos }.map { it.name })
    }

    @Test
    fun aUdidThatIsNotAUuidIsDropped() {
        val out = "-- iOS 18.2 --\n    Fake (12345678-1234-1234-1234-1234567890123) (Booted)\n    Bad (ZZZZZZZZ-ZZZZ-ZZZZ-ZZZZ-ZZZZZZZZZZZZ) (Booted)\n"
        assertEquals(emptyList<IosSimulator>(), DeviceOutputParser.parseSimctlDevices(out))
    }
}
