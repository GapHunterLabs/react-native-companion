package dev.gaphunter.reactnativecompanion.runner

import com.intellij.execution.process.CapturingProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputType
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory

/**
 * The processes [ReactNativeCommandRunner] starts, for real: the environment they get, text in and out as UTF-8, and
 * arguments that reach a `.cmd` wrapper (npx, yarn, pnpm on Windows) without cmd.exe reading them. `node` stands in
 * for the CLIs; skipped where it isn't installed.
 */
class CommandRunnerProcessTest : BasePlatformTestCase() {

    private val node: File? = ExecutableResolver.find("node")
    private lateinit var dir: File

    override fun setUp() {
        super.setUp()
        dir = createTempDirectory("rnc-runner-").toFile()
    }

    override fun tearDown() {
        try {
            dir.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    /** Runs [spec] to the end and returns stdout and stderr as the tab would receive them. */
    private fun runToEnd(spec: CommandSpec): Pair<String, String> {
        val handler = ReactNativeCommandRunner.start(spec)
        val out = StringBuilder()
        val err = StringBuilder()
        handler.addProcessListener(object : ProcessListener {
            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                // The coloured handler reports its own output types: ask what each one is, as the session does.
                when {
                    ProcessOutputType.isStderr(outputType) -> synchronized(err) { err.append(event.text) }
                    ProcessOutputType.isStdout(outputType) -> synchronized(out) { out.append(event.text) }
                }
            }
        })
        handler.startNotify()
        assertTrue("the process ended", handler.waitFor(TimeUnit.SECONDS.toMillis(30)))
        return synchronized(out) { out.toString() } to synchronized(err) { err.toString() }
    }

    private fun nodeSpec(script: String, vararg args: String, envFile: String? = null, extra: Map<String, String> = emptyMap()) =
        CommandSpec(node!!.path, listOf("-e", script) + args, dir, envFile, extra)

    fun `test the process gets ENVFILE, the extra environment and the IDE's own`() {
        if (node == null) return
        val (out, _) = runToEnd(nodeSpec(
            "console.log(JSON.stringify({e: process.env.ENVFILE, a: process.env.ANDROID_HOME, p: !!(process.env.PATH || process.env.Path)}))",
            envFile = ".env.staging", extra = mapOf("ANDROID_HOME" to "C:\\Sdk"),
        ))
        assertEquals("""{"e":".env.staging","a":"C:\\Sdk","p":true}""", out.trim())
    }

    fun `test text in and out is UTF-8`() {
        if (node == null) return
        val (out, err) = runToEnd(nodeSpec("console.log(process.argv[1]);console.error('é ✗ 日本')", "ñ ✅ 中文"))
        assertEquals("ñ ✅ 中文", out.trim())
        assertEquals("é ✗ 日本", err.trim())
    }

    private fun wrapper(name: String): File {
        val printer = File(dir, "printargs.js").apply { writeText("console.log(JSON.stringify(process.argv.slice(2)))") }
        return File(dir, name).apply { writeText("@\"${node!!.path}\" \"${printer.path}\" %*\r\n") }
    }

    /**
     * npx, yarn and pnpm are `.cmd` files on Windows, which cmd.exe reads again. An argument must arrive as written:
     * `&` must not start a second command, nor `|` or `^` change it.
     */
    fun `test arguments reach a cmd wrapper intact on Windows`() {
        if (node == null || !SystemInfo.isWindows) return
        val args = listOf("two words", "c&echo INJECTED", "q\"uote", "a|b", "x^y", "--appId=com.acme.app")
        val (out, _) = runToEnd(CommandSpec(wrapper("wrapper.cmd").path, args, dir))
        assertFalse("a second command ran: $out", out.lines().any { it.trim() == "INJECTED" })
        val printed = out.lines().first { it.startsWith("[") }
        // node's JSON.stringify writes the ampersand as is; Gson escapes it unless told not to.
        assertEquals(com.google.gson.GsonBuilder().disableHtmlEscaping().create().toJson(args), printed.trim())
    }

    /** cmd.exe would expand `%PATH%` into the variable's value: such an argument is refused before anything starts. */
    fun `test a percent sign for a cmd wrapper is refused on Windows, naming its position only`() {
        if (node == null || !SystemInfo.isWindows) return
        val marker = File(dir, "ran.txt")
        val script = File(dir, "mark.cmd").apply { writeText("@echo ran> \"${marker.path}\"\r\n") }
        for (args in listOf(listOf("ok", "%PATH%"), listOf("ok", "ok", "50%"), listOf("%SECRET_TOKEN%"))) {
            try {
                ReactNativeCommandRunner.start(CommandSpec(script.path, args, dir)).startNotify()
                fail("started with $args")
            } catch (e: com.intellij.execution.ExecutionException) {
                val position = args.indexOfFirst { '%' in it } + 1
                assertTrue(e.message, e.message!!.contains("Argument $position for mark.cmd contains %"))
                args.filter { '%' in it }.forEach { assertFalse("the message repeats the value", e.message!!.contains(it)) }
            }
        }
        try {
            ReactNativeCommandRunner.quick(script.path, "--version", "%PATH%")
            fail("a quick probe with % was built")
        } catch (e: com.intellij.execution.ExecutionException) {
            assertTrue(e.message, e.message!!.contains("Argument 2"))
        }
        assertFalse("nothing ran", marker.exists())
    }

    fun `test the percent rule applies only to cmd and bat files on Windows`() {
        val args = listOf("%PATH%", "plain")
        for (exe in listOf("C:\\nodejs\\npx.cmd", "C:\\Yarn\\YARN.BAT")) {
            try {
                ReactNativeCommandRunner.forExecutable(exe, args, isWindows = true)
                fail("$exe accepted %")
            } catch (e: com.intellij.execution.ExecutionException) {
                assertTrue(e.message, e.message!!.contains("Argument 1"))
            }
        }
        assertEquals("an .exe gets its arguments as written", args, ReactNativeCommandRunner.forExecutable("C:\\bun\\bun.exe", args, isWindows = true))
        assertEquals("no cmd.exe outside Windows", args, ReactNativeCommandRunner.forExecutable("/usr/local/bin/npx.cmd", args, isWindows = false))
        assertEquals(listOf("a", "b"), ReactNativeCommandRunner.forExecutable("C:\\nodejs\\npx.cmd", listOf("a", "b"), isWindows = true))
        assertEquals("what the user sees is what was written", "npx expo --x=50%", CommandSpec("C:\\nodejs\\npx.cmd", listOf("expo", "--x=50%"), dir).displayLine)
    }

    fun `test the display line never shows environment values`() {
        val spec = CommandSpec("C:\\nodejs\\npx.cmd", listOf("react-native", "run-android", "--deviceId", "SM A325M"), dir, ".env.staging",
            mapOf("ANDROID_HOME" to "C:\\Users\\me\\Sdk", "SECRET" to "s3cr3t"))
        assertEquals("ENVFILE=.env.staging npx react-native run-android --deviceId \"SM A325M\"", spec.displayLine)
        assertFalse(spec.displayLine.contains("Sdk") || spec.displayLine.contains("s3cr3t"))
        assertEquals("bun x expo start", CommandSpec("/usr/local/bin/bun", listOf("x", "expo", "start"), dir).displayLine)
        assertEquals("yarn expo start", CommandSpec("C:\\Yarn\\yarn.bat", listOf("expo", "start"), dir).displayLine)
    }

    fun `test a quick command keeps its arguments and reads UTF-8`() {
        if (node == null) return
        val out = CapturingProcessHandler(ReactNativeCommandRunner.quick(node.path, "-e", "console.log(process.argv[1])", "a b ñ"))
            .runProcess(15_000)
        assertEquals("a b ñ", out.stdout.trim())
    }

    fun `test a folder that went away fails before anything starts, naming it`() {
        val gone = File(dir, "deleted-app")
        try {
            ReactNativeCommandRunner.start(CommandSpec("node", listOf("-v"), gone))
            fail("started in a missing folder")
        } catch (e: com.intellij.execution.ExecutionException) {
            assertTrue(e.message, e.message!!.contains("deleted-app"))
        }
    }
}
