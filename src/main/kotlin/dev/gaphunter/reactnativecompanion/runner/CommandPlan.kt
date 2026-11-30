package dev.gaphunter.reactnativecompanion.runner

/**
 * Which toolchain the project uses. React Native's own docs recommend
 * starting new apps with a framework -- Expo -- and there `react-native
 * run-android` isn't the command: `npx expo run:android` is.
 */
enum class ProjectKind(val displayName: String) {
    REACT_NATIVE_CLI("React Native CLI"),
    EXPO("Expo");

    companion object {
        // `"expo": "~51.0.0"` as a dependency. A plain `"expo" :` key alone
        // isn't enough: app.json-style config (`"expo": { ... }`) isn't a
        // dependency.
        private val EXPO_DEPENDENCY = Regex(""""expo"\s*:\s*"""")

        fun detect(packageJson: String?): ProjectKind =
            if (packageJson != null && EXPO_DEPENDENCY.containsMatchIn(packageJson)) EXPO else REACT_NATIVE_CLI
    }
}

enum class Platform(val displayName: String) { ANDROID("Android"), IOS("iOS") }

/**
 * A device from `adb devices` / `xcrun simctl`, as shown in the picker.
 * [state] is informational ("Shutdown" for an iOS simulator that the CLI
 * will boot); it's not part of the device's identity.
 */
class DeviceTarget(val platform: Platform, val id: String, val name: String, val state: String? = null) {
    override fun toString(): String {
        val suffix = if (state != null && state != "Booted" && state != "device") " ($state)" else ""
        return "${platform.displayName}: $name$suffix"
    }

    override fun equals(other: Any?): Boolean = other is DeviceTarget && other.platform == platform && other.id == id

    override fun hashCode(): Int = 31 * platform.hashCode() + id.hashCode()
}

enum class Action(val platform: Platform?, val label: String, val presetName: String) {
    RUN_ANDROID(Platform.ANDROID, "Run Android", "run-android"),
    RUN_IOS(Platform.IOS, "Run iOS", "run-ios"),
    START(null, "Dev Server", "start"),
    RELEASE_ANDROID(Platform.ANDROID, "Android Release", "release-android"),
    RELEASE_IOS(Platform.IOS, "iOS Release", "release-ios");

    val isRelease: Boolean get() = this == RELEASE_ANDROID || this == RELEASE_IOS

    companion object {
        fun fromPresetName(name: String): Action? = entries.firstOrNull { it.presetName == name }
    }
}

/**
 * Optional flags on top of an action. Every field maps to a flag documented
 * by the CLI that receives it; a field that doesn't apply to an action or a
 * toolchain is ignored rather than passed to a CLI that would reject it.
 *
 * - [clearCache]: `start --reset-cache` (React Native CLI) / `start --clear`
 *   (Expo). Only for [Action.START].
 * - [port]: `--port <n>` for START and for the commands that launch the app,
 *   so a run uses a dev server that isn't on the default 8081.
 * - [devClient]: `expo start --dev-client` (Expo only).
 * - [installRelease]: React Native CLI only. A release action normally only
 *   builds (`build-android --mode=release`); with this it builds, installs
 *   and launches it on the device (`run-android --mode=release`). Expo's
 *   local release commands always install.
 * - [noBundler]: launch without starting a dev server from the run command
 *   (`--no-packager` / `--no-bundler`). Used when several devices run one
 *   after another against one dev server.
 * - [extraArgs]: flags from a team preset, already validated (see
 *   TeamPresets): appended as-is, as separate arguments.
 */
data class RunOptions(
    val clearCache: Boolean = false,
    val port: Int? = null,
    val devClient: Boolean = false,
    val installRelease: Boolean = false,
    val noBundler: Boolean = false,
    val extraArgs: List<String> = emptyList(),
) {
    init {
        // Fail where the options are built: an impossible port never reaches a CLI as `--port 0`.
        require(port == null || port in 1..65535) { "port must be between 1 and 65535, was $port" }
    }
}

/**
 * The exact CLI arguments for an action. Flags come from each CLI's own
 * docs:
 * - React Native CLI: `run-android --deviceId <adb serial>` (documented as
 *   deprecated in favour of `--device <name>`, but still the only flag that
 *   takes the serial `adb devices` prints, and understood by older CLIs
 *   too); `run-ios --udid <udid>`; `build-android --mode=release`,
 *   `build-ios --mode=Release`.
 * - Expo CLI: `run:android|run:ios --device <name or ID>`;
 *   `run:android --variant release`, `run:ios --configuration Release`
 *   (local release builds -- no EAS account involved).
 *
 * A selected device only applies to an action on its own platform: the
 * panel warns before that happens (see LaunchCheck), and an iOS simulator
 * that still reaches this function with "Run Android" is dropped, never
 * passed to the Android CLI.
 */
object CommandPlan {
    const val DEFAULT_PORT = 8081

    fun npxArguments(kind: ProjectKind, action: Action, device: DeviceTarget?, options: RunOptions = RunOptions()): List<String> {
        val target = device?.takeIf { it.platform == action.platform }
        val base = when (kind) {
            ProjectKind.REACT_NATIVE_CLI -> when (action) {
                Action.RUN_ANDROID -> listOf("react-native", "run-android") + deviceFlag("--deviceId", target)
                Action.RUN_IOS -> listOf("react-native", "run-ios") + deviceFlag("--udid", target)
                Action.START -> listOf("react-native", "start")
                Action.RELEASE_ANDROID ->
                    if (options.installRelease) {
                        listOf("react-native", "run-android", "--mode=release") + deviceFlag("--deviceId", target)
                    } else {
                        listOf("react-native", "build-android", "--mode=release")
                    }
                Action.RELEASE_IOS ->
                    if (options.installRelease) {
                        listOf("react-native", "run-ios", "--mode=Release") + deviceFlag("--udid", target)
                    } else {
                        listOf("react-native", "build-ios", "--mode=Release")
                    }
            }
            ProjectKind.EXPO -> when (action) {
                Action.RUN_ANDROID -> listOf("expo", "run:android") + deviceFlag("--device", target)
                Action.RUN_IOS -> listOf("expo", "run:ios") + deviceFlag("--device", target)
                Action.START -> listOf("expo", "start")
                Action.RELEASE_ANDROID -> listOf("expo", "run:android", "--variant", "release") + deviceFlag("--device", target)
                Action.RELEASE_IOS -> listOf("expo", "run:ios", "--configuration", "Release") + deviceFlag("--device", target)
            }
        }
        return base + optionFlags(kind, action, options) + options.extraArgs
    }

    /** Whether the action installs and opens the app on a device (and so can talk to a dev server). */
    fun launchesApp(kind: ProjectKind, action: Action, options: RunOptions = RunOptions()): Boolean =
        action == Action.RUN_ANDROID || action == Action.RUN_IOS ||
            (action.isRelease && (kind == ProjectKind.EXPO || options.installRelease))

    private fun optionFlags(kind: ProjectKind, action: Action, options: RunOptions): List<String> {
        val flags = mutableListOf<String>()
        val port = options.port?.takeIf { it != DEFAULT_PORT }
        if (action == Action.START) {
            if (options.clearCache) flags += if (kind == ProjectKind.EXPO) "--clear" else "--reset-cache"
            if (options.devClient && kind == ProjectKind.EXPO) flags += "--dev-client"
            if (port != null) flags += listOf("--port", port.toString())
        } else if (launchesApp(kind, action, options)) {
            if (port != null) flags += listOf("--port", port.toString())
            if (options.noBundler) flags += if (kind == ProjectKind.EXPO) "--no-bundler" else "--no-packager"
        }
        return flags
    }

    /**
     * A run while a dev server started from the tool window is up: use its port and don't start
     * another one. Without `--no-packager` / `--no-bundler`, both CLIs see the port taken and ask
     * "Use port 8082 instead?" interactively, which a tool window tab (not a terminal) can't
     * answer: the run would wait forever.
     */
    fun withRunningDevServer(options: RunOptions, port: Int): RunOptions = options.copy(port = options.port ?: port, noBundler = true)

    /** ENVFILE is react-native-config's convention; Expo loads `.env*` files itself. */
    fun usesEnvFile(kind: ProjectKind): Boolean = kind == ProjectKind.REACT_NATIVE_CLI

    private fun deviceFlag(flag: String, device: DeviceTarget?): List<String> =
        if (device == null) emptyList() else listOf(flag, device.id)
}
