package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.ExecutableResolver
import java.io.File

/**
 * Real processes, no mocks: `node` stands in for the CLIs (it's what npx,
 * Metro and Expo run on). Skipped where Node.js isn't installed.
 */
class ProcessSessionTest : BasePlatformTestCase() {

    private val node: String? = ExecutableResolver.find("node")?.path
    private var lastSession: ProcessSession? = null

    private fun session(vararg scripts: Pair<String, String?>): ProcessSession {
        val steps = scripts.map { (script, target) -> SessionStep(CommandSpec(node!!, listOf("-e", script), File(System.getProperty("java.io.tmpdir"))), target) }
        val s = ProcessSession(project, "test", steps, { emptyList() }, {}, {}, {}, {})
        Disposer.register(testRootDisposable, s)
        lastSession = s
        return s
    }

    private fun waitUntil(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what\n" + lastSession?.let { text(it) })
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(50)
        }
    }

    private fun text(s: ProcessSession) = s.buffer.snapshot().joinToString("\n") { it.text }

    private fun alive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    fun `test stop ends the whole process tree, not only the parent`() {
        if (node == null) return
        val child = "setInterval(()=>{},1000);console.log('child '+process.pid)"
        val parent = "const c=require('child_process').spawn(process.execPath,['-e',${quote(child)}],{stdio:'inherit'});" +
            "console.log('parent '+process.pid);setInterval(()=>{},1000)"
        val s = session(parent to null)
        s.start()
        waitUntil(15_000, "both pids") { Regex("""child \d+""").containsMatchIn(text(s)) && Regex("""parent \d+""").containsMatchIn(text(s)) }
        val parentPid = Regex("""parent (\d+)""").find(text(s))!!.groupValues[1].toLong()
        val childPid = Regex("""child (\d+)""").find(text(s))!!.groupValues[1].toLong()
        assertTrue(alive(childPid))
        s.stop()
        waitUntil(15_000, "the session to stop") { s.state == ProcessSession.State.STOPPED }
        waitUntil(10_000, "the child to die") { !alive(childPid) }
        assertFalse(alive(parentPid))
        assertTrue(text(s).contains("Stopped."))
    }

    fun `test disposing a running session kills it`() {
        if (node == null) return
        val s = session("console.log('pid '+process.pid);setInterval(()=>{},1000)" to null)
        s.start()
        waitUntil(15_000, "pid") { Regex("""pid \d+""").containsMatchIn(text(s)) }
        val pid = Regex("""pid (\d+)""").find(text(s))!!.groupValues[1].toLong()
        Disposer.dispose(s)
        waitUntil(15_000, "the process to die") { !alive(pid) }
    }

    fun `test restart runs the same command again`() {
        if (node == null) return
        val s = session("console.log('run '+Date.now());setInterval(()=>{},1000)" to null)
        s.start()
        // The plugin's own "> node -e ..." line also contains "run ": wait for the process's output.
        waitUntil(15_000, "first run") { Regex("""run \d+""").containsMatchIn(text(s)) }
        s.restart()
        waitUntil(30_000, "second run") { Regex("""run \d+""").findAll(text(s)).count() == 2 && s.isRunning }
        assertTrue(text(s).contains("-- restarting --"))
        s.stop()
        waitUntil(15_000, "stop") { s.state == ProcessSession.State.STOPPED }
    }

    fun `test a queue keeps going after a failure and sums up`() {
        if (node == null) return
        val s = session("process.exit(0)" to "Phone A", "process.exit(3)" to "Phone B", "console.log('third');process.exit(0)" to "Phone C")
        s.start()
        waitUntil(30_000, "the queue to finish") { s.state == ProcessSession.State.FAILED || s.state == ProcessSession.State.FINISHED }
        assertEquals(ProcessSession.State.FAILED, s.state)
        assertEquals(3, s.exitCode)
        val t = text(s)
        assertTrue(t.contains("third"))
        assertTrue(t.contains("OK   Phone A (exit code 0)"))
        assertTrue(t.contains("FAIL Phone B (exit code 3)"))
        assertTrue(t.contains("OK   Phone C (exit code 0)"))
    }

    fun `test a command that can't start fails cleanly`() {
        val s = ProcessSession(
            project, "missing",
            listOf(SessionStep(CommandSpec("does-not-exist-rnc", emptyList(), File(System.getProperty("java.io.tmpdir"))), null)),
            { emptyList() }, {}, {}, {}, {},
        )
        Disposer.register(testRootDisposable, s)
        s.start()
        waitUntil(10_000, "failure") { s.state == ProcessSession.State.FAILED }
        assertTrue(text(s).contains("Couldn't start"))
    }

    fun `test a vanished app folder fails before spawning`() {
        val s = ProcessSession(
            project, "gone",
            listOf(SessionStep(CommandSpec(node ?: "node", emptyList(), File(System.getProperty("java.io.tmpdir"), "rnc-missing-folder-xyz")), null)),
            { emptyList() }, {}, {}, {}, {},
        )
        Disposer.register(testRootDisposable, s)
        s.start()
        waitUntil(10_000, "failure") { s.state == ProcessSession.State.FAILED }
        assertTrue(text(s).contains("doesn't exist anymore"))
    }

    fun `test clear empties both the console and the buffer`() {
        if (node == null) return
        val s = session("console.log('hello');process.exit(0)" to null)
        s.start()
        waitUntil(15_000, "finish") { s.state == ProcessSession.State.FINISHED }
        assertTrue(text(s).contains("hello"))
        s.clear()
        assertTrue(s.buffer.snapshot().isEmpty())
    }

    /**
     * The shape npx.cmd really has on Windows: cmd.exe, then node, then the CLI in a child process
     * (`cmd /d /s /c react-native start` -> node cli.js start). Disposing (closing the tab, the
     * project or the IDE) must end the grandchild at once: there's no time for a soft stop first.
     */
    fun `test on Windows disposing ends a tree started through cmd at once`() {
        if (node == null || !com.intellij.openapi.util.SystemInfo.isWindows) return
        val child = "setInterval(()=>{},1000);console.log('grandchild '+process.pid)"
        val script = "const c=require('child_process').spawn(process.execPath,['-e',${quote(child)}],{stdio:'inherit'});setInterval(()=>{},1000)"
        val spec = CommandSpec(cmdWrapper(script).path, emptyList(), File(System.getProperty("java.io.tmpdir")))
        val s = ProcessSession(project, "cmd tree", listOf(SessionStep(spec, null)), { emptyList() }, {}, {}, {}, {})
        Disposer.register(testRootDisposable, s)
        s.start()
        waitUntil(15_000, "the grandchild pid") { Regex("""grandchild \d+""").containsMatchIn(text(s)) }
        val pid = Regex("""grandchild (\d+)""").find(text(s))!!.groupValues[1].toLong()
        assertTrue(alive(pid))
        val disposedAt = System.currentTimeMillis()
        Disposer.dispose(s)
        // Well under ProcessSession.KILL_AFTER_MS: dispose never waits for a soft stop.
        waitUntil(3_000, "the grandchild to die right after dispose") { !alive(pid) }
        assertTrue(System.currentTimeMillis() - disposedAt < ProcessSession.KILL_AFTER_MS)
    }

    fun `test on Windows stop ends a tree started through cmd`() {
        if (node == null || !com.intellij.openapi.util.SystemInfo.isWindows) return
        val child = "setInterval(()=>{},1000);console.log('grandchild '+process.pid)"
        val script = "const c=require('child_process').spawn(process.execPath,['-e',${quote(child)}],{stdio:'inherit'});setInterval(()=>{},1000)"
        val spec = CommandSpec(cmdWrapper(script).path, emptyList(), File(System.getProperty("java.io.tmpdir")))
        val s = ProcessSession(project, "cmd tree", listOf(SessionStep(spec, null)), { emptyList() }, {}, {}, {}, {})
        Disposer.register(testRootDisposable, s)
        s.start()
        waitUntil(15_000, "the grandchild pid") { Regex("""grandchild \d+""").containsMatchIn(text(s)) }
        val pid = Regex("""grandchild (\d+)""").find(text(s))!!.groupValues[1].toLong()
        s.stop()
        waitUntil(15_000, "the grandchild to die") { !alive(pid) }
        waitUntil(15_000, "the session to stop") { s.state == ProcessSession.State.STOPPED }
    }

    fun `test a question the tab can't answer is reported once`() {
        if (node == null) return
        val s = session("process.stdout.write('? Use port 8082 instead? » - Use arrow-keys. Return to submit.\\n');setInterval(()=>{},1000)" to null)
        s.start()
        waitUntil(15_000, "the warning") { text(s).contains("this tab can't answer it") }
        assertEquals(1, Regex("this tab can't answer it").findAll(text(s)).count())
        assertTrue("the process isn't killed for asking", s.isRunning)
        s.stop()
        waitUntil(15_000, "stop") { s.state == ProcessSession.State.STOPPED }
    }

    /** A batch file that starts node, as npx.cmd does: Windows runs it through cmd.exe. */
    private fun cmdWrapper(script: String): File {
        val js = File.createTempFile("rnc-tree", ".js").apply { writeText(script); deleteOnExit() }
        return File.createTempFile("rnc-tree", ".cmd").apply {
            writeText("@echo off\r\n\"$node\" \"${js.path}\"\r\n")
            deleteOnExit()
        }
    }

    private fun quote(s: String) = "'" + s.replace("\\", "\\\\").replace("'", "\\'") + "'"
}
