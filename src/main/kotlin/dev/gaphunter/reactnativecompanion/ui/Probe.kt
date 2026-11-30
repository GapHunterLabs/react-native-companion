package dev.gaphunter.reactnativecompanion.ui

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessOutput
import com.intellij.openapi.util.SystemInfo
import dev.gaphunter.reactnativecompanion.runner.AndroidDevice
import dev.gaphunter.reactnativecompanion.runner.AndroidSdkLocator
import dev.gaphunter.reactnativecompanion.runner.CommandPlan
import dev.gaphunter.reactnativecompanion.runner.DeviceOutputParser
import dev.gaphunter.reactnativecompanion.runner.DeviceTarget
import dev.gaphunter.reactnativecompanion.runner.Doctor
import dev.gaphunter.reactnativecompanion.runner.ExecutableResolver
import dev.gaphunter.reactnativecompanion.runner.IosSimulator
import dev.gaphunter.reactnativecompanion.runner.PackageManager
import dev.gaphunter.reactnativecompanion.runner.Platform
import dev.gaphunter.reactnativecompanion.runner.PortProbe
import dev.gaphunter.reactnativecompanion.runner.ReactNativeCommandRunner
import dev.gaphunter.reactnativecompanion.runner.isInside
import java.io.File

/**
 * The short, read-only commands the panel runs: device lists, version
 * checks. Every call has a timeout and must run off the UI thread; a tool
 * that's missing or doesn't answer gives null, never an exception.
 */
object Probe {
    const val TIMEOUT_MS = 8_000

    /** What the device picker shows, and what adb reported that isn't usable. */
    data class Devices(
        val targets: List<DeviceTarget>?,
        val android: List<AndroidDevice>?,
        val ios: List<IosSimulator>?,
    ) {
        val unauthorized: Int get() = android?.count { it.state == "unauthorized" } ?: 0
        val offline: Int get() = android?.count { it.state == "offline" } ?: 0
    }

    fun run(executable: String, vararg args: String, timeoutMs: Int = TIMEOUT_MS): ProcessOutput? = try {
        val output = CapturingProcessHandler(ReactNativeCommandRunner.quick(executable, *args)).runProcess(timeoutMs)
        if (output.isTimeout) null else output
    } catch (e: Exception) {
        null
    }

    fun androidSdk(appDirectory: File?): File? = AndroidSdkLocator.find(appDirectory = appDirectory)

    fun adb(appDirectory: File?): String? =
        AndroidSdkLocator.adb(androidSdk(appDirectory))?.path ?: ExecutableResolver.find("adb")?.path

    fun emulator(appDirectory: File?): String? =
        AndroidSdkLocator.emulator(androidSdk(appDirectory))?.path ?: ExecutableResolver.find("emulator")?.path

    fun devices(appDirectory: File?): Devices {
        val adb = adb(appDirectory)
        val android = adb?.let { run(it, "devices", "-l") }?.takeIf { it.exitCode == 0 }?.let { DeviceOutputParser.parseAdbDevices(it.stdout) }
        val ios = if (SystemInfo.isMac) {
            run("xcrun", "simctl", "list", "devices")?.takeIf { it.exitCode == 0 }?.let { DeviceOutputParser.parseSimctlDevices(it.stdout) }
        } else {
            null
        }
        val targets = if (android == null && ios == null) {
            null
        } else {
            android.orEmpty().filter { it.isUsable }.map { DeviceTarget(Platform.ANDROID, it.serial, it.displayName, it.state) } +
                ios.orEmpty().filter { it.isIos }.map { DeviceTarget(Platform.IOS, it.udid, it.name, it.state) }
        }
        return Devices(targets, android, ios)
    }

    fun facts(appDirectory: File, projectRoot: File, packageManager: PackageManager, port: Int): Doctor.Facts {
        val node = ExecutableResolver.find("node")?.let { run(it.path, "--version") }?.takeIf { it.exitCode == 0 }?.stdout
        val javaHome = System.getenv("JAVA_HOME")?.takeIf { it.isNotBlank() }
            ?.let { File(it, "bin/" + if (SystemInfo.isWindows) "java.exe" else "java") }?.takeIf { it.isFile }
        val java = (javaHome ?: ExecutableResolver.find("java"))?.let { run(it.path, "-version") }
            ?.let { (it.stderr + "\n" + it.stdout).takeIf { text -> text.contains("version") } }
        val sdk = androidSdk(appDirectory)
        val adb = adb(appDirectory)
        val devices = devices(appDirectory)
        val dependencies = File(appDirectory, "node_modules").isDirectory || File(appDirectory, ".pnp.cjs").isFile ||
            parentHasNodeModules(appDirectory, projectRoot)
        return Doctor.Facts(
            os = when {
                SystemInfo.isWindows -> Doctor.Os.WINDOWS
                SystemInfo.isMac -> Doctor.Os.MAC
                else -> Doctor.Os.LINUX
            },
            nodeVersionOutput = node,
            packageManager = packageManager,
            packageManagerFound = ExecutableResolver.find(packageManager.executable) != null,
            dependenciesInstalled = dependencies,
            androidSdkPath = sdk?.path,
            androidHomeSet = AndroidSdkLocator.environmentFor(System.getenv(), sdk).isEmpty(),
            adbFound = adb != null,
            adbDevices = devices.android,
            javaVersionOutput = java,
            xcrunFound = SystemInfo.isMac && ExecutableResolver.find("xcrun") != null,
            iosSimulators = devices.ios,
            devServerPort = port,
            devServerPortFree = runCatching { PortProbe.isFree(port) }.getOrNull(),
        )
    }

    /** A workspace app often has its dependencies hoisted to the monorepo root. */
    private fun parentHasNodeModules(appDirectory: File, projectRoot: File): Boolean {
        val root = projectRoot.canonicalFile
        var dir = appDirectory.canonicalFile
        while (dir != root) {
            dir = dir.parentFile ?: return false
            // Whole path segments: `project-other` is not inside `project`, so its node_modules don't count.
            if (!isInside(dir, root)) return false
            if (File(dir, "node_modules").isDirectory) return true
        }
        return false
    }

    /** The extra environment every command started for [appDirectory] gets (see AndroidSdkLocator.environmentFor). */
    fun commandEnvironment(appDirectory: File?): Map<String, String> =
        AndroidSdkLocator.environmentFor(System.getenv(), androidSdk(appDirectory))

    fun defaultPort(): Int = CommandPlan.DEFAULT_PORT
}
