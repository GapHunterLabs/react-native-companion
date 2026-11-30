package dev.gaphunter.reactnativecompanion.runner

/**
 * Marketplace reviews of the leading paid alternative describe its iOS
 * simulator/Android emulator integration as "full of bugs", with buttons
 * that "mostly don't work". Parsing the real output of
 * `adb devices -l` and `xcrun simctl list devices` ourselves, rather than
 * whatever the incumbent does, is the actual fix -- kept as pure text
 * parsing (no process execution here) so it's testable without a real
 * adb/Xcode install.
 */
data class AndroidDevice(val serial: String, val state: String, val model: String? = null) {
    val isUsable: Boolean get() = state == "device"

    /** `adb devices -l` writes `model:SM_A325M`: adb's own underscores stand for spaces. */
    val displayName: String get() = model?.replace('_', ' ')?.let { "$it ($serial)" } ?: serial

    val isEmulator: Boolean get() = serial.startsWith("emulator-")

    /** Connected through wireless debugging: `ip:port`, `[ipv6]:port` or an mDNS name. USB serials have no `:`. */
    val isWireless: Boolean get() = ':' in serial || "._adb-tls-connect." in serial
}

data class IosSimulator(val udid: String, val name: String, val state: String, val runtime: String? = null) {
    val isBooted: Boolean get() = state == "Booted"

    /** iPhone and iPad simulators only: `run-ios` / `run:ios` can't target tvOS, watchOS or visionOS. */
    val isIos: Boolean get() = runtime == null || runtime.startsWith("iOS")
}

object DeviceOutputParser {

    /**
     * Serials adb prints: USB serials, `emulator-5554`, `ip:port`, mDNS names (`adb-<serial>-<id>._adb-tls-connect._tcp`)
     * and wireless debugging over IPv6 (`[2001:db8::ad32]:39323`, optionally with a zone such as `%wlan0`). A serial
     * starts with a letter or digit: one starting with `-` would reach the CLI as an option, not as a device.
     */
    val SAFE_SERIAL = Regex("""^(?:[A-Za-z0-9][A-Za-z0-9._:\-]*|\[[0-9A-Fa-f:.]+(?:%[A-Za-z0-9._\-]+)?]:\d{1,5})$""")

    /** A simulator UDID. */
    val SAFE_UDID = Regex("""^[0-9A-Fa-f]{8}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{4}-[0-9A-Fa-f]{12}$""")

    /**
     * `adb devices -l` output looks like:
     * ```
     * List of devices attached
     * R58RA0HDETE            device usb:1-1 product:a32ub model:SM_A325M device:a32 transport_id:1
     * emulator-5554          device product:sdk_gphone64_x86_64 model:sdk_gphone64_x86_64 transport_id:2
     * R58M12ABCDE            unauthorized usb:1-2 transport_id:3
     * ```
     * Plain `adb devices` (no `-l`) has the same first two columns. Lines
     * before the header (`* daemon started successfully`) are skipped, and a
     * serial with characters adb never prints is dropped, so nothing odd ever
     * reaches a command line.
     */
    fun parseAdbDevices(output: String): List<AndroidDevice> {
        val lines = output.lines()
        // Without the header adb printed an error ("error: protocol fault", "cannot connect to daemon"): its words
        // are not serials, so there is no list to read.
        val header = lines.indexOfFirst { it.trim().startsWith("List of devices attached") }
        if (header < 0) return emptyList()
        val body = lines.drop(header + 1)
        return body.mapNotNull { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("*")) return@mapNotNull null
            val parts = line.split(Regex("\\s+"))
            if (parts.size < 2 || !SAFE_SERIAL.matches(parts[0])) return@mapNotNull null
            // "no permissions (...)" is the one multi-word state adb prints (Linux, missing udev rules).
            val state = if (parts[1] == "no" && parts.getOrNull(2) == "permissions") "no permissions" else parts[1]
            val model = parts.drop(2).firstOrNull { it.startsWith("model:") }?.removePrefix("model:")?.takeIf { it.isNotBlank() }
            AndroidDevice(parts[0], state, model)
        }
    }

    /**
     * `xcrun simctl list devices` output looks like:
     * ```
     * == Devices ==
     * -- iOS 17.0 --
     *     iPhone 15 (12345678-1234-1234-1234-123456789012) (Shutdown)
     *     iPhone 15 Pro (87654321-4321-4321-4321-210987654321) (Booted)
     * -- tvOS 17.0 --
     *     Apple TV (ABCDEF12-3456-7890-ABCD-EF1234567890) (Shutdown)
     * ```
     * Section headers (`-- iOS 17.0 --`) become the [IosSimulator.runtime] of
     * the devices below them. Unavailable devices (`(Shutdown) (unavailable,
     * runtime profile not found)`) don't match the device line shape and are
     * skipped.
     */
    // The state can be two words while a simulator changes ("Shutting Down"); an unavailable line ends in
    // "(unavailable, ...)", whose comma no state has, so it still doesn't match.
    private val SIMCTL_DEVICE_LINE = Regex("""^\s*(.+?)\s+\(([0-9A-Fa-f-]{36})\)\s+\(([A-Za-z]+(?: [A-Za-z]+)*)\)\s*$""")
    private val SIMCTL_RUNTIME_HEADER = Regex("""^\s*--\s*(.+?)\s*--\s*$""")

    fun parseSimctlDevices(output: String): List<IosSimulator> {
        var runtime: String? = null
        return output.lineSequence()
            .mapNotNull { line ->
                SIMCTL_RUNTIME_HEADER.matchEntire(line)?.let {
                    runtime = it.groupValues[1]
                    return@mapNotNull null
                }
                SIMCTL_DEVICE_LINE.matchEntire(line)?.let {
                    IosSimulator(udid = it.groupValues[2], name = it.groupValues[1], state = it.groupValues[3], runtime = runtime)
                }
            }
            .filter { SAFE_UDID.matches(it.udid) }
            .toList()
    }

    private val AVD_NAME = Regex("""^[A-Za-z0-9._-]+$""")

    /**
     * `emulator -list-avds` prints one AVD name per line. Newer emulators
     * also print log lines (`INFO    | Storing crashdata in: ...`), which
     * aren't names and are skipped.
     */
    fun parseAvdList(output: String): List<String> =
        output.lines().map { it.trim() }.filter { AVD_NAME.matches(it) }.distinct()

    /** `adb -s <serial> shell getprop sys.boot_completed` prints `1` once Android finished booting. */
    fun isBootCompleted(output: String): Boolean = output.trim() == "1"
}
