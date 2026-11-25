package dev.gaphunter.reactnativecompanion.runner

/**
 * What to tell the user before a run, decided from the selected device and
 * the devices that are connected right now. Pure: the panel re-reads
 * `adb devices` / `simctl` off the UI thread, then asks this.
 */
sealed class LaunchCheck {
    /** Nothing to say: run as planned. */
    object Ok : LaunchCheck()

    /** The selected device is for the other platform; the CLI would pick its own default device. */
    data class WrongPlatform(val selected: DeviceTarget, val action: Action) : LaunchCheck() {
        val message: String
            get() = "${selected.name} is an ${selected.platform.displayName} device, so ${action.label} can't use it. " +
                "The ${action.platform?.displayName} CLI would pick its own default device instead."
    }

    /** The selected device was connected when the list was read, but isn't anymore. */
    data class Disconnected(val selected: DeviceTarget) : LaunchCheck() {
        val message: String
            get() = "${selected.name} is no longer connected (" +
                (if (selected.platform == Platform.ANDROID) "adb doesn't list it" else "simctl doesn't list it") +
                "). Reconnect it and press Refresh, or run on the default device."
    }

    /** Nothing of the action's platform is connected: the CLI will fail or try to start an emulator. */
    data class NoDevice(val action: Action) : LaunchCheck() {
        val message: String
            get() = "No ${action.platform?.displayName} device is connected. " +
                (if (action.platform == Platform.ANDROID) {
                    "Connect a phone with USB debugging on, or start an emulator, then press Refresh."
                } else {
                    "Boot a simulator (or let the CLI boot one), then press Refresh."
                })
    }

    companion object {
        /**
         * @param connected the devices listed right now, or null if the list
         *   couldn't be read (no adb/xcrun): then nothing is claimed about
         *   connections, and only the platform mismatch is checked.
         */
        fun evaluate(action: Action, selected: DeviceTarget?, connected: List<DeviceTarget>?, launchesApp: Boolean): LaunchCheck {
            val platform = action.platform ?: return Ok
            if (!launchesApp) return Ok // a build-only release doesn't need a device
            if (selected != null && selected.platform != platform) return WrongPlatform(selected, action)
            if (connected == null) return Ok
            if (selected != null && connected.none { it == selected }) return Disconnected(selected)
            if (selected == null && connected.none { it.platform == platform }) return NoDevice(action)
            return Ok
        }
    }
}
