package dev.gaphunter.reactnativecompanion.runner

import dev.gaphunter.reactnativecompanion.presets.TeamPresets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * Every command the plugin can build, checked against rules that hold for all of them, plus the places where two
 * sources of flags meet: the panel's own options and a team preset's `args`.
 */
class CommandPlanMatrixTest {

    private val phone = DeviceTarget(Platform.ANDROID, "192.168.1.2:39323", "SM A325M")
    private val iphone = DeviceTarget(Platform.IOS, "87654321-4321-4321-4321-210987654321", "iPhone 15 Pro")

    private val optionSets: List<RunOptions> = buildList {
        for (clear in listOf(false, true)) for (port in listOf(null, CommandPlan.DEFAULT_PORT, 8082)) for (devClient in listOf(false, true))
            for (install in listOf(false, true)) for (noBundler in listOf(false, true)) for (extra in listOf(emptyList(), listOf("--verbose", "--active-arch-only"))) {
                add(RunOptions(clear, port, devClient, install, noBundler, extra))
            }
    }

    /** Flags the plugin itself manages: a second copy of any of them means two answers to one question. */
    private val managed = setOf("--port", "--deviceId", "--device", "--udid", "--mode", "--variant", "--configuration",
        "--no-packager", "--no-bundler", "--reset-cache", "--clear", "--dev-client")

    private fun flagName(arg: String) = arg.substringBefore('=')

    @Test
    fun everyCommandFollowsTheSameRules() {
        var count = 0
        for (kind in ProjectKind.entries) for (action in Action.entries) for (device in listOf(null, phone, iphone)) for (options in optionSets) {
            val args = CommandPlan.npxArguments(kind, action, device, options)
            val what = "$kind $action ${device?.platform} $options -> $args"
            assertEquals(what, if (kind == ProjectKind.EXPO) "expo" else "react-native", args.first())
            assertTrue(what, args.none { it.isBlank() })
            val other = if (action.platform == Platform.ANDROID) iphone else phone
            if (action.platform != null) assertFalse("the other platform's device leaked: $what", other.id in args)
            if (action.platform == null) assertTrue("no device on a dev server: $what", args.none { it == phone.id || it == iphone.id })
            assertTrue(what, args.count { it == "--port" } <= 1)
            assertFalse("the default port is implied: $what", args.zipWithNext().any { (a, b) -> a == "--port" && b == CommandPlan.DEFAULT_PORT.toString() })
            val flags = args.filter { it.startsWith("-") }.map(::flagName)
            assertEquals("a flag twice: $what", flags.size, flags.toSet().size)
            assertEquals("preset args come last, in order: $what", options.extraArgs, args.takeLast(options.extraArgs.size))
            if (!CommandPlan.launchesApp(kind, action, options)) assertTrue(what, "--no-packager" !in args && "--no-bundler" !in args)
            count++
        }
        assertTrue(count > 1_000)
    }

    @Test
    fun aRunningDevServerKeepsAPortTheUserChose() {
        assertEquals(RunOptions(port = 8090, noBundler = true), CommandPlan.withRunningDevServer(RunOptions(port = 8090), 8082))
        assertEquals(RunOptions(port = 8082, noBundler = true), CommandPlan.withRunningDevServer(RunOptions(), 8082))
    }

    @Test
    fun releasesThatInstallTargetTheSelectedDevice() {
        assertEquals(listOf("react-native", "run-ios", "--mode=Release", "--udid", iphone.id),
            CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, Action.RELEASE_IOS, iphone, RunOptions(installRelease = true)))
        assertEquals(listOf("expo", "run:ios", "--configuration", "Release", "--device", iphone.id),
            CommandPlan.npxArguments(ProjectKind.EXPO, Action.RELEASE_IOS, iphone))
        assertEquals(listOf("react-native", "build-ios", "--mode=Release"),
            CommandPlan.npxArguments(ProjectKind.REACT_NATIVE_CLI, Action.RELEASE_IOS, iphone), )
    }

    /**
     * A preset's `args` can't answer a question the plugin already answers: `--port=9000` next to the port the run
     * uses, or `--deviceId` next to the selected phone, leaves the CLI with two values for one flag.
     */
    private fun presetArgs(action: String, arg: String) =
        TeamPresets.parse("""{"version": 1, "presets": [{"name": "x", "action": "$action", "args": ["$arg"]}]}""", null)[0].options.extraArgs

    private fun refused(action: String, arg: String) {
        try {
            presetArgs(action, arg)
            fail("$action accepted $arg")
        } catch (e: TeamPresets.InvalidPresets) {
            assertTrue(e.message, e.message!!.contains("presets[0].args[0]") && e.message!!.contains(arg.substringBefore('=')))
        }
    }

    @Test
    fun presetArgsCantRepeatAFlagThePluginAlwaysSets() {
        for (action in Action.entries.map { it.presetName }) {
            for (arg in listOf("--port=9000", "--port", "--deviceId=R58RA0HDETE", "--device", "--udid=x", "--no-packager", "--no-bundler",
                "--reset-cache", "--clear", "--dev-client")) {
                refused(action, arg)
            }
        }
    }

    /** On a run, `--mode=stagingDebug` picks a build variant; on a release the plugin sets the build type itself. */
    @Test
    fun buildTypeFlagsAreAllowedOnRunsAndRefusedOnReleases() {
        assertEquals(listOf("--mode=stagingDebug"), presetArgs("run-android", "--mode=stagingDebug"))
        assertEquals(listOf("--configuration=Staging"), presetArgs("run-ios", "--configuration=Staging"))
        for (action in listOf("release-android", "release-ios")) for (arg in listOf("--mode=debug", "--variant=debug", "--configuration=Debug")) {
            refused(action, arg)
        }
    }

    @Test
    fun flagsThePluginDoesntSetStayAllowed() {
        for (arg in listOf("--appId=com.acme.app", "--verbose", "-p", "--portal=x", "--devices", "--clear-all")) {
            assertEquals(arg, listOf(arg), presetArgs("run-android", arg))
        }
        assertTrue(managed.isNotEmpty())
    }

    /** An impossible port is refused where the options are built, not passed on to the CLI. */
    @Test
    fun anImpossiblePortIsRefusedWhenTheOptionsAreBuilt() {
        for (port in listOf(0, -1, 65_536, 1_000_000)) {
            try {
                RunOptions(port = port)
                fail("RunOptions accepted port $port")
            } catch (e: IllegalArgumentException) {
                assertTrue(e.message, e.message!!.contains("port"))
            }
        }
        for (port in listOf(1, 1024, 8082, 65_535)) RunOptions(port = port)
    }
}
