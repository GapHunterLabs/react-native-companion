package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.DialogWrapper
import com.intellij.ui.CheckBoxList
import com.intellij.ui.components.JBScrollPane
import com.intellij.util.ui.JBUI
import dev.gaphunter.reactnativecompanion.runner.DeviceTarget
import java.awt.BorderLayout
import javax.swing.JComponent
import javax.swing.JLabel
import javax.swing.JPanel

/** Pro: pick the devices for "Run on several devices". All are checked to start with. */
class DeviceChooserDialog(project: Project, private val devices: List<DeviceTarget>) : DialogWrapper(project) {
    private val list = CheckBoxList<DeviceTarget>()

    init {
        title = "Run on Several Devices"
        devices.forEach { list.addItem(it, it.toString(), true) }
        init()
    }

    override fun createCenterPanel(): JComponent {
        val panel = JPanel(BorderLayout(0, 8))
        panel.add(
            JLabel("<html>The app is installed and opened on each checked device, one after another,<br>against one dev server.</html>"),
            BorderLayout.NORTH,
        )
        panel.add(JBScrollPane(list).apply { preferredSize = JBUI.size(420, 220) }, BorderLayout.CENTER)
        return panel
    }

    fun chosen(): List<DeviceTarget> = devices.filter { list.isItemSelected(it) }
}
