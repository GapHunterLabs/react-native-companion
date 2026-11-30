package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.ExecutableResolver
import java.io.File

/**
 * A tab's life cycle with real processes (`node` stands in for the CLIs): one process per tab whatever is clicked,
 * one "finished" per run, a queue that stops where it was stopped, a process that ignores Ctrl+C. Skipped where
 * Node.js isn't installed.
 */
class ProcessSessionLifecycleTest : BasePlatformTestCase() {

    private val node: String? = ExecutableResolver.find("node")?.path
    private val finished = mutableListOf<ProcessSession.State>()

    private fun session(vararg scripts: Pair<String, String?>): ProcessSession {
        val steps = scripts.map { (script, target) -> SessionStep(CommandSpec(node!!, listOf("-e", script), File(System.getProperty("java.io.tmpdir"))), target) }
        val s = ProcessSession(project, "lifecycle", steps, { emptyList() }, {}, { finished += it.state }, {}, {})
        Disposer.register(testRootDisposable, s)
        return s
    }

    private fun text(s: ProcessSession) = s.buffer.snapshot().joinToString("\n") { it.text }

    private fun pids(s: ProcessSession, tag: String) = Regex("""$tag (\d+)""").findAll(text(s)).map { it.groupValues[1].toLong() }.toList()

    private fun alive(pid: Long) = ProcessHandle.of(pid).map { it.isAlive }.orElse(false)

    private fun waitUntil(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what")
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(50)
        }
    }

    private val forever = "console.log('pid '+process.pid);setInterval(()=>{},1000)"

    /** The KDoc says start() is safe from any thread: a second call while running must not leave the first process orphaned. */
    fun `test start while running never runs a second process`() {
        if (node == null) return
        val s = session(forever to null)
        s.start()
        waitUntil(15_000, "the first pid") { pids(s, "pid").isNotEmpty() }
        try {
            s.start()
            Thread.sleep(3_000)
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            val all = pids(s, "pid")
            assertEquals("one process per tab: $all", 1, all.size)
            s.stop()
            waitUntil(15_000, "stop") { s.state == ProcessSession.State.STOPPED }
            all.forEach { pid -> waitUntil(10_000, "pid $pid to end") { !alive(pid) } }
        } finally {
            // Whatever the result, no process of this test outlives it.
            pids(s, "pid").forEach { pid -> ProcessHandle.of(pid).ifPresent { it.destroyForcibly() } }
        }
    }

    fun `test each run reports finished once, and a restart is not a finish`() {
        if (node == null) return
        val s = session(forever to null)
        s.start()
        waitUntil(15_000, "pid") { pids(s, "pid").size == 1 }
        s.restart()
        waitUntil(30_000, "the second run") { pids(s, "pid").size == 2 && s.isRunning }
        assertEquals("a restart doesn't report the first run as finished", emptyList<ProcessSession.State>(), finished)
        s.stop()
        waitUntil(15_000, "stop") { s.state == ProcessSession.State.STOPPED }
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(listOf(ProcessSession.State.STOPPED), finished)
    }

    fun `test stopping a queue skips the devices after it and a restart runs them all again`() {
        if (node == null) return
        val s = session("console.log('one');process.exit(0)" to "Phone A", "$forever;console.log('two')" to "Phone B", "console.log('three')" to "Phone C")
        s.start()
        // The tab's own "> node -e ..." line quotes the script: wait for the line the process printed.
        waitUntil(30_000, "the second device") { Regex("""(?m)^two$""").containsMatchIn(text(s)) && s.isRunning }
        s.stop()
        waitUntil(15_000, "stop") { s.state == ProcessSession.State.STOPPED }
        assertFalse("the third device never ran", Regex("""(?m)^three$""").containsMatchIn(text(s)))
        s.restart()
        // Wait for the second device's own output: between two devices there is no process, and a stop there is a no-op.
        waitUntil(30_000, "the second device again") { Regex("""(?m)^two$""").findAll(text(s)).count() == 2 && s.isRunning }
        assertEquals("the restart ran the first device again", 2, Regex("""(?m)^one$""").findAll(text(s)).count())
        s.stop()
        waitUntil(15_000, "stop again") { s.state == ProcessSession.State.STOPPED }
    }

    /** Metro ignores a first Ctrl+C sometimes; on macOS and Linux the soft stop must still end in a kill. */
    fun `test a process that ignores Ctrl+C still stops`() {
        if (node == null) return
        val s = session("process.on('SIGINT',()=>console.log('ignored'));$forever" to null)
        s.start()
        waitUntil(15_000, "pid") { pids(s, "pid").isNotEmpty() }
        val pid = pids(s, "pid").single()
        s.stop()
        waitUntil(30_000, "the session to stop") { s.state == ProcessSession.State.STOPPED }
        waitUntil(10_000, "the process to end") { !alive(pid) }
    }

    fun `test stop and restart on a finished tab are safe`() {
        if (node == null) return
        val s = session("process.exit(4)" to null)
        s.start()
        waitUntil(15_000, "the run to fail") { s.state == ProcessSession.State.FAILED }
        assertEquals(4, s.exitCode)
        val ended = s.endedAt!!
        assertTrue(!ended.isBefore(s.startedAt!!))
        s.stop()
        assertEquals("stop on an ended tab does nothing", ProcessSession.State.FAILED, s.state)
        s.restart()
        waitUntil(15_000, "the rerun") { s.endedAt != null && s.endedAt!!.isAfter(ended) }
        assertEquals(ProcessSession.State.FAILED, s.state)
        assertEquals(listOf(ProcessSession.State.FAILED, ProcessSession.State.FAILED), finished)
    }

    fun `test a session without steps never starts`() {
        val s = ProcessSession(project, "empty", emptyList(), { emptyList() }, {}, { finished += it.state }, {}, {})
        Disposer.register(testRootDisposable, s)
        s.start()
        s.restart()
        s.stop()
        assertEquals(ProcessSession.State.NOT_STARTED, s.state)
        assertFalse(s.hasProcess)
        assertTrue(finished.isEmpty())
    }
}
