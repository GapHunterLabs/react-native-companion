package dev.gaphunter.reactnativecompanion.runner

import java.io.File
import java.io.IOException
import java.net.BindException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * Finds an executable on the PATH the way the OS would, without running a
 * shell. On Windows `npx`, `yarn` and `pnpm` are `.cmd` files, so the bare
 * name isn't enough: every PATHEXT extension is tried, in order.
 *
 * Inputs are injectable so every branch is testable on any OS.
 */
object ExecutableResolver {
    private const val DEFAULT_PATHEXT = ".COM;.EXE;.BAT;.CMD"

    fun find(
        name: String,
        path: String? = System.getenv("PATH"),
        pathExt: String? = System.getenv("PATHEXT"),
        isWindows: Boolean = File.separatorChar == '\\',
        isFile: (File) -> Boolean = { it.isFile },
    ): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\')) return null
        val separator = if (isWindows) ';' else ':'
        val dirs = (path ?: "").split(separator).map { it.trim().trim('"') }.filter { it.isNotEmpty() }
        val names = if (isWindows) {
            val extensions = (pathExt?.takeIf { it.isNotBlank() } ?: DEFAULT_PATHEXT).split(';').filter { it.isNotBlank() }
            if (extensions.any { name.endsWith(it, ignoreCase = true) }) listOf(name) else extensions.map { name + it.lowercase() }
        } else {
            listOf(name)
        }
        for (dir in dirs) {
            for (candidate in names) {
                val file = File(dir, candidate)
                if (isFile(file)) return file
            }
        }
        return null
    }
}

/**
 * Locates the Android SDK the same way Android's own tools do: `ANDROID_HOME`,
 * then the older `ANDROID_SDK_ROOT`, then the app's `android/local.properties`
 * (`sdk.dir=`, written by Android Studio), then the default install folder of
 * each OS. Returns the first candidate that exists.
 */
object AndroidSdkLocator {
    fun find(
        env: Map<String, String> = System.getenv(),
        appDirectory: File? = null,
        osName: String = System.getProperty("os.name") ?: "",
        userHome: String = System.getProperty("user.home") ?: "",
        isDirectory: (File) -> Boolean = { it.isDirectory },
    ): File? = candidates(env, appDirectory, osName, userHome).firstOrNull(isDirectory)

    fun candidates(env: Map<String, String>, appDirectory: File?, osName: String, userHome: String): List<File> {
        val list = mutableListOf<File>()
        env["ANDROID_HOME"]?.takeIf { it.isNotBlank() }?.let { list += File(it) }
        env["ANDROID_SDK_ROOT"]?.takeIf { it.isNotBlank() }?.let { list += File(it) }
        appDirectory?.let { sdkDirFromLocalProperties(File(it, "android/local.properties")) }?.let { list += it }
        val os = osName.lowercase()
        when {
            os.startsWith("windows") -> env["LOCALAPPDATA"]?.takeIf { it.isNotBlank() }?.let { list += File(it, "Android/Sdk") }
            os.startsWith("mac") -> if (userHome.isNotBlank()) list += File(userHome, "Library/Android/sdk")
            else -> if (userHome.isNotBlank()) list += File(userHome, "Android/Sdk")
        }
        return list
    }

    /** `sdk.dir=C\:\\Users\\me\\AppData\\Local\\Android\\Sdk`: java.util.Properties escaping, read as such. */
    fun sdkDirFromLocalProperties(file: File): File? {
        if (!file.isFile) return null
        val props = java.util.Properties()
        return runCatching {
            file.inputStream().use { props.load(it) }
            props.getProperty("sdk.dir")?.takeIf { it.isNotBlank() }?.let { File(it) }
        }.getOrNull()
    }

    /**
     * Extra environment for the commands the plugin starts. Gradle finds the SDK only through
     * `ANDROID_HOME` / `ANDROID_SDK_ROOT` or `android/local.properties`; an SDK installed in its
     * default folder without either fails with "SDK location not found". When neither variable is
     * set and the SDK was found, it's passed as `ANDROID_HOME` to the child process only: nothing is
     * written to the project or to the user's environment.
     */
    fun environmentFor(env: Map<String, String>, sdk: File?): Map<String, String> {
        val set = listOf("ANDROID_HOME", "ANDROID_SDK_ROOT").any { !env[it].isNullOrBlank() }
        return if (set || sdk == null) emptyMap() else mapOf("ANDROID_HOME" to sdk.path)
    }

    fun adb(sdk: File?, isWindows: Boolean = File.separatorChar == '\\'): File? =
        sdk?.let { File(it, "platform-tools/" + if (isWindows) "adb.exe" else "adb") }?.takeIf { it.isFile }

    fun emulator(sdk: File?, isWindows: Boolean = File.separatorChar == '\\'): File? =
        sdk?.let { File(it, "emulator/" + if (isWindows) "emulator.exe" else "emulator") }?.takeIf { it.isFile }
}

/**
 * Whether a TCP port is free for a dev server. Metro and Expo listen on every
 * interface, IPv4 and IPv6, so "free" needs both checks: nothing answers on
 * 127.0.0.1 or ::1, and the port can be bound.
 */
object PortProbe {
    const val LAST_FALLBACK = 8099

    fun isFree(port: Int, connectTimeoutMs: Int = 300): Boolean {
        require(port in 1..65535) { "port must be between 1 and 65535, was $port" }
        for (host in listOf("127.0.0.1", "::1")) {
            val answered = try {
                Socket().use { it.connect(InetSocketAddress(InetAddress.getByName(host), port), connectTimeoutMs) }
                true
            } catch (e: IOException) {
                false
            }
            if (answered) return false
        }
        return try {
            ServerSocket().use {
                it.reuseAddress = false
                it.bind(InetSocketAddress(port))
            }
            true
        } catch (e: BindException) {
            false
        } catch (e: IOException) {
            false
        }
    }

    /** The first free port after [busy], up to [LAST_FALLBACK]; null if all are taken. */
    fun nextFree(busy: Int, probe: (Int) -> Boolean = { isFree(it) }): Int? =
        ((busy + 1)..maxOf(busy + 1, LAST_FALLBACK)).firstOrNull { it in 1..65535 && probe(it) }
}
