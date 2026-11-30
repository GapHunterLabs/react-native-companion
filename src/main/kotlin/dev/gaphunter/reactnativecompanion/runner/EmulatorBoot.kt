package dev.gaphunter.reactnativecompanion.runner

/**
 * Pro: start an Android emulator (AVD) and wait until Android finished
 * booting, so the next Run Android has a device to install on.
 *
 * The emulator process itself runs in its own session tab (Stop shuts it
 * down). This object only watches `adb` for it: it waits for a new
 * `emulator-NNNN` serial that wasn't there before, then for
 * `sys.boot_completed` = 1 on that serial. The command runner and the clock
 * are injected so the whole wait is testable without an emulator.
 */
object EmulatorBoot {
    const val DEFAULT_TIMEOUT_MS = 300_000L
    const val POLL_MS = 2_000L

    sealed class Result {
        data class Booted(val serial: String) : Result()
        object EmulatorExited : Result()
        object TimedOut : Result()
    }

    /** The emulator serial in [now] that isn't in [before]; one that's still booting counts. */
    fun newEmulatorSerial(before: Set<String>, now: List<AndroidDevice>): String? =
        now.firstOrNull { it.isEmulator && it.serial !in before && it.state != "unauthorized" }?.serial

    /**
     * @param runAdb runs adb with these arguments and returns stdout, or null if it failed.
     * @param emulatorAlive false once the emulator process ended (a missing AVD, no hardware acceleration...).
     */
    fun waitForBoot(
        before: Set<String>,
        runAdb: (List<String>) -> String?,
        emulatorAlive: () -> Boolean,
        timeoutMs: Long = DEFAULT_TIMEOUT_MS,
        now: () -> Long = System::currentTimeMillis,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
    ): Result {
        // A wait with no time to wait is a caller's mistake: fail here instead of reporting a timeout that never waited.
        require(timeoutMs > 0) { "timeout must be positive, was $timeoutMs ms" }
        val deadline = now() + timeoutMs
        var serial: String? = null
        while (now() < deadline) {
            if (!emulatorAlive()) return Result.EmulatorExited
            if (serial == null) {
                serial = runAdb(listOf("devices", "-l"))?.let { newEmulatorSerial(before, DeviceOutputParser.parseAdbDevices(it)) }
            }
            if (serial != null) {
                val booted = runAdb(listOf("-s", serial, "shell", "getprop", "sys.boot_completed"))
                if (booted != null && DeviceOutputParser.isBootCompleted(booted)) return Result.Booted(serial)
            }
            sleep(POLL_MS)
        }
        return Result.TimedOut
    }
}
