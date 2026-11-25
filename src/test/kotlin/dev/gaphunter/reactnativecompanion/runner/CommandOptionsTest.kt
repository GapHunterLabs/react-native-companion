package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Every RunOptions field against every action and both toolchains. The flags
 * were checked against the CLIs' own --help: Expo CLI (SDK 58) and
 * @react-native-community/cli 20.2, 2026-11-24.
 */
class CommandOptionsTest {
    private val a32 = DeviceTarget(Platform.ANDROID, "R58RA0HDETE", "SM A325M (R58RA0HDETE)")
    private val iphone = DeviceTarget(Platform.IOS, "87654321-4321-4321-4321-210987654321", "iPhone 15 Pro")

    private fun rn(action: Action, device: DeviceTarget? = null, o: RunOptions = RunOptions()) =
        CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, action, device, o)

    private fun expo(action: Action, device: DeviceTarget? = null, o: RunOptions = RunOptions()) =
        CommandPlan.npxArguments(ProjectKind.EXPO, action, device, o)

    @Test
    fun `clear cache uses each CLI's own flag and only on start`() {
        val o = RunOptions(clearCache = true)
        assertEquals(listOf("react-native", "start", "--reset-cache"), rn(Action.START, o = o))
        assertEquals(listOf("expo", "start", "--clear"), expo(Action.START, o = o))
        assertEquals(listOf("react-native", "run-android"), rn(Action.RUN_ANDROID, o = o))
        assertEquals(listOf("expo", "run:android"), expo(Action.RUN_ANDROID, o = o))
    }

    @Test
    fun `the default port is never passed, another one is`() {
        assertEquals(listOf("expo", "start"), expo(Action.START, o = RunOptions(port = 8081)))
        assertEquals(listOf("expo", "start", "--port", "8082"), expo(Action.START, o = RunOptions(port = 8082)))
        assertEquals(listOf("react-native", "start", "--port", "8082"), rn(Action.START, o = RunOptions(port = 8082)))
        assertEquals(
            listOf("react-native", "run-android", "--deviceId", "R58RA0HDETE", "--port", "8082"),
            rn(Action.RUN_ANDROID, a32, RunOptions(port = 8082)),
        )
    }

    @Test
    fun `a build-only release takes no port, a release that installs does`() {
        assertEquals(listOf("react-native", "build-android", "--mode=release"), rn(Action.RELEASE_ANDROID, o = RunOptions(port = 8082)))
        assertEquals(
            listOf("expo", "run:android", "--variant", "release", "--port", "8082"),
            expo(Action.RELEASE_ANDROID, o = RunOptions(port = 8082)),
        )
    }

    @Test
    fun `dev client is Expo only and only on start`() {
        assertEquals(listOf("expo", "start", "--dev-client"), expo(Action.START, o = RunOptions(devClient = true)))
        assertEquals(listOf("react-native", "start"), rn(Action.START, o = RunOptions(devClient = true)))
        assertEquals(listOf("expo", "run:ios"), expo(Action.RUN_IOS, o = RunOptions(devClient = true)))
    }

    @Test
    fun `install release switches the React Native CLI from build to run`() {
        val o = RunOptions(installRelease = true)
        assertEquals(listOf("react-native", "run-android", "--mode=release", "--deviceId", "R58RA0HDETE"), rn(Action.RELEASE_ANDROID, a32, o))
        assertEquals(listOf("react-native", "run-ios", "--mode=Release", "--udid", iphone.id), rn(Action.RELEASE_IOS, iphone, o))
        // Expo's local release builds always install: the option changes nothing there.
        assertEquals(expo(Action.RELEASE_ANDROID, a32), expo(Action.RELEASE_ANDROID, a32, o))
    }

    @Test
    fun `no bundler uses each CLI's flag, only where the app is launched`() {
        val o = RunOptions(noBundler = true)
        assertEquals(listOf("expo", "run:android", "--device", "R58RA0HDETE", "--no-bundler"), expo(Action.RUN_ANDROID, a32, o))
        assertEquals(listOf("react-native", "run-android", "--deviceId", "R58RA0HDETE", "--no-packager"), rn(Action.RUN_ANDROID, a32, o))
        assertEquals(listOf("expo", "start"), expo(Action.START, o = o))
        assertEquals(listOf("react-native", "build-android", "--mode=release"), rn(Action.RELEASE_ANDROID, o = o))
    }

    @Test
    fun `extra args are appended last, each as its own argument`() {
        val o = RunOptions(extraArgs = listOf("--active-arch-only", "--mode=stagingDebug"))
        assertEquals(listOf("react-native", "run-android", "--active-arch-only", "--mode=stagingDebug"), rn(Action.RUN_ANDROID, o = o))
    }

    @Test
    fun `with a dev server of the tool window running, runs use its port and never start another`() {
        val o = CommandPlan.withRunningDevServer(RunOptions(), 8082)
        assertEquals(listOf("react-native", "run-android", "--deviceId", "R58RA0HDETE", "--port", "8082", "--no-packager"), rn(Action.RUN_ANDROID, a32, o))
        assertEquals(listOf("expo", "run:android", "--device", "R58RA0HDETE", "--no-bundler"), expo(Action.RUN_ANDROID, a32, CommandPlan.withRunningDevServer(RunOptions(), 8081)))
        assertEquals("a preset's own port wins", 9000, CommandPlan.withRunningDevServer(RunOptions(port = 9000), 8082).port)
        assertEquals("a build-only release is unaffected", listOf("react-native", "build-android", "--mode=release"), rn(Action.RELEASE_ANDROID, o = o))
    }

    @Test
    fun `launchesApp matches each action`() {
        assertTrue(CommandPlan.launchesApp(ProjectKind.EXPO, Action.RUN_ANDROID))
        assertTrue(CommandPlan.launchesApp(ProjectKind.EXPO, Action.RELEASE_IOS))
        assertFalse(CommandPlan.launchesApp(ProjectKind.REACT_NATIVE_CLI, Action.RELEASE_ANDROID))
        assertTrue(CommandPlan.launchesApp(ProjectKind.REACT_NATIVE_CLI, Action.RELEASE_ANDROID, RunOptions(installRelease = true)))
        assertFalse(CommandPlan.launchesApp(ProjectKind.EXPO, Action.START))
    }

    @Test
    fun `preset names map to actions and back`() {
        Action.entries.forEach { assertEquals(it, Action.fromPresetName(it.presetName)) }
        assertEquals(null, Action.fromPresetName("run-windows"))
        assertEquals(null, Action.fromPresetName(""))
    }

    @Test
    fun `a device's identity is platform and id, not its label`() {
        assertEquals(a32, DeviceTarget(Platform.ANDROID, "R58RA0HDETE", ""))
        assertFalse(a32 == DeviceTarget(Platform.IOS, "R58RA0HDETE", "SM A325M (R58RA0HDETE)"))
        assertEquals("iOS: iPhone 15 (Shutdown)", DeviceTarget(Platform.IOS, iphone.id, "iPhone 15", "Shutdown").toString())
        assertEquals("iOS: iPhone 15", DeviceTarget(Platform.IOS, iphone.id, "iPhone 15", "Booted").toString())
    }
}
