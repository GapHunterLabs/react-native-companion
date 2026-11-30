package dev.gaphunter.reactnativecompanion.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.TestDialog
import com.intellij.openapi.ui.TestDialogManager
import com.intellij.openapi.ui.TestInputDialog
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.SearchTextField
import dev.gaphunter.reactnativecompanion.licensing.ProGate
import dev.gaphunter.reactnativecompanion.logs.LogFilter
import dev.gaphunter.reactnativecompanion.logs.LogLevel
import dev.gaphunter.reactnativecompanion.logs.SavedFilters
import java.awt.Component
import java.awt.Container
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel

/**
 * The filter bar of a tab through its own controls, with the license injected through [ProGate]. The filter text is
 * plain text, never a regex, so `(` or `[` can't break it. Saved filters live in the project's settings.
 */
class LogFilterBarTest : BasePlatformTestCase() {

    private lateinit var savedCheck: () -> Boolean?
    private lateinit var savedRequest: (String) -> Unit
    private var savedDialog: TestDialog? = null
    private var savedInput: TestInputDialog? = null
    private val requests = mutableListOf<String>()
    private val errors = mutableListOf<String>()
    private val emitted = mutableListOf<LogFilter>()
    private var licensed = false
    private var typedName: String? = "Errors"

    override fun setUp() {
        super.setUp()
        savedCheck = ProGate.licenseCheck
        savedRequest = ProGate.licenseRequest
        ProGate.licenseCheck = { licensed }
        ProGate.licenseRequest = { requests += it.substringBefore(" is part of") }
        savedDialog = TestDialogManager.setTestDialog { message -> errors += message; Messages.OK }
        savedInput = TestDialogManager.setTestInputDialog { typedName }
        // The light test project is shared by every test: start each one without saved filters.
        PropertiesComponent.getInstance(project).setList("dev.gaphunter.reactnativecompanion.savedLogFilters", null)
    }

    override fun tearDown() {
        try {
            ProGate.licenseCheck = savedCheck
            ProGate.licenseRequest = savedRequest
            TestDialogManager.setTestDialog(savedDialog ?: TestDialog.DEFAULT)
            TestDialogManager.setTestInputDialog(savedInput ?: TestInputDialog.DEFAULT)
        } finally {
            super.tearDown()
        }
    }

    private fun bar() = LogFilterBar(project) { emitted += it }

    private fun all(c: Component): List<Component> = listOf(c) + ((c as? Container)?.components.orEmpty().flatMap { all(it) })

    @Suppress("UNCHECKED_CAST")
    private fun levelCombo(b: LogFilterBar) = all(b).filterIsInstance<JComboBox<*>>().first { it.getItemAt(0) is LogLevel } as JComboBox<LogLevel>

    @Suppress("UNCHECKED_CAST")
    private fun savedCombo(b: LogFilterBar) = all(b).filterIsInstance<JComboBox<*>>().first { it.getItemAt(0) is String } as JComboBox<String>

    private fun search(b: LogFilterBar) = all(b).filterIsInstance<SearchTextField>().single()

    private fun saveButton(b: LogFilterBar) = all(b).filterIsInstance<JButton>().single { it.text == "Save Filter" }

    private fun savedNames(b: LogFilterBar) = (1 until savedCombo(b).itemCount).map { savedCombo(b).getItemAt(it) }

    /** Typing is debounced by 250 ms: waits for it to settle. */
    private fun type(b: LogFilterBar, text: String) {
        search(b).text = text
        val deadline = System.currentTimeMillis() + 2_000
        while (System.currentTimeMillis() < deadline) {
            PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
            Thread.sleep(20)
        }
    }

    private fun store(vararg values: String) =
        PropertiesComponent.getInstance(project).setList("dev.gaphunter.reactnativecompanion.savedLogFilters", values.toList())

    fun `test the label says Pro without a license`() {
        val b = bar()
        assertEquals("Filter (Pro):", all(b).filterIsInstance<JLabel>().first().text)
        licensed = true
        b.refreshLabel()
        assertEquals("Filter:", all(b).filterIsInstance<JLabel>().first().text)
    }

    fun `test without a license typing asks for one and leaves the output unfiltered`() {
        val b = bar()
        type(b, "metro")
        assertEquals(listOf("Log filters"), requests)
        assertEquals("", search(b).text)
        assertEquals("nothing filtered", emptyList<LogFilter>(), emitted)
    }

    fun `test without a license a level other than all output asks for one`() {
        val b = bar()
        levelCombo(b).selectedItem = LogLevel.ERROR
        assertEquals(listOf("Log filters"), requests)
        assertEquals(LogLevel.INFO, levelCombo(b).selectedItem)
        assertEquals(emptyList<LogFilter>(), emitted)
    }

    fun `test without a license saving and picking a saved filter both ask for one`() {
        store(SavedFilters.encode(dev.gaphunter.reactnativecompanion.logs.SavedFilter("Errors", LogFilter(LogLevel.ERROR, ""))))
        val b = bar()
        saveButton(b).doClick()
        savedCombo(b).selectedItem = "Errors"
        assertEquals(listOf("Saved log filters", "Saved log filters"), requests)
        assertEquals(LogLevel.INFO, levelCombo(b).selectedItem)
        assertEquals(emptyList<LogFilter>(), emitted)
    }

    fun `test with a license the filter reaches the tab, special characters as plain text`() {
        licensed = true
        val b = bar()
        levelCombo(b).selectedItem = LogLevel.WARNING
        type(b, "Unable to resolve module (src/[id].tsx")
        assertEquals(LogFilter(LogLevel.WARNING, "Unable to resolve module (src/[id].tsx"), emitted.last())
        assertTrue(emitted.last().accepts("warn Unable to resolve module (src/[id].tsx) from App"))
        assertTrue(requests.isEmpty())
    }

    fun `test the filter text is cut at its limit`() {
        licensed = true
        val b = bar()
        type(b, "a".repeat(LogFilter.MAX_TEXT + 50))
        assertEquals(LogFilter.MAX_TEXT, emitted.last().text.length)
    }

    fun `test a saved filter survives a new tab and applies when picked`() {
        licensed = true
        val first = bar()
        levelCombo(first).selectedItem = LogLevel.ERROR
        type(first, "gradle")
        typedName = "  Gradle errors  "
        saveButton(first).doClick()
        assertEquals(listOf("Gradle errors"), savedNames(first))
        assertEquals("the new filter is selected", "Gradle errors", savedCombo(first).selectedItem)

        val second = bar()
        assertEquals(listOf("Gradle errors"), savedNames(second))
        emitted.clear()
        savedCombo(second).selectedItem = "Gradle errors"
        assertEquals(listOf(LogFilter(LogLevel.ERROR, "gradle")), emitted)
        assertEquals(LogLevel.ERROR, levelCombo(second).selectedItem)
        assertEquals("gradle", search(second).text)
    }

    fun `test saving the same name in another case replaces it`() {
        licensed = true
        val b = bar()
        typedName = "Errors"
        saveButton(b).doClick()
        typedName = "ERRORS"
        saveButton(b).doClick()
        assertEquals(listOf("ERRORS"), savedNames(b))
    }

    fun `test a cancelled, blank, too long or control-character name saves nothing`() {
        licensed = true
        val b = bar()
        typedName = null
        saveButton(b).doClick()
        assertEquals("cancel shows no error", emptyList<String>(), errors)
        for (name in listOf("   ", "x".repeat(SavedFilters.MAX_NAME + 1), "tab\there")) {
            typedName = name
            saveButton(b).doClick()
        }
        assertEquals(3, errors.size)
        assertEquals(emptyList<String>(), savedNames(b))
    }

    fun `test only the newest twenty saved filters are kept`() {
        licensed = true
        val b = bar()
        for (i in 1..SavedFilters.MAX_SAVED + 3) {
            typedName = "f$i"
            saveButton(b).doClick()
        }
        assertEquals((4..SavedFilters.MAX_SAVED + 3).map { "f$it" }, savedNames(b))
    }

    fun `test stored values that don't decode are skipped`() {
        store("only-two\u001FERROR", "bad\u001FLOUD\u001Fx", "ok\u001FWARNING\u001Fmetro", "", "ctl\u0007\u001FERROR\u001Fx")
        assertEquals(listOf("ok"), savedNames(bar()))
    }
}
