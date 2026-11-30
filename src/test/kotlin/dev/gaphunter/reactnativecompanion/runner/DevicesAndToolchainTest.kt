package dev.gaphunter.reactnativecompanion.runner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.nio.file.Files

class DevicesAndToolchainTest {

    // ---- adb devices -l ---------------------------------------------------------------------

    /** Copied from a real Samsung Galaxy A32 (Android 13) over USB, 2026-11-24. */
    private val realA32 = "List of devices attached\nR58RA0HDETE            device product:a32ub model:SM_A325M device:a32 transport_id:1\n\n"

    @Test
    fun `parses a real phone with its model`() {
        val d = DeviceOutputParser.parseAdbDevices(realA32).single()
        assertEquals("R58RA0HDETE", d.serial)
        assertEquals("SM_A325M", d.model)
        assertEquals("SM A325M (R58RA0HDETE)", d.displayName)
        assertTrue(d.isUsable)
        assertFalse(d.isEmulator)
    }

    @Test
    fun `daemon start lines before the header are skipped`() {
        val out = "* daemon not running; starting now at tcp:5037\n* daemon started successfully\n$realA32"
        assertEquals(listOf("R58RA0HDETE"), DeviceOutputParser.parseAdbDevices(out).map { it.serial })
    }

    @Test
    fun `every state adb prints is kept, including the two-word one`() {
        val out = """
            List of devices attached
            emulator-5554          device product:sdk_gphone64_x86_64 model:sdk_gphone64_x86_64 transport_id:2
            R58M12ABCDE            unauthorized usb:1-2 transport_id:3
            0123456789ABCDEF       offline transport_id:4
            ????????????           no permissions (missing udev rules?); see [http://developer.android.com/tools/device.html]
            192.168.1.5:37000      device product:a32ub model:SM_A325M transport_id:5
        """.trimIndent()
        val devices = DeviceOutputParser.parseAdbDevices(out)
        assertEquals(listOf("emulator-5554", "R58M12ABCDE", "0123456789ABCDEF", "192.168.1.5:37000"), devices.map { it.serial })
        assertEquals(listOf("device", "unauthorized", "offline", "device"), devices.map { it.state })
        assertTrue(devices[0].isEmulator)
        assertEquals("R58M12ABCDE", devices[1].displayName)
    }

    @Test
    fun `a serial with characters adb never prints is dropped`() {
        val out = "List of devices attached\nabc&calc device\n\"quoted\" device\nok-serial device\n"
        assertEquals(listOf("ok-serial"), DeviceOutputParser.parseAdbDevices(out).map { it.serial })
    }

    @Test
    fun `adb without -l still parses`() {
        assertEquals("R58RA0HDETE", DeviceOutputParser.parseAdbDevices("List of devices attached\nR58RA0HDETE\tdevice\n").single().serial)
    }

    @Test
    fun `unavailable simulators and a malformed udid are skipped`() {
        val out = """
            -- iOS 18.0 --
                iPhone 16 (12345678-1234-1234-1234-123456789012) (Shutdown)
            -- Unavailable: com.apple.CoreSimulator.SimRuntime.iOS-16-0 --
                iPhone 14 (22345678-1234-1234-1234-123456789012) (Shutdown) (unavailable, runtime profile not found)
            -- watchOS 11.0 --
                Apple Watch (32345678-1234-1234-1234-123456789012) (Shutdown)
                Broken (XXXXXXXX-1234-1234-1234-123456789012) (Shutdown)
        """.trimIndent()
        val sims = DeviceOutputParser.parseSimctlDevices(out)
        assertEquals(listOf("iPhone 16", "Apple Watch"), sims.map { it.name })
        assertEquals(listOf(true, false), sims.map { it.isIos })
    }

    @Test
    fun `avd list skips the emulator's log lines`() {
        val out = "INFO    | Storing crashdata in: /tmp/foo, detection is enabled for process: 123\nPixel_8_API_36\nMedium_Phone\n\n"
        assertEquals(listOf("Pixel_8_API_36", "Medium_Phone"), DeviceOutputParser.parseAvdList(out))
        assertTrue(DeviceOutputParser.parseAvdList("").isEmpty())
    }

    @Test
    fun `boot completed is exactly 1`() {
        assertTrue(DeviceOutputParser.isBootCompleted("1\r\n"))
        assertFalse(DeviceOutputParser.isBootCompleted(""))
        assertFalse(DeviceOutputParser.isBootCompleted("0"))
        assertFalse(DeviceOutputParser.isBootCompleted("11"))
    }

    // ---- executables and the SDK ------------------------------------------------------------

    @Test
    fun `windows tries every PATHEXT extension in order`() {
        val existing = setOf(File("C:\\nodejs", "npx.cmd").path)
        val found = ExecutableResolver.find("npx", "C:\\Windows;\"C:\\nodejs\"", ".COM;.EXE;.BAT;.CMD", true) { it.path in existing }
        assertEquals(File("C:\\nodejs", "npx.cmd").path, found?.path)
    }

    @Test
    fun `a name that already has an extension is used as is`() {
        val existing = setOf(File("C:\\bun", "bun.exe").path)
        assertEquals(File("C:\\bun", "bun.exe").path, ExecutableResolver.find("bun.exe", "C:\\bun", null, true) { it.path in existing }?.path)
    }

    @Test
    fun `unix looks up the bare name, and nothing matches when PATH is empty`() {
        val existing = setOf(File("/usr/local/bin", "pnpm").path)
        assertEquals(File("/usr/local/bin", "pnpm").path, ExecutableResolver.find("pnpm", "/usr/bin:/usr/local/bin", null, false) { it.path in existing }?.path)
        assertNull(ExecutableResolver.find("pnpm", "", null, false) { true })
        assertNull(ExecutableResolver.find("pnpm", null, null, false) { true })
    }

    @Test
    fun `a path or a blank name is never looked up`() {
        assertNull(ExecutableResolver.find("../npx", "/usr/bin", null, false) { true })
        assertNull(ExecutableResolver.find("bin\\npx", "C:\\x", null, true) { true })
        assertNull(ExecutableResolver.find(" ", "/usr/bin", null, false) { true })
    }

    @Test
    fun `the SDK is found in the same order Android's tools use`() {
        val env = mapOf("ANDROID_HOME" to "/sdk/home", "ANDROID_SDK_ROOT" to "/sdk/root", "LOCALAPPDATA" to "C:\\Users\\me\\AppData\\Local")
        val c = AndroidSdkLocator.candidates(env, null, "Windows 10", "C:\\Users\\me")
        assertEquals(listOf(File("/sdk/home"), File("/sdk/root"), File("C:\\Users\\me\\AppData\\Local", "Android/Sdk")), c)
        assertEquals(listOf(File("/Users/me", "Library/Android/sdk")), AndroidSdkLocator.candidates(emptyMap(), null, "Mac OS X", "/Users/me"))
        assertEquals(listOf(File("/home/me", "Android/Sdk")), AndroidSdkLocator.candidates(emptyMap(), null, "Linux", "/home/me"))
        assertEquals(File("/sdk/root"), AndroidSdkLocator.find(env, null, "Linux", "/home/me") { it == File("/sdk/root") })
        assertNull(AndroidSdkLocator.find(mapOf("ANDROID_HOME" to " "), null, "Linux", "") { false })
    }

    @Test
    fun `local properties is read with its escaping`() {
        val app = Files.createTempDirectory("rnc-sdk").toFile()
        try {
            File(app, "android").mkdirs()
            File(app, "android/local.properties").writeText("## written by Android Studio\nsdk.dir=C\\:\\\\Users\\\\me\\\\AppData\\\\Local\\\\Android\\\\Sdk\n")
            assertEquals(File("C:\\Users\\me\\AppData\\Local\\Android\\Sdk"), AndroidSdkLocator.sdkDirFromLocalProperties(File(app, "android/local.properties")))
            assertEquals(File("C:\\Users\\me\\AppData\\Local\\Android\\Sdk"), AndroidSdkLocator.candidates(emptyMap(), app, "Windows 10", "").first())
            assertNull(AndroidSdkLocator.sdkDirFromLocalProperties(File(app, "missing.properties")))
            File(app, "android/local.properties").writeText("ndk.dir=/x\n")
            assertNull(AndroidSdkLocator.sdkDirFromLocalProperties(File(app, "android/local.properties")))
        } finally {
            app.deleteRecursively()
        }
    }

    @Test
    fun `ANDROID_HOME is passed only when neither variable is set and the SDK was found`() {
        val sdk = File("C:/Users/me/AppData/Local/Android/Sdk")
        assertEquals(mapOf("ANDROID_HOME" to sdk.path), AndroidSdkLocator.environmentFor(emptyMap(), sdk))
        assertEquals(mapOf("ANDROID_HOME" to sdk.path), AndroidSdkLocator.environmentFor(mapOf("ANDROID_HOME" to " "), sdk))
        assertTrue(AndroidSdkLocator.environmentFor(mapOf("ANDROID_HOME" to "/sdk"), sdk).isEmpty())
        assertTrue(AndroidSdkLocator.environmentFor(mapOf("ANDROID_SDK_ROOT" to "/sdk"), sdk).isEmpty())
        assertTrue(AndroidSdkLocator.environmentFor(emptyMap(), null).isEmpty())
    }

    // ---- ports ------------------------------------------------------------------------------

    @Test
    fun `a port held by a server is busy, and free once it closes`() {
        val server = ServerSocket()
        server.bind(InetSocketAddress(0))
        val port = server.localPort
        try {
            assertFalse(PortProbe.isFree(port))
        } finally {
            server.close()
        }
        assertTrue(PortProbe.isFree(port))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `port zero is refused`() {
        PortProbe.isFree(0)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `a port above 65535 is refused`() {
        PortProbe.isFree(65536)
    }

    @Test
    fun `next free port skips busy ones and has an upper bound`() {
        assertEquals(8083, PortProbe.nextFree(8081) { it != 8082 })
        assertNull(PortProbe.nextFree(8081) { false })
        assertEquals(8100, PortProbe.nextFree(8099) { true })
        assertNull(PortProbe.nextFree(65535) { true })
    }

    // ---- launch checks ----------------------------------------------------------------------

    private val a32 = DeviceTarget(Platform.ANDROID, "R58RA0HDETE", "SM A325M")
    private val iphone = DeviceTarget(Platform.IOS, "87654321-4321-4321-4321-210987654321", "iPhone 15")

    @Test
    fun `wrong platform is reported before anything else`() {
        val check = LaunchCheck.evaluate(Action.RUN_ANDROID, iphone, listOf(a32, iphone), true)
        assertTrue(check is LaunchCheck.WrongPlatform)
        assertTrue((check as LaunchCheck.WrongPlatform).message.contains("iPhone 15 is an iOS device"))
        assertTrue("even when the device list couldn't be read", LaunchCheck.evaluate(Action.RUN_IOS, a32, null, true) is LaunchCheck.WrongPlatform)
    }

    @Test
    fun `a device that went away is reported`() {
        assertTrue(LaunchCheck.evaluate(Action.RUN_ANDROID, a32, emptyList(), true) is LaunchCheck.Disconnected)
        assertTrue(LaunchCheck.evaluate(Action.RUN_ANDROID, a32, listOf(iphone), true) is LaunchCheck.Disconnected)
    }

    @Test
    fun `no device of the platform is reported only without a selection`() {
        assertTrue(LaunchCheck.evaluate(Action.RUN_ANDROID, null, listOf(iphone), true) is LaunchCheck.NoDevice)
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.RUN_ANDROID, null, listOf(a32), true))
    }

    @Test
    fun `nothing is claimed when devices can't be read or aren't needed`() {
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.RUN_ANDROID, a32, null, true))
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.START, iphone, emptyList(), false))
        assertEquals("a build-only release doesn't need a device", LaunchCheck.Ok, LaunchCheck.evaluate(Action.RELEASE_ANDROID, iphone, emptyList(), false))
        assertEquals(LaunchCheck.Ok, LaunchCheck.evaluate(Action.RUN_ANDROID, a32, listOf(DeviceTarget(Platform.ANDROID, "R58RA0HDETE", "other label")), true))
    }
}
