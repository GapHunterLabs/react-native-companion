package dev.gaphunter.reactnativecompanion.runner

import com.intellij.execution.ExecutionException
import com.intellij.execution.configurations.GeneralCommandLine
import com.intellij.execution.process.KillableColoredProcessHandler
import com.intellij.execution.process.ProcessHandler
import com.intellij.openapi.util.SystemInfo
import com.intellij.util.io.BaseOutputReader
import java.io.File

/** The last part of a path written with `/` or `\`, whatever the OS the plugin runs on (File.name splits on one only). */
internal fun executableName(path: String): String = path.substringAfterLast('/').substringAfterLast('\\')

/**
 * One fully resolved command: what runs, where, and with which extra
 * environment. Built by [ReactNativeCommandRunner.plan]; shown to the user
 * before it starts and kept by the session for Restart and for the export.
 */
data class CommandSpec(
    val executable: String,
    val arguments: List<String>,
    val workDirectory: File,
    val envFile: String? = null,
    val extraEnvironment: Map<String, String> = emptyMap(),
) {
    /** For display: the command as the user would type it. Never includes environment values. */
    val displayLine: String
        get() {
            val exe = executableName(executable).removeSuffix(".cmd").removeSuffix(".exe").removeSuffix(".bat")
            val env = envFile?.let { "ENVFILE=$it " } ?: ""
            return env + (listOf(exe) + arguments).joinToString(" ") { if (it.any(Char::isWhitespace)) "\"$it\"" else it }
        }
}

/**
 * The real complaint this plugin exists to fix (2026-04 ★1 review of the
 * leading paid alternative): "severely impacting IDE performance...
 * PhpStorm frequently becomes unresponsive... reproducible -- thread
 * dumps are required." The process is spawned and read by the platform's
 * own asynchronous process handler on background threads; nothing here
 * ever blocks the UI thread.
 *
 * [KillableColoredProcessHandler]: Stop ends the whole process tree (npx
 * starts node, which starts Metro or Gradle), not only the `npx` wrapper,
 * and the CLIs' ANSI colours show as colours instead of escape codes.
 */
object ReactNativeCommandRunner {

    /**
     * Resolves the package manager's executable on PATH (`npx.cmd`,
     * `yarn.cmd`, `pnpm.cmd` or `bun.exe` on Windows) and builds the command.
     * Arguments stay a list, never a shell string, so a simulator name with
     * spaces arrives intact.
     *
     * @throws ExecutionException naming the executable when it isn't on PATH,
     *   before anything is spawned.
     */
    fun plan(
        packageManager: PackageManager,
        toolArguments: List<String>,
        workDirectory: File,
        envFile: String? = null,
        extraEnvironment: Map<String, String> = emptyMap(),
        resolve: (String) -> File? = { ExecutableResolver.find(it) },
    ): CommandSpec {
        require(envFile == null || EnvProfileDiscovery.isProfileName(envFile)) { "envFile must be a .env file name, was '$envFile'" }
        val executable = resolve(packageManager.executable)
            ?: throw ExecutionException(
                "`${packageManager.executable}` (${packageManager.displayName}) was not found on PATH. " +
                    "Install it, or use Check environment to see what's missing.",
            )
        return CommandSpec(executable.path, packageManager.prefix + toolArguments, workDirectory, envFile, extraEnvironment)
    }

    /** Starts [spec]. The caller attaches its listeners and calls `startNotify()`. */
    fun start(spec: CommandSpec): ProcessHandler {
        if (!spec.workDirectory.isDirectory) {
            throw ExecutionException("The app folder ${spec.workDirectory} doesn't exist anymore. Press Refresh.")
        }
        var commandLine = GeneralCommandLine(spec.executable)
            .withParameters(forExecutable(spec.executable, spec.arguments))
            .withWorkDirectory(spec.workDirectory)
            .withCharset(Charsets.UTF_8)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)
        if (spec.extraEnvironment.isNotEmpty()) {
            commandLine = commandLine.withEnvironment(spec.extraEnvironment)
        }
        if (spec.envFile != null) {
            // The real mechanism react-native-config reads to pick a .env.<profile> file.
            commandLine = commandLine.withEnvironment("ENVFILE", spec.envFile)
        }
        // Metro and Expo print little once they're up: read them the way the platform recommends
        // for mostly silent processes, so an idle dev server costs no CPU.
        val handler = object : KillableColoredProcessHandler(commandLine) {
            override fun readerOptions(): BaseOutputReader.Options = BaseOutputReader.Options.forMostlySilentProcess()
        }
        // A soft stop (SIGINT) lets Metro close cleanly on macOS and Linux. On Windows the session
        // ends the whole tree itself (ProcessTree), so the handler never tries a Ctrl+C there.
        handler.setShouldKillProcessSoftly(!SystemInfo.isWindows)
        return handler
    }

    /** A short command (device list, version check) to run with a timeout, off the UI thread. */
    fun quick(executable: String, vararg arguments: String): GeneralCommandLine =
        GeneralCommandLine(executable).withParameters(forExecutable(executable, arguments.toList())).withCharset(Charsets.UTF_8)
            .withParentEnvironmentType(GeneralCommandLine.ParentEnvironmentType.CONSOLE)

    /**
     * On Windows a `.cmd` or `.bat` (npx, yarn, pnpm) runs through cmd.exe, which expands `%NAME%` anywhere in its
     * command line, quotes or not: an argument `%SECRET%` would reach the CLI as the variable's value. Escaping `%`
     * there isn't reliable (cmd.exe pairs `%` signs across the whole line, so an escape in one argument can meet a `%`
     * in another; tested with `%%cd:~,%`), so such an argument is refused before anything starts. No argument the
     * plugin builds today has one: preset args refuse `%`, and adb serials never have it. The message names the
     * argument's position, never its value, which could be a secret.
     *
     * @throws ExecutionException for an argument with `%` to a Windows batch file.
     */
    internal fun forExecutable(executable: String, arguments: List<String>, isWindows: Boolean = SystemInfo.isWindows): List<String> {
        val batch = executable.endsWith(".cmd", ignoreCase = true) || executable.endsWith(".bat", ignoreCase = true)
        if (isWindows && batch) {
            val at = arguments.indexOfFirst { '%' in it }
            if (at >= 0) {
                throw ExecutionException(
                    "Argument ${at + 1} for ${executableName(executable)} contains %, which cmd.exe would read as a variable on Windows. " +
                        "It wasn't run.",
                )
            }
        }
        return arguments
    }
}
