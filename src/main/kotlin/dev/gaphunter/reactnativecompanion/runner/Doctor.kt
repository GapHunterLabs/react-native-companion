package dev.gaphunter.reactnativecompanion.runner

/**
 * "Check environment": what a React Native or Expo run needs on this
 * machine, each with a status and, when something is missing, the fix.
 *
 * The probing (running `node --version`, `adb devices -l`, ...) happens in
 * the panel, off the UI thread; this object only turns those facts into
 * checks, so every branch is a plain unit test.
 */
object Doctor {
    enum class Status(val mark: String) { OK("OK"), INFO("INFO"), WARNING("WARN"), ERROR("FAIL") }

    data class Check(val status: Status, val label: String, val detail: String, val fix: String? = null)

    enum class Os { WINDOWS, MAC, LINUX }

    /** Everything the checks need. A null means "couldn't be read". */
    data class Facts(
        val os: Os,
        val nodeVersionOutput: String?,
        val packageManager: PackageManager,
        val packageManagerFound: Boolean,
        val dependenciesInstalled: Boolean,
        val androidSdkPath: String?,
        val adbFound: Boolean,
        val adbDevices: List<AndroidDevice>?,
        val javaVersionOutput: String?,
        val xcrunFound: Boolean,
        val iosSimulators: List<IosSimulator>?,
        val devServerPort: Int,
        val devServerPortFree: Boolean?,
        /** False when the SDK was found but neither ANDROID_HOME nor ANDROID_SDK_ROOT is set. */
        val androidHomeSet: Boolean = true,
    )

    const val MIN_NODE = 18
    const val RECOMMENDED_NODE = 20
    const val MIN_JAVA = 17

    fun evaluate(f: Facts): List<Check> {
        val checks = mutableListOf<Check>()

        val node = nodeMajor(f.nodeVersionOutput)
        checks += when {
            f.nodeVersionOutput == null ->
                Check(Status.ERROR, "Node.js", "not found on PATH", "Install the Node.js LTS from nodejs.org and restart the IDE.")
            node == null -> Check(Status.WARNING, "Node.js", "unrecognised version output", "Run `node --version` in a terminal.")
            node < MIN_NODE -> Check(Status.ERROR, "Node.js", "version $node", "React Native needs Node.js $MIN_NODE or later.")
            node < RECOMMENDED_NODE ->
                Check(Status.WARNING, "Node.js", "version $node", "Current React Native and Expo releases need Node.js $RECOMMENDED_NODE or later.")
            else -> Check(Status.OK, "Node.js", "version $node")
        }

        checks += if (f.packageManagerFound) {
            Check(Status.OK, "Package manager", "${f.packageManager.displayName} (`${f.packageManager.executable}`)")
        } else {
            Check(
                Status.ERROR, "Package manager", "${f.packageManager.displayName} detected, `${f.packageManager.executable}` not found on PATH",
                "Install ${f.packageManager.displayName}, or enable it with `corepack enable`.",
            )
        }

        if (!f.dependenciesInstalled) {
            checks += Check(Status.WARNING, "Dependencies", "not installed in the app folder", "Run `${installCommand(f.packageManager)}` in the app folder.")
        }

        checks += if (f.androidSdkPath != null) {
            Check(
                Status.OK, "Android SDK",
                f.androidSdkPath + if (f.androidHomeSet) "" else " (ANDROID_HOME isn't set: the plugin passes it to the commands it runs)",
            )
        } else {
            Check(Status.WARNING, "Android SDK", "not found", "Android builds need it. Install it and set ANDROID_HOME to its folder.")
        }

        checks += androidDevices(f)

        val java = javaMajor(f.javaVersionOutput)
        checks += when {
            f.javaVersionOutput == null ->
                Check(Status.WARNING, "Java", "not found", "Android builds need a JDK $MIN_JAVA or later: set JAVA_HOME or put `java` on PATH.")
            java == null -> Check(Status.WARNING, "Java", "unrecognised version output", "Run `java -version` in a terminal.")
            java < MIN_JAVA -> Check(Status.ERROR, "Java", "version $java", "React Native's Android build needs JDK $MIN_JAVA or later.")
            else -> Check(Status.OK, "Java", "version $java")
        }

        checks += ios(f)

        checks += when (f.devServerPortFree) {
            null -> Check(Status.INFO, "Dev server port", "${f.devServerPort} not checked")
            true -> Check(Status.OK, "Dev server port", "${f.devServerPort} is free")
            false -> Check(
                Status.WARNING, "Dev server port", "${f.devServerPort} is in use",
                "A dev server is probably still running. Stop it, or start a new one on another port.",
            )
        }
        return checks
    }

    private fun androidDevices(f: Facts): Check {
        if (!f.adbFound) {
            return Check(Status.WARNING, "Android devices", "adb not found", "Install the Android SDK platform-tools, or add them to PATH.")
        }
        val devices = f.adbDevices ?: return Check(Status.WARNING, "Android devices", "adb didn't answer", "Run `adb devices` in a terminal.")
        val usable = devices.count { it.isUsable }
        val unauthorized = devices.count { it.state == "unauthorized" }
        val offline = devices.count { it.state == "offline" }
        val noPermissions = devices.count { it.state == "no permissions" }
        return when {
            unauthorized > 0 -> Check(
                Status.WARNING, "Android devices", "$usable ready, $unauthorized unauthorized",
                "Unlock the phone and accept the \"Allow USB debugging?\" prompt, then press Refresh.",
            )
            noPermissions > 0 -> Check(
                Status.WARNING, "Android devices", "$usable ready, $noPermissions without permissions",
                "adb can't open the device: on Linux, add the Android udev rules.",
            )
            offline > 0 -> Check(Status.WARNING, "Android devices", "$usable ready, $offline offline", offlineFix(devices))
            usable == 0 -> Check(Status.INFO, "Android devices", "none connected", "Connect a phone with USB debugging on, or start an emulator.")
            else -> Check(Status.OK, "Android devices", "$usable ready")
        }
    }

    /**
     * A cable is the fix for a USB device only. A phone on wireless debugging goes offline when its screen locks or
     * the Wi-Fi drops, and its port changes when wireless debugging restarts: it reconnects with `adb connect`.
     */
    private fun offlineFix(devices: List<AndroidDevice>): String {
        val offline = devices.filter { it.state == "offline" }
        val wired = offline.any { !it.isWireless }
        val wireless = offline.any { it.isWireless }
        val cable = "Reconnect the cable, or run `adb kill-server`"
        val wifi = "On the phone, turn Wireless debugging off and on, then run `adb connect` with the address and port it shows"
        return when {
            wired && wireless -> "$cable. For a phone on Wi-Fi: ${wifi.replaceFirstChar { it.lowercase() }}. Then press Refresh."
            wireless -> "$wifi, then press Refresh."
            else -> "$cable and press Refresh."
        }
    }

    private fun ios(f: Facts): Check {
        if (f.os != Os.MAC) {
            return Check(Status.INFO, "iOS", "iOS builds need macOS with Xcode; not available on this computer")
        }
        if (!f.xcrunFound) {
            return Check(Status.WARNING, "iOS", "xcrun not found", "Install Xcode and run `xcode-select --install`.")
        }
        val sims = f.iosSimulators?.filter { it.isIos }
            ?: return Check(Status.WARNING, "iOS", "simctl didn't answer", "Run `xcrun simctl list devices` in a terminal.")
        return if (sims.isEmpty()) {
            Check(Status.WARNING, "iOS", "no iOS simulators", "Add one in Xcode > Settings > Platforms.")
        } else {
            Check(Status.OK, "iOS", "${sims.size} simulators, ${sims.count { it.isBooted }} booted")
        }
    }

    fun installCommand(pm: PackageManager): String = when (pm) {
        PackageManager.NPM -> "npm install"
        PackageManager.YARN -> "yarn install"
        PackageManager.PNPM -> "pnpm install"
        PackageManager.BUN -> "bun install"
    }

    /** `v22.23.4` -> 22. */
    fun nodeMajor(output: String?): Int? =
        output?.trim()?.let { Regex("""^v?(\d+)\.\d+""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

    /** `openjdk version "21.0.11" 2025-04-15` -> 21; `java version "1.8.0_391"` -> 8. */
    fun javaMajor(output: String?): Int? {
        val version = output?.let { Regex("""version "([^"]+)"""").find(it)?.groupValues?.get(1) } ?: return null
        val parts = version.split('.', '_', '-', '+')
        val first = parts.firstOrNull()?.toIntOrNull() ?: return null
        return if (first == 1) parts.getOrNull(1)?.toIntOrNull() else first
    }
}
