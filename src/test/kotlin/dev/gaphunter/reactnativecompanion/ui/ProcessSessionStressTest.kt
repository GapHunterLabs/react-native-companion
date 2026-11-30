package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.logs.LogBuffer
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.ExecutableResolver
import java.io.File

/**
 * Real processes under load: `node` floods the tab, and `node` stands in for a run whose device goes offline halfway.
 * Skipped where Node.js isn't installed.
 */
class ProcessSessionStressTest : BasePlatformTestCase() {

    private val node: String? = ExecutableResolver.find("node")?.path

    private fun session(script: String): ProcessSession {
        val spec = CommandSpec(node!!, listOf("-e", script), File(System.getProperty("java.io.tmpdir")))
        val s = ProcessSession(project, "stress", listOf(SessionStep(spec, "SM A325M")), { emptyList() }, {}, {}, {}, {})
        Disposer.register(testRootDisposable, s)
        return s
    }

    private fun waitUntil(timeoutMs: Long, what: String, s: ProcessSession, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what (state ${s.state})")
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    fun `test a flood of output keeps the last lines and the UI thread answering`() {
        if (node == null) return
        val total = 200_000
        val s = session("let b='';for(let i=0;i<$total;i++){b+='line '+i+'\\n';if(b.length>65536){process.stdout.write(b);b=''}}process.stdout.write(b)")
        var worstMs = 0L
        s.start()
        val deadline = System.currentTimeMillis() + 180_000
        while (s.isRunning || s.state == ProcessSession.State.NOT_STARTED) {
            if (System.currentTimeMillis() > deadline) fail("the flood didn't end in 3 minutes")
            // How long the UI thread takes to run a task posted now: the freeze a user would feel.
            val posted = System.nanoTime()
            var ranAt = 0L
            ApplicationManager.getApplication().invokeLater { ranAt = System.nanoTime() }
            while (ranAt == 0L) {
                PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
                Thread.sleep(5)
            }
            worstMs = maxOf(worstMs, (ranAt - posted) / 1_000_000)
            Thread.sleep(50)
        }
        waitUntil(10_000, "the session to settle", s) { s.state == ProcessSession.State.FINISHED }
        val lines = s.buffer.snapshot()
        assertEquals(LogBuffer.DEFAULT_CAPACITY, lines.size)
        assertEquals("line ${total - 1}", lines.last { it.text.startsWith("line ") }.text)
        assertTrue("dropped ${s.buffer.dropped}", s.buffer.dropped >= total - LogBuffer.DEFAULT_CAPACITY)
        assertTrue("the UI thread waited $worstMs ms at worst", worstMs < 2_000)
    }

    fun `test a device that goes offline mid-run fails the tab with the CLI's own message`() {
        if (node == null) return
        // What `run-android` prints when adb loses the phone during the install.
        val script = """
            console.log('info Installing the app...');
            console.log('> Task :app:installDebug');
            setTimeout(() => {
              console.error("adb: device offline");
              console.error("error Failed to install the app. Command failed with exit code 1: adb -s 192.168.1.2:39323 install -r -d app-debug.apk");
              process.exit(1);
            }, 300);
        """.trimIndent()
        val s = session(script)
        s.start()
        waitUntil(30_000, "the run to fail", s) { s.state == ProcessSession.State.FAILED }
        assertEquals(1, s.exitCode)
        val text = s.buffer.snapshot().joinToString("\n") { it.text }
        assertTrue(text, "adb: device offline" in text)
        assertTrue(text, "Failed to install the app" in text)
        // The tab's own "> node -e ..." line quotes the script, so only the line the process printed is checked.
        assertTrue("the error line is on stderr", s.buffer.snapshot().single { it.text == "adb: device offline" }.stderr)
        assertFalse(s.isRunning)
    }
}
