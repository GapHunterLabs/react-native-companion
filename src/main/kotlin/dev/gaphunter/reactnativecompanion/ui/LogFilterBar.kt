package dev.gaphunter.reactnativecompanion.ui

import com.intellij.ide.util.PropertiesComponent
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.ui.DocumentAdapter
import com.intellij.ui.SearchTextField
import com.intellij.util.ui.JBUI
import dev.gaphunter.reactnativecompanion.licensing.ProGate
import dev.gaphunter.reactnativecompanion.logs.LogFilter
import dev.gaphunter.reactnativecompanion.logs.LogLevel
import dev.gaphunter.reactnativecompanion.logs.SavedFilter
import dev.gaphunter.reactnativecompanion.logs.SavedFilters
import java.awt.FlowLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.Timer
import javax.swing.event.DocumentEvent

/**
 * Pro: filter a session's output by level and text, and keep named filters
 * per project. The controls are always visible; without a license, using
 * one opens the license dialog and leaves the output unfiltered.
 */
class LogFilterBar(private val project: Project, private val onChange: (LogFilter) -> Unit) : JPanel(FlowLayout(FlowLayout.LEFT, 4, 0)) {

    private val title = JLabel()
    private val level = JComboBox(LogLevel.entries.toTypedArray())
    private val text = SearchTextField(false)
    private val savedModel = DefaultComboBoxModel<String>()
    private val saved = JComboBox(savedModel)
    private val save = JButton("Save Filter")
    private var updating = false
    private val debounce = Timer(250) { emit() }.apply { isRepeats = false }

    init {
        border = JBUI.Borders.empty(2, 0)
        level.renderer = javax.swing.DefaultListCellRenderer().let { base ->
            javax.swing.ListCellRenderer<LogLevel> { list, value, index, selected, focus ->
                base.getListCellRendererComponent(list, value?.label, index, selected, focus)
            }
        }
        text.textEditor.columns = 16
        text.textEditor.toolTipText = "Show only lines that contain this text (not case-sensitive)"
        add(title)
        add(level)
        add(text)
        add(saved)
        add(save)
        refreshLabel()
        reloadSaved()

        level.addActionListener { if (!updating) changed() }
        text.addDocumentListener(object : DocumentAdapter() {
            override fun textChanged(e: DocumentEvent) {
                if (!updating) debounce.restart()
            }
        })
        saved.addActionListener {
            if (updating) return@addActionListener
            val name = saved.selectedItem as? String ?: return@addActionListener
            if (name == NONE) return@addActionListener
            val found = load().firstOrNull { it.name == name } ?: return@addActionListener
            if (!ProGate.allow("Saved log filters")) return@addActionListener resetQuietly()
            setQuietly(found.filter)
            onChange(found.filter)
        }
        save.addActionListener { saveCurrent() }
    }

    fun refreshLabel() {
        title.text = ProGate.label("Filter") + ":"
    }

    private fun changed() {
        debounce.stop()
        emit()
    }

    private fun emit() {
        val current = current()
        if (current.isActive && !ProGate.allow("Log filters")) {
            resetQuietly()
            return
        }
        onChange(current)
    }

    private fun current(): LogFilter =
        LogFilter(level.selectedItem as? LogLevel ?: LogLevel.INFO, text.text.take(LogFilter.MAX_TEXT))

    private fun saveCurrent() {
        if (!ProGate.allow("Saved log filters")) return
        val filter = current()
        val name = Messages.showInputDialog(project, "Name for this filter:", "Save Log Filter", null) ?: return
        try {
            val list = SavedFilters.upsert(load(), SavedFilter(name.trim(), filter))
            PropertiesComponent.getInstance(project).setList(KEY, list.map { SavedFilters.encode(it) })
            reloadSaved(selected = name.trim())
        } catch (e: SavedFilters.InvalidFilter) {
            Messages.showErrorDialog(project, e.message, "Save Log Filter")
        }
    }

    private fun load(): List<SavedFilter> =
        PropertiesComponent.getInstance(project).getList(KEY).orEmpty().mapNotNull { SavedFilters.decode(it) }

    private fun reloadSaved(selected: String? = null) {
        updating = true
        try {
            savedModel.removeAllElements()
            savedModel.addElement(NONE)
            load().forEach { savedModel.addElement(it.name) }
            saved.selectedItem = selected?.takeIf { savedModel.getIndexOf(it) >= 0 } ?: NONE
        } finally {
            updating = false
        }
    }

    private fun setQuietly(filter: LogFilter) {
        updating = true
        try {
            level.selectedItem = filter.minimum
            text.text = filter.text
        } finally {
            updating = false
        }
    }

    private fun resetQuietly() {
        setQuietly(LogFilter())
        updating = true
        try {
            saved.selectedItem = NONE
        } finally {
            updating = false
        }
    }

    companion object {
        private const val KEY = "dev.gaphunter.reactnativecompanion.savedLogFilters"
        private const val NONE = "Saved filters"
    }
}
