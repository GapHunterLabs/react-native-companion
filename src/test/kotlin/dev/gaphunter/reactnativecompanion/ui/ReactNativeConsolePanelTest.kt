package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.Disposable
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.util.Disposer
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import dev.gaphunter.reactnativecompanion.licensing.ProGate
import java.awt.Component
import java.awt.Container
import java.io.File
import javax.swing.AbstractButton
import javax.swing.JTabbedPane

/**
 * The tool window panel through its own controls: buttons are found by their text and clicked, as a user would.
 * The license is injected through [ProGate]; any dialog the test doesn't expect fails it. Tabs come from
 * Check Environment, which opens a tab without starting a React Native command.
 *
 * Not covered here: the notification when a run ends (it depends on window focus) and the Export Log toolbar action.
 */
class ReactNativeConsolePanelTest : BasePlatformTestCase() {

    private lateinit var savedCheck: () -> Boolean?
    private lateinit var savedRequest: (String) -> Unit
    private var savedDialog: TestDialog? = null
    private val requests = mutableListOf<String>()
    private val dialogs = mutableListOf<String>()
    private var licensed = false

    override fun setUp() {
        super.setUp()
        savedCheck = ProGate.licenseCheck
        savedRequest = ProGate.licenseRequest
        ProGate.licenseCheck = { licensed }
        ProGate.licenseRequest = { requests += it }
        savedDialog = TestDialogManager.setTestDialog { message -> dialogs += message; Messages.OK }
        File(project.basePath!!).mkdirs()
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedCheck
            ProGate.licenseRequest = savedRequest
            TestDialogManager.setTestDialog(savedDialog ?: TestDialog.DEFAULT)
        } finally {
            super.tearDown()
        }
    }

    private fun panel(): ReactNativeConsolePanel =
        ReactNativeConsolePanel(project).also { Disposer.register(testRootDisposable, it) }

    private fun all(c: Component): List<Component> =
        listOf(c) + ((c as? Container)?.components.orEmpty().flatMap { all(it) })

    /** "Project: Expo · npm Device:" read as one phrase: every label that names a field is set apart from the control before it. */
    fun `test field labels are set apart from the control before them`() {
        val labels = all(panel()).filterIsInstance<javax.swing.JLabel>()
        for (name in listOf("App:", "Device:", "Environment:", "Preset:")) {
            val label = labels.singleOrNull { it.text == name }
            assertNotNull("label $name", label)
            assertTrue("$name left gap was ${label!!.insets.left}", label.insets.left >= 8)
        }
    }

    private fun button(root: Component, startsWith: String): AbstractButton =
        all(root).filterIsInstance<AbstractButton>().firstOrNull { it.text?.startsWith(startsWith) == true }
            ?: error("no button starting with '$startsWith' in ${all(root).filterIsInstance<AbstractButton>().map { it.text }}")

    private fun sessions(root: Component): List<ProcessSession> = all(root).filterIsInstance<ProcessSession>()

    private fun tabCount(root: Component): Int = all(root).filterIsInstance<JTabbedPane>().singleOrNull()?.tabCount ?: 0

    private fun text(s: ProcessSession) = s.buffer.snapshot().joinToString("\n") { it.text }

    private fun waitUntil(timeoutMs: Long, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) fail("timed out waiting for $what")
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(50)
        }
    }

    /** Clicks Check Environment and waits until its tab has written its verdict. */
    private fun checkEnvironment(p: ReactNativeConsolePanel): ProcessSession {
        val before = sessions(p).toSet()
        button(p, "Check Environment").doClick()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        val session = (sessions(p) - before).single()
        waitUntil(60_000, "the environment check to finish") {
            text(session).let { "Everything needed was found." in it || "Fix the items marked" in it }
        }
        return session
    }

    fun `test Pro controls say Pro without a license and lose the mark with one`() {
        val p = panel()
        for (name in listOf("Run on Several Devices", "Start Emulator", "Run Preset")) {
            assertTrue(button(p, name).text, button(p, name).text.endsWith("(Pro)"))
        }
        licensed = true
        button(p, "Refresh").doClick()
        for (name in listOf("Run on Several Devices", "Start Emulator", "Run Preset")) {
            assertFalse(button(p, name).text, button(p, name).text.endsWith("(Pro)"))
        }
    }

    fun `test every Pro button asks for a license and does nothing else without one`() {
        val p = panel()
        button(p, "Run on Several Devices").doClick()
        button(p, "Start Emulator").doClick()
        button(p, "Run Preset").doClick()
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
        assertEquals(3, requests.size)
        assertTrue(requests[0], requests[0].startsWith("Run on several devices is part of React Native Companion Pro"))
        assertTrue(requests[1], requests[1].startsWith("Starting an emulator is part of"))
        assertTrue(requests[2], requests[2].startsWith("Team presets is part of"))
        assertEquals("no dialog besides the license request", emptyList<String>(), dialogs)
        assertEquals("no tab opened", 0, tabCount(p))
    }

    fun `test a tab's saved filters are Pro too`() {
        val p = panel()
        val session = checkEnvironment(p)
        button(session, "Save Filter").doClick()
        assertEquals(listOf("Saved log filters"), requests.map { it.substringBefore(" is part of") })
    }

    fun `test tabs stay at the limit and the oldest finished one closes first`() {
        val p = panel()
        val first = checkEnvironment(p)
        val second = checkEnvironment(p)
        repeat(ReactNativeConsolePanel.MAX_TABS) { checkEnvironment(p) }
        assertEquals(ReactNativeConsolePanel.MAX_TABS, tabCount(p))
        assertFalse("the oldest tab closed", first in sessions(p))
        assertFalse("then the next oldest", second in sessions(p))
    }

    fun `test disposing the panel disposes every tab`() {
        val p = panel()
        val tabs = listOf(checkEnvironment(p), checkEnvironment(p))
        val disposed = mutableListOf<ProcessSession>()
        tabs.forEach { s -> Disposer.register(s, Disposable { disposed += s }) }
        Disposer.dispose(p)
        assertEquals(tabs.toSet(), disposed.toSet())
    }
}
