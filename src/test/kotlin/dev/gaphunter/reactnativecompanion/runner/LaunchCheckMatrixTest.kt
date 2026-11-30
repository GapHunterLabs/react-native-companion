package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every combination of action, selection, connected devices and "does it launch the app", against an oracle written
 * separately from [LaunchCheck.evaluate], plus the messages each answer shows.
 */
class LaunchCheckMatrixTest {

    private val phone = DeviceTarget(Platform.ANDROID, "R58RA0HDETE", "SM A325M (R58RA0HDETE)", "device")
    private val sim = DeviceTarget(Platform.IOS, "87654321-4321-4321-4321-210987654321", "iPhone 15 Pro", "Booted")

    private enum class Expected { OK, WRONG_PLATFORM, DISCONNECTED, NO_DEVICE }

    /** The rules in plain order, as the panel documents them. */
    private fun oracle(action: Action, selected: DeviceTarget?, connected: List<DeviceTarget>?, launches: Boolean): Expected {
        val platform = action.platform ?: return Expected.OK
        if (!launches) return Expected.OK
        if (selected != null && selected.platform != platform) return Expected.WRONG_PLATFORM
        if (connected == null) return Expected.OK
        if (selected != null) return if (connected.any { it.platform == selected.platform && it.id == selected.id }) Expected.OK else Expected.DISCONNECTED
        return if (connected.any { it.platform == platform }) Expected.OK else Expected.NO_DEVICE
    }

    private fun kind(c: LaunchCheck) = when (c) {
        LaunchCheck.Ok -> Expected.OK
        is LaunchCheck.WrongPlatform -> Expected.WRONG_PLATFORM
        is LaunchCheck.Disconnected -> Expected.DISCONNECTED
        is LaunchCheck.NoDevice -> Expected.NO_DEVICE
    }

    private fun message(c: LaunchCheck): String? = when (c) {
        LaunchCheck.Ok -> null
        is LaunchCheck.WrongPlatform -> c.message
        is LaunchCheck.Disconnected -> c.message
        is LaunchCheck.NoDevice -> c.message
    }

    @Test
    fun everyCombinationMatchesTheOracleAndEveryMessageReadsRight() {
        val selections = listOf(null, phone, sim)
        val lists = listOf(null, emptyList(), listOf(phone), listOf(sim), listOf(phone, sim))
        var cases = 0
        for (action in Action.entries) for (selected in selections) for (connected in lists) for (launches in listOf(false, true)) {
            val check = LaunchCheck.evaluate(action, selected, connected, launches)
            val what = "$action selected=${selected?.platform} connected=${connected?.map { it.platform }} launches=$launches"
            assertEquals(what, oracle(action, selected, connected, launches), kind(check))
            message(check)?.let { text ->
                assertTrue(what, text.isNotBlank())
                assertFalse("\"null\" in: $text", "null" in text)
                assertTrue("names the device or platform: $text",
                    (selected != null && selected.name in text) || (action.platform != null && action.platform!!.displayName in text))
            }
            cases++
        }
        assertEquals(150, cases)
    }

    @Test
    fun aSimulatorChosenShutDownIsTheSameDeviceOnceBooted() {
        val chosen = DeviceTarget(Platform.IOS, sim.id, "iPhone 15 Pro", "Shutdown")
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.RUN_IOS, chosen, listOf(sim), true))
    }

    @Test
    fun aReleaseThatInstallsChecksThePlatformAndTheDevServerIgnoresTheSelection() {
        assertTrue(LaunchCheck.evaluate(Action.RELEASE_IOS, phone, listOf(phone, sim), true) is LaunchCheck.WrongPlatform)
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.START, phone, emptyList(), true))
    }

    /** Wireless debugging changes the port on every reconnect: the old serial is gone, so the phone reads as disconnected. */
    @Test
    fun aPhoneOnWifiThatReconnectedOnAnotherPortIsDisconnected() {
        val before = DeviceTarget(Platform.ANDROID, "192.168.1.2:39323", "SM A325M (192.168.1.2:39323)")
        val after = DeviceTarget(Platform.ANDROID, "192.168.1.2:41007", "SM A325M (192.168.1.2:41007)")
        val check = LaunchCheck.evaluate(Action.RUN_ANDROID, before, listOf(after), true)
        assertTrue(check is LaunchCheck.Disconnected)
        assertEquals(
            "SM A325M (192.168.1.2:39323) is no longer connected (adb doesn't list it). Reconnect it and press Refresh, or run on the default device.",
            (check as LaunchCheck.Disconnected).message,
        )
    }

    @Test
    fun eachMessageMatchesItsPlatform() {
        assertEquals(
            "iPhone 15 Pro is an iOS device, so Run Android can't use it. The Android CLI would pick its own default device instead.",
            (LaunchCheck.evaluate(Action.RUN_ANDROID, sim, null, true) as LaunchCheck.WrongPlatform).message,
        )
        assertTrue((LaunchCheck.evaluate(Action.RUN_IOS, sim, emptyList(), true) as LaunchCheck.Disconnected).message.contains("simctl doesn't list it"))
        assertTrue((LaunchCheck.evaluate(Action.RUN_ANDROID, null, emptyList(), true) as LaunchCheck.NoDevice).message.contains("USB debugging"))
        assertTrue((LaunchCheck.evaluate(Action.RUN_IOS, null, emptyList(), true) as LaunchCheck.NoDevice).message.contains("Boot a simulator"))
    }
}
