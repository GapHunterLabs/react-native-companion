package dev.gaphunter.reactnativecompanion.ui

import com.intellij.openapi.ui.DialogWrapper
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.ui.CheckBoxList
import dev.gaphunter.reactnativecompanion.runner.DeviceTarget
import dev.gaphunter.reactnativecompanion.runner.Platform

/** "Run on several devices": the dialog is built for real (not shown) and its check boxes are toggled. */
class DeviceChooserDialogTest : BasePlatformTestCase() {

    private val usb = DeviceTarget(Platform.ANDROID, "R58RA0HDETE", "SM A325M (R58RA0HDETE)", "device")
    private val wifi = DeviceTarget(Platform.ANDROID, "192.168.1.2:39323", "SM A325M (192.168.1.2:39323)", "device")
    private val emulator = DeviceTarget(Platform.ANDROID, "emulator-5554", "emulator-5554", "device")
    private val iphone = DeviceTarget(Platform.IOS, "87654321-4321-4321-4321-210987654321", "iPhone 15 Pro", "Shutdown")


    private fun <T> withDialog(devices: List<DeviceTarget>, body: (DeviceChooserDialog, CheckBoxList<DeviceTarget>) -> T): T {
        val dialog = DeviceChooserDialog(project, devices)
        try {
            // Headless tests build the dialog without a window (no content pane): its list is read directly.
            val field = DeviceChooserDialog::class.java.getDeclaredField("list").apply { isAccessible = true }
            @Suppress("UNCHECKED_CAST")
            val list = field.get(dialog) as CheckBoxList<DeviceTarget>
            return body(dialog, list)
        } finally {
            dialog.close(DialogWrapper.CANCEL_EXIT_CODE)
        }
    }

    fun `test every device starts checked, in the order it was listed`() {
        withDialog(listOf(emulator, iphone, usb)) { dialog, list ->
            assertEquals("Run on Several Devices", dialog.title)
            assertEquals(3, list.itemsCount)
            assertEquals(listOf(emulator, iphone, usb), dialog.chosen())
        }
    }

    fun `test an unchecked device is left out and checking it again brings it back in place`() {
        withDialog(listOf(emulator, iphone, usb)) { dialog, list ->
            list.setItemSelected(iphone, false)
            assertEquals(listOf(emulator, usb), dialog.chosen())
            list.setItemSelected(iphone, true)
            assertEquals(listOf(emulator, iphone, usb), dialog.chosen())
        }
    }

    fun `test unchecking everything chooses nothing`() {
        withDialog(listOf(emulator, usb)) { dialog, list ->
            list.setItemSelected(emulator, false)
            list.setItemSelected(usb, false)
            assertEquals(emptyList<DeviceTarget>(), dialog.chosen())
        }
    }

    fun `test each row reads as the picker shows it, with a shut-down simulator marked`() {
        withDialog(listOf(wifi, iphone)) { _, list ->
            val rows = (0 until list.itemsCount).map { list.getItemAt(it).toString() }
            assertEquals(listOf("Android: SM A325M (192.168.1.2:39323)", "iOS: iPhone 15 Pro (Shutdown)"), rows)
        }
    }

    /**
     * One phone on USB and on Wi-Fi is two rows today, both checked, so the app would be installed twice on the same
     * phone. Pinned so that unifying them (one entry per hardware serial) changes this test on purpose.
     */
    fun `test one phone on USB and Wi-Fi is two rows today`() {
        withDialog(listOf(usb, wifi)) { dialog, _ ->
            assertEquals(listOf(usb, wifi), dialog.chosen())
        }
    }

    fun `test an empty list builds and chooses nothing`() {
        withDialog(emptyList()) { dialog, list ->
            assertEquals(0, list.itemsCount)
            assertEquals(emptyList<DeviceTarget>(), dialog.chosen())
        }
    }
}
