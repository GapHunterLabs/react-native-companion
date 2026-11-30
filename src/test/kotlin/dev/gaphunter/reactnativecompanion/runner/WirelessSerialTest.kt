package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phones connected through wireless debugging. The serials below are the ones `adb devices -l` printed for one
 * Samsung Galaxy A32 (Android 13) connected at once over USB, over Wi-Fi by IPv4 and over Wi-Fi by IPv6. Wireless
 * serials are `ip:port`, `[ipv6]:port` or, when adb connects through mDNS, `adb-<serial>-<id>._adb-tls-connect._tcp`.
 */
class WirelessSerialTest {

    private val usb = "R58RA0HDETE"
    private val ipv4 = "192.168.1.2:39323"
    private val ipv6 = "[2001:db8::88e4:fc3a:97bc:ad32]:39323"
    private val mdns = "adb-R58RA0HDETE-Ab12Cd._adb-tls-connect._tcp"

    /** `adb devices -l` with the phone on three transports, its IPv6 address replaced by a documentation one (2001:db8::/32). */
    private val threeTransports = """
        List of devices attached
        R58RA0HDETE            device product:a32ub model:SM_A325M device:a32 transport_id:4
        192.168.1.2:39323      device product:a32ub model:SM_A325M device:a32 transport_id:3
        [2001:db8::88e4:fc3a:97bc:ad32]:39323 device product:a32ub model:SM_A325M device:a32 transport_id:5
    """.trimIndent()

    @Test
    fun anIpv4WirelessSerialIsListedWithItsModel() {
        val devices = DeviceOutputParser.parseAdbDevices(threeTransports)
        val wifi = devices.single { it.serial == ipv4 }
        assertTrue(wifi.isUsable)
        assertFalse(wifi.isEmulator)
        assertEquals("SM A325M ($ipv4)", wifi.displayName)
    }

    @Test
    fun anIpv6WirelessSerialIsListedToo() {
        val serials = DeviceOutputParser.parseAdbDevices(threeTransports).map { it.serial }
        assertEquals(listOf(usb, ipv4, ipv6), serials)
    }

    @Test
    fun plainAdbDevicesWithTabsKeepsTheWirelessSerial() {
        val devices = DeviceOutputParser.parseAdbDevices("List of devices attached\n$usb\tdevice\n$ipv4\tdevice\n$ipv6\toffline\n")
        assertEquals(listOf(AndroidDevice(usb, "device"), AndroidDevice(ipv4, "device"), AndroidDevice(ipv6, "offline")), devices)
        assertFalse(devices[2].isUsable)
    }

    @Test
    fun aLinkLocalIpv6SerialWithAZoneIsListed() {
        val serial = "[fe80::6852:12ff:fe7c:a521%wlan0]:5555"
        assertEquals(listOf(serial), DeviceOutputParser.parseAdbDevices("List of devices attached\n$serial\tdevice\n").map { it.serial })
    }

    @Test
    fun anMdnsSerialIsListed() {
        val devices = DeviceOutputParser.parseAdbDevices("List of devices attached\n$mdns\tdevice\n")
        assertEquals(listOf(mdns), devices.map { it.serial })
    }

    @Test
    fun wirelessSerialsReachTheCliAsOneArgument() {
        for (serial in listOf(ipv4, ipv6, mdns)) {
            val device = DeviceTarget(Platform.ANDROID, serial, "SM A325M")
            assertEquals(serial, listOf("react-native", "run-android", "--deviceId", serial),
                CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, Action.RUN_ANDROID, device))
            assertEquals(serial, listOf("expo", "run:android", "--device", serial),
                CommandPlan.npxArguments(ProjectKind.EXPO, Action.RUN_ANDROID, device))
        }
    }

    /** A serial is passed to a CLI as an argument: anything adb never prints is dropped, never passed on. */
    @Test
    fun serialsAdbNeverPrintsAreDropped() {
        val hostile = listOf(
            "[2001:db8::1]:39323&calc", "[2001:db8::1]", "[2001:db8::1]:", "2001:db8::1]:5555", "[2001:db8::1:5555", "[]:5555",
            "[ev\$(id)il]:5555", "[2001:db8::1]:5555]", "--help", "-s", "-Dfoo=bar",
        )
        for (serial in hostile) {
            assertEquals(serial, emptyList<AndroidDevice>(), DeviceOutputParser.parseAdbDevices("List of devices attached\n$serial\tdevice\n"))
        }
    }

    /** Same phone on three transports: three entries today, each runnable on its own. Unifying them is a separate change. */
    @Test
    fun eachTransportOfOnePhoneIsItsOwnTarget() {
        val targets = DeviceOutputParser.parseAdbDevices(threeTransports).map { DeviceTarget(Platform.ANDROID, it.serial, it.displayName) }
        assertEquals(targets.size, targets.toSet().size)
        assertFalse(targets[0] == targets[1])
    }
}
