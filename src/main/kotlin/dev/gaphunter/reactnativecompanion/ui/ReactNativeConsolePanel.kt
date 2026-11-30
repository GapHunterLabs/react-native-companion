package dev.gaphunter.reactnativecompanion.ui

import com.intellij.execution.ExecutionException
import dev.gaphunter.reactnativecompanion.BuildInfo
import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationInfo
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.fileChooser.FileChooserFactory
import com.intellij.openapi.fileChooser.FileSaverDescriptor
import com.intellij.openapi.project.Project
import com.intellij.openapi.ui.Messages
import com.intellij.openapi.ui.popup.JBPopupFactory
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.SystemInfo
import com.intellij.openapi.wm.ToolWindowManager
import com.intellij.ui.JBColor
import com.intellij.ui.components.JBTabbedPane
import com.intellij.util.ui.JBUI
import dev.gaphunter.reactnativecompanion.licensing.ProGate
import dev.gaphunter.reactnativecompanion.logs.SecretMasker
import dev.gaphunter.reactnativecompanion.logs.SessionExport
import dev.gaphunter.reactnativecompanion.logs.SessionSummary
import dev.gaphunter.reactnativecompanion.presets.Preset
import dev.gaphunter.reactnativecompanion.presets.TeamPresets
import dev.gaphunter.reactnativecompanion.review.ReviewPrompt
import dev.gaphunter.reactnativecompanion.runner.Action
import dev.gaphunter.reactnativecompanion.runner.AppDirectoryDiscovery
import dev.gaphunter.reactnativecompanion.runner.CommandPlan
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.DeviceOutputParser
import dev.gaphunter.reactnativecompanion.runner.DeviceTarget
import dev.gaphunter.reactnativecompanion.runner.Doctor
import dev.gaphunter.reactnativecompanion.runner.EmulatorBoot
import dev.gaphunter.reactnativecompanion.runner.EnvProfileDiscovery
import dev.gaphunter.reactnativecompanion.runner.LaunchCheck
import dev.gaphunter.reactnativecompanion.runner.PackageManager
import dev.gaphunter.reactnativecompanion.runner.Platform
import dev.gaphunter.reactnativecompanion.runner.PortProbe
import dev.gaphunter.reactnativecompanion.runner.ProjectKind
import dev.gaphunter.reactnativecompanion.runner.ReactNativeCommandRunner
import dev.gaphunter.reactnativecompanion.runner.RunOptions
import java.awt.BorderLayout
import java.awt.FlowLayout
import java.io.File
import java.time.Duration
import java.time.Instant
import javax.swing.BoxLayout
import javax.swing.DefaultComboBoxModel
import javax.swing.JButton
import javax.swing.JCheckBox
import javax.swing.JComboBox
import javax.swing.JLabel
import javax.swing.JPanel
import javax.swing.SwingConstants

private const val NO_ENV_PROFILE = "(none)"
private const val NO_PRESET = "(no presets)"
private const val KEY = "dev.gaphunter.reactnativecompanion.selection."
private const val FIELD_GAP = 12

/**
 * Deliberately plain buttons + combo boxes, not a custom-drawn UI -- this
 * plugin exists to fix the incumbent's reliability complaints, not to
 * out-design it. Anything that reads the disk or runs a command (`adb`,
 * `simctl`, `node --version`) runs off the UI thread; nothing here ever
 * blocks it.
 *
 * Every run goes through [CommandPlan] and [ReactNativeCommandRunner.plan],
 * so the same buttons drive a React Native CLI or an Expo project, with the
 * project's package manager, in the app's own folder, on the device picked
 * in the combo. Each run gets its own tab ([ProcessSession]).
 */
class ReactNativeConsolePanel(private val project: Project) : JPanel(BorderLayout()), Disposable {

    private val root: File? = project.basePath?.let { File(it) }
    private val properties = PropertiesComponent.getInstance(project)

    private val kindLabel = JLabel()
    private val appModel = DefaultComboBoxModel<String>()
    private val appCombo = JComboBox(appModel)
    private val appLabel = fieldLabel("App:")
    private val deviceModel = DefaultComboBoxModel<DeviceTarget>()
    private val deviceCombo = JComboBox(deviceModel)
    private val envModel = DefaultComboBoxModel<String>()
    private val envCombo = JComboBox(envModel)
    private val clearCache = JCheckBox("Clear cache")
    private val statusLabel = JLabel()

    private val proLabel = JLabel("Pro:")
    private val multiButton = JButton()
    private val emulatorButton = JButton()
    private val presetModel = DefaultComboBoxModel<Any>()
    private val presetCombo = JComboBox(presetModel)
    private val presetButton = JButton()

    private val tabs = JBTabbedPane()
    private val emptyLabel = JLabel("Run a command to see its output here.", SwingConstants.CENTER)
    private val center = JPanel(BorderLayout())
    private val sessions = mutableListOf<ProcessSession>()

    private class DevServerSession(val session: ProcessSession, val port: Int) {
        fun restart() = session.restart()
    }

    private val devServers = mutableListOf<DevServerSession>()

    @Volatile private var kind = ProjectKind.REACT_NATIVE_CLI
    @Volatile private var packageManager = PackageManager.NPM
    @Volatile private var presets: List<Preset> = emptyList()
    private var updating = false
    @Volatile private var disposed = false

    init {
        border = JBUI.Borders.empty(4, 8)

        val row1 = row()
        row1.add(kindLabel)
        row1.add(appLabel)
        row1.add(appCombo)
        row1.add(fieldLabel("Device:"))
        row1.add(deviceCombo)
        row1.add(button("Refresh", "Re-read apps, devices, .env files and the team presets file") { refresh() })
        row1.add(button("Check Environment", "Check Node.js, the package manager, the Android SDK, Java, devices and the dev server port") { checkEnvironment() })

        val row2 = row()
        row2.add(button("Run Android", null) { run(Action.RUN_ANDROID) })
        row2.add(button("Run iOS", null) { run(Action.RUN_IOS) })
        row2.add(button("Start Dev Server", null) { run(Action.START) })
        clearCache.toolTipText = "Start the dev server with a clean bundler cache (--reset-cache / --clear)"
        row2.add(clearCache)
        row2.add(fieldLabel("Environment:"))
        row2.add(envCombo)

        val row3 = row()
        row3.add(button("Build Android Release", null) { run(Action.RELEASE_ANDROID) })
        row3.add(button("Build iOS Release", null) { run(Action.RELEASE_IOS) })

        val row4 = row()
        row4.add(proLabel)
        multiButton.toolTipText = "Install and open the app on several devices, one after another, against one dev server"
        multiButton.addActionListener { runOnSeveralDevices() }
        emulatorButton.toolTipText = "Start an Android emulator (AVD) and wait until it has booted"
        emulatorButton.addActionListener { startEmulator() }
        presetButton.addActionListener { runPreset() }
        presetCombo.toolTipText = "Team presets from ${TeamPresets.FILE_NAME} at the project root"
        row4.add(multiButton)
        row4.add(emulatorButton)
        row4.add(fieldLabel("Preset:"))
        row4.add(presetCombo)
        row4.add(presetButton)

        val rows = JPanel()
        rows.layout = BoxLayout(rows, BoxLayout.Y_AXIS)
        listOf(row1, row2, row3, row4).forEach { rows.add(it) }
        statusLabel.border = JBUI.Borders.empty(2, 6)
        rows.add(statusLabel)

        center.add(emptyLabel, BorderLayout.CENTER)
        add(rows, BorderLayout.NORTH)
        add(center, BorderLayout.CENTER)

        appCombo.addActionListener {
            if (updating) return@addActionListener
            (appCombo.selectedItem as? String)?.let { properties.setValue(KEY + "app", it) }
            refresh()
        }
        deviceCombo.addActionListener {
            if (updating) return@addActionListener
            (deviceCombo.selectedItem as? DeviceTarget)?.let { properties.setValue(KEY + "device", "${it.platform}:${it.id}") }
        }
        envCombo.addActionListener {
            if (updating) return@addActionListener
            (envCombo.selectedItem as? String)?.let { properties.setValue(KEY + "env", it) }
        }
        clearCache.isSelected = properties.getBoolean(KEY + "clearCache")
        clearCache.addActionListener { properties.setValue(KEY + "clearCache", clearCache.isSelected) }

        refreshProLabels()
        refresh()
    }

    // ---- state read from disk and devices -------------------------------------------------------

    private data class Snapshot(
        val apps: List<String>,
        val app: String,
        val kind: ProjectKind,
        val packageManager: PackageManager,
        val envs: List<String>,
        val presets: List<Preset>,
        val presetError: String?,
        val devices: Probe.Devices,
    )

    private fun refresh() {
        val base = root ?: return
        val wanted = (appCombo.selectedItem as? String) ?: properties.getValue(KEY + "app")
        refreshProLabels()
        ApplicationManager.getApplication().executeOnPooledThread {
            val apps = AppDirectoryDiscovery.discover(base).ifEmpty { listOf(".") }
            val app = wanted?.takeIf { it in apps } ?: apps.first()
            val appDir = AppDirectoryDiscovery.resolve(base, app) ?: base
            val packageJson = File(appDir, "package.json").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
            var presetError: String? = null
            val loaded = try {
                TeamPresets.load(base)
            } catch (e: TeamPresets.InvalidPresets) {
                presetError = e.message
                emptyList()
            } catch (e: Exception) {
                presetError = "${TeamPresets.FILE_NAME} couldn't be read"
                emptyList()
            }
            val snapshot = Snapshot(
                apps = apps,
                app = app,
                kind = ProjectKind.detect(packageJson),
                packageManager = PackageManager.detect(appDir, base),
                envs = EnvProfileDiscovery.discover(appDir.path),
                presets = loaded,
                presetError = presetError,
                devices = Probe.devices(appDir),
            )
            ApplicationManager.getApplication().invokeLater({ if (!disposed) apply(snapshot) }, project.disposed)
        }
    }

    private fun apply(s: Snapshot) {
        updating = true
        try {
            kind = s.kind
            packageManager = s.packageManager
            presets = s.presets
            kindLabel.text = "Project: ${s.kind.displayName} · ${s.packageManager.displayName}"

            appModel.removeAllElements()
            s.apps.forEach { appModel.addElement(it) }
            appCombo.selectedItem = s.app
            val several = s.apps.size > 1
            appCombo.isVisible = several
            appLabel.isVisible = several

            val previous = deviceCombo.selectedItem as? DeviceTarget ?: rememberedDevice()
            deviceModel.removeAllElements()
            s.devices.targets.orEmpty().forEach { deviceModel.addElement(it) }
            val restored = s.devices.targets.orEmpty().firstOrNull { it == previous }
            if (restored != null) deviceCombo.selectedItem = restored

            val envApplies = CommandPlan.usesEnvFile(s.kind)
            val previousEnv = envCombo.selectedItem as? String ?: properties.getValue(KEY + "env")
            envModel.removeAllElements()
            envModel.addElement(NO_ENV_PROFILE)
            s.envs.forEach { envModel.addElement(it) }
            envCombo.selectedItem = previousEnv?.takeIf { envModel.getIndexOf(it) >= 0 } ?: NO_ENV_PROFILE
            envCombo.isEnabled = envApplies
            envCombo.toolTipText = if (envApplies) {
                "Sets ENVFILE for react-native-config"
            } else {
                "Expo loads .env files itself (EXPO_PUBLIC_* variables); no ENVFILE needed"
            }

            presetModel.removeAllElements()
            if (s.presets.isEmpty()) presetModel.addElement(NO_PRESET) else s.presets.forEach { presetModel.addElement(PresetItem(it)) }
            presetCombo.isEnabled = s.presets.isNotEmpty()

            statusLabel.foreground = if (s.presetError != null) JBColor.RED else JBColor.GRAY
            statusLabel.text = status(s)
        } finally {
            updating = false
        }
    }

    private fun status(s: Snapshot): String {
        val parts = mutableListOf<String>()
        s.presetError?.let { parts += "Team presets: $it" }
        val d = s.devices
        if (d.targets == null) parts += "adb not found: Android devices aren't listed. Use Check Environment."
        if (d.unauthorized > 0) parts += "${d.unauthorized} Android device(s) unauthorized: accept the \"Allow USB debugging?\" prompt on the phone, then Refresh."
        if (d.offline > 0) parts += "${d.offline} Android device(s) offline: reconnect the cable, then Refresh."
        if (!SystemInfo.isMac) parts += "iOS needs macOS with Xcode."
        return parts.joinToString("  ")
    }

    private fun rememberedDevice(): DeviceTarget? {
        val raw = properties.getValue(KEY + "device") ?: return null
        val platform = Platform.entries.firstOrNull { raw.startsWith(it.name + ":") } ?: return null
        return DeviceTarget(platform, raw.removePrefix(platform.name + ":"), "")
    }

    private fun appDirectory(app: String? = appCombo.selectedItem as? String): File? {
        val base = root ?: return null
        return AppDirectoryDiscovery.resolve(base, app ?: ".")
    }

    private fun refreshProLabels() {
        multiButton.text = ProGate.label("Run on Several Devices…")
        emulatorButton.text = ProGate.label("Start Emulator…")
        presetButton.text = ProGate.label("Run Preset")
        sessions.forEach { it.filterBar.refreshLabel() }
    }

    // ---- free: run, dev server, releases ------------------------------------------------------

    private fun run(action: Action) {
        val appDir = appDirectory() ?: return
        val env = (envCombo.selectedItem as? String)?.takeIf { CommandPlan.usesEnvFile(kind) && it != NO_ENV_PROFILE }
        val options = RunOptions(clearCache = action == Action.START && clearCache.isSelected)
        launch(action, appDir, deviceCombo.selectedItem as? DeviceTarget, env, options, title = null)
    }

    /**
     * Checks before a run, off the UI thread (re-reads the connected devices,
     * probes the port), then asks on the UI thread when something's off, then
     * starts the session.
     */
    private fun launch(
        action: Action,
        appDir: File,
        selected: DeviceTarget?,
        env: String?,
        requested: RunOptions,
        title: String?,
        kindOverride: ProjectKind? = null,
        managerOverride: PackageManager? = null,
    ) {
        val currentKind = kindOverride ?: kind
        val pm = managerOverride ?: packageManager
        val runningServer = runningDevServer()
        if (action == Action.START && runningServer != null) {
            val answer = Messages.showYesNoDialog(
                project, "A dev server started from this tool window is still running. Restart it?", "Start Dev Server", "Restart", "Cancel", null,
            )
            if (answer == Messages.YES) {
                select(runningServer)
                runningServer.restart()
            }
            return
        }
        val options = if (action != Action.START && runningServer != null) {
            CommandPlan.withRunningDevServer(requested, runningServer.port)
        } else {
            requested
        }
        val launchesApp = CommandPlan.launchesApp(currentKind, action, options)
        ApplicationManager.getApplication().executeOnPooledThread {
            val connected = if (launchesApp) Probe.devices(appDir).targets else null
            val check = LaunchCheck.evaluate(action, selected, connected, launchesApp)
            val port = options.port ?: CommandPlan.DEFAULT_PORT
            val portBusy = action == Action.START && !PortProbe.isFree(port)
            val nextPort = if (portBusy) PortProbe.nextFree(port) else null
            val environment = Probe.commandEnvironment(appDir)
            ApplicationManager.getApplication().invokeLater({
                if (disposed) return@invokeLater
                var device = selected
                var opts = options
                when (check) {
                    is LaunchCheck.WrongPlatform -> if (!confirm(check.message, "Run on Default Device")) return@invokeLater else device = null
                    is LaunchCheck.Disconnected -> if (!confirm(check.message, "Run on Default Device")) return@invokeLater else device = null
                    is LaunchCheck.NoDevice -> if (!confirm(check.message, "Run Anyway")) return@invokeLater
                    LaunchCheck.Ok -> {}
                }
                if (portBusy) {
                    val choices = listOfNotNull(nextPort?.let { "Use Port $it" }, "Start Anyway", "Cancel").toTypedArray()
                    val picked = Messages.showDialog(
                        project,
                        "Port $port is already in use, probably by a dev server that is still running outside this tool window.",
                        "Start Dev Server", choices, 0, Messages.getWarningIcon(),
                    )
                    when (choices.getOrNull(picked)) {
                        null, "Cancel" -> return@invokeLater
                        "Start Anyway" -> {}
                        else -> opts = opts.copy(port = nextPort)
                    }
                }
                val tool = CommandPlan.npxArguments(currentKind, action, device, opts)
                val name = title ?: (action.label + (device?.takeIf { it.platform == action.platform }?.let { " · ${it.name}" } ?: ""))
                startSession(
                    name, pm, appDir, env, listOf(tool to device?.name), environment,
                    port = if (action == Action.START) (opts.port ?: CommandPlan.DEFAULT_PORT) else null,
                    isDevServer = action == Action.START,
                )
            }, project.disposed)
        }
    }

    private fun confirm(message: String, ok: String): Boolean =
        Messages.showOkCancelDialog(project, message, "React Native", ok, "Cancel", Messages.getWarningIcon()) == Messages.OK

    /** The dev server this tool window started, if it's still running: run commands use its port. */
    private fun runningDevServer(): DevServerSession? = devServers.firstOrNull { it.session.isRunning }

    private fun select(server: DevServerSession) {
        tabs.indexOfComponent(server.session).takeIf { it >= 0 }?.let { tabs.selectedIndex = it }
    }

    /**
     * Plans every step (fails fast, before anything starts, if the package
     * manager isn't on PATH) and opens a tab for it.
     */
    private fun startSession(
        title: String,
        pm: PackageManager,
        appDir: File,
        env: String?,
        steps: List<Pair<List<String>, String?>>,
        environment: Map<String, String>,
        port: Int? = null,
        isDevServer: Boolean = false,
    ): ProcessSession? {
        val planned = try {
            steps.map { (tool, target) -> SessionStep(ReactNativeCommandRunner.plan(pm, tool, appDir, env, environment), target) }
        } catch (e: ExecutionException) {
            val failed = addSession(title, emptyList(), appDir)
            failed.error("Couldn't start: ${e.message}\n")
            notify("$title couldn't start", e.message ?: "", NotificationType.ERROR)
            return null
        }
        val session = addSession(title, planned, appDir)
        if (isDevServer && port != null) devServers += DevServerSession(session, port)
        ApplicationManager.getApplication().executeOnPooledThread { session.start() }
        ReviewPrompt.recordHit(project)
        return session
    }

    private fun addSession(title: String, steps: List<SessionStep>, appDir: File, spec: CommandSpec? = null): ProcessSession {
        trimTabs()
        val session = ProcessSession(
            project = project,
            title = title,
            steps = if (spec != null) listOf(SessionStep(spec, null)) else steps,
            baseDirectories = { listOfNotNull(appDir, root) },
            onStateChanged = { updateTab(it) },
            onFinished = { finished(it) },
            onClose = { close(it) },
            onExport = { export(it, appDir) },
        )
        Disposer.register(this, session)
        sessions += session
        if (tabs.tabCount == 0) {
            center.remove(emptyLabel)
            center.add(tabs, BorderLayout.CENTER)
        }
        tabs.addTab(tabTitle(session), session)
        tabs.selectedComponent = session
        center.revalidate()
        center.repaint()
        return session
    }

    private fun tabTitle(s: ProcessSession): String {
        val mark = when (s.state) {
            ProcessSession.State.NOT_STARTED -> "○"
            ProcessSession.State.RUNNING -> "▶"
            ProcessSession.State.FINISHED -> "✓"
            ProcessSession.State.FAILED -> "✗"
            ProcessSession.State.STOPPED -> "■"
        }
        return "$mark ${s.title}"
    }

    private fun updateTab(s: ProcessSession) {
        val i = tabs.indexOfComponent(s)
        if (i >= 0) tabs.setTitleAt(i, tabTitle(s))
    }

    /** Keeps at most [MAX_TABS]: the oldest tab that isn't running is closed first. */
    private fun trimTabs() {
        while (sessions.size >= MAX_TABS) {
            val oldest = sessions.firstOrNull { !it.isRunning } ?: return
            close(oldest)
        }
    }

    private fun close(s: ProcessSession) {
        sessions.remove(s)
        devServers.removeIf { it.session === s }
        tabs.remove(s)
        Disposer.dispose(s) // stops the process tree if it's still running
        if (tabs.tabCount == 0) {
            center.remove(tabs)
            center.add(emptyLabel, BorderLayout.CENTER)
            center.revalidate()
            center.repaint()
        }
    }

    /** A long run that ends while the user looks elsewhere gets a notification; a failure always does then. */
    private fun finished(s: ProcessSession) {
        val start = s.startedAt ?: return
        val end = s.endedAt ?: return
        val took = Duration.between(start, end)
        ApplicationManager.getApplication().invokeLater({
            if (disposed) return@invokeLater
            val toolWindow = ToolWindowManager.getInstance(project).getToolWindow(TOOL_WINDOW_ID)
            val lookingAway = toolWindow?.isVisible != true || !ApplicationManager.getApplication().isActive ||
                tabs.selectedComponent !== s
            val failed = s.state == ProcessSession.State.FAILED
            if (!lookingAway || s.state == ProcessSession.State.STOPPED) return@invokeLater
            if (!failed && took.seconds < NOTIFY_AFTER_SECONDS) return@invokeLater
            val text = if (failed) "failed (exit code ${s.exitCode}) after ${SessionExport.formatDuration(took)}"
            else "finished in ${SessionExport.formatDuration(took)}"
            notify("${s.title} $text", "", if (failed) NotificationType.ERROR else NotificationType.INFORMATION)
        }, project.disposed)
    }

    private fun notify(title: String, content: String, type: NotificationType) {
        NotificationGroupManager.getInstance().getNotificationGroup("React Native Companion")
            .createNotification(title, content, type).notify(project)
    }

    // ---- free: environment check -------------------------------------------------------------

    private fun checkEnvironment() {
        val base = root ?: return
        val appDir = appDirectory() ?: base
        val pm = packageManager
        val session = addSession("Environment Check", emptyList(), appDir)
        session.system("Checking the environment for ${appDir.path} …\n")
        ApplicationManager.getApplication().executeOnPooledThread {
            val checks = Doctor.evaluate(Probe.facts(appDir, base, pm, CommandPlan.DEFAULT_PORT))
            checks.forEach { c ->
                val line = "[${c.status.mark}] ${c.label}: ${c.detail}\n" + (c.fix?.let { "       $it\n" } ?: "")
                if (c.status == Doctor.Status.ERROR) session.error(line) else session.system(line)
            }
            val worst = checks.maxOf { it.status.ordinal }
            session.system(if (worst >= Doctor.Status.WARNING.ordinal) "\nFix the items marked WARN or FAIL, then press Refresh.\n" else "\nEverything needed was found.\n")
        }
    }

    // ---- Pro ---------------------------------------------------------------------------------

    private fun runOnSeveralDevices() {
        refreshProLabels()
        if (!ProGate.allow("Run on several devices")) return
        val appDir = appDirectory() ?: return
        val currentKind = kind
        val pm = packageManager
        val env = (envCombo.selectedItem as? String)?.takeIf { CommandPlan.usesEnvFile(currentKind) && it != NO_ENV_PROFILE }
        val server = runningDevServer()
        val port = server?.port ?: CommandPlan.DEFAULT_PORT
        ApplicationManager.getApplication().executeOnPooledThread {
            val devices = Probe.devices(appDir).targets.orEmpty()
            val portFree = server == null && PortProbe.isFree(port)
            val environment = Probe.commandEnvironment(appDir)
            ApplicationManager.getApplication().invokeLater({
                if (disposed) return@invokeLater
                if (devices.size < 2) {
                    Messages.showInfoMessage(project, "Connect at least two devices (phones, emulators or simulators), then press Refresh.", "Run on Several Devices")
                    return@invokeLater
                }
                val dialog = DeviceChooserDialog(project, devices)
                if (!dialog.showAndGet()) return@invokeLater
                val chosen = dialog.chosen()
                if (chosen.isEmpty()) return@invokeLater
                // One dev server for all of them: each run skips starting its own (--no-bundler / --no-packager).
                // A port already taken outside the tool window is taken to be the user's own dev server.
                if (portFree) {
                    val tool = CommandPlan.npxArguments(currentKind, Action.START, null, RunOptions())
                    startSession(Action.START.label, pm, appDir, env, listOf(tool to null), environment, port = port, isDevServer = true)
                }
                val steps = chosen.map { d ->
                    val action = if (d.platform == Platform.ANDROID) Action.RUN_ANDROID else Action.RUN_IOS
                    CommandPlan.npxArguments(currentKind, action, d, RunOptions(port = port, noBundler = true)) to d.name
                }
                startSession("Run on ${chosen.size} Devices", pm, appDir, env, steps, environment)
            }, project.disposed)
        }
    }

    private fun startEmulator() {
        refreshProLabels()
        if (!ProGate.allow("Starting an emulator")) return
        val appDir = appDirectory() ?: root ?: return
        ApplicationManager.getApplication().executeOnPooledThread {
            val emulator = Probe.emulator(appDir)
            val avds = emulator?.let { Probe.run(it, "-list-avds") }?.let { DeviceOutputParser.parseAvdList(it.stdout) }
            ApplicationManager.getApplication().invokeLater({
                if (disposed) return@invokeLater
                when {
                    emulator == null -> Messages.showWarningDialog(
                        project,
                        "The Android emulator isn't installed. Install it with Android Studio's SDK Manager, or run `sdkmanager \"emulator\"`.",
                        "Start Emulator",
                    )
                    avds.isNullOrEmpty() -> Messages.showWarningDialog(
                        project,
                        "There are no virtual devices (AVDs). Create one in Android Studio's Device Manager, or with `avdmanager create avd`.",
                        "Start Emulator",
                    )
                    else -> JBPopupFactory.getInstance().createPopupChooserBuilder(avds)
                        .setTitle("Start Emulator")
                        .setItemChosenCallback { avd -> bootEmulator(emulator, avd, appDir) }
                        .createPopup()
                        .showInCenterOf(emulatorButton)
                }
            }, project.disposed)
        }
    }

    private fun bootEmulator(emulator: String, avd: String, appDir: File) {
        if (!ProGate.allow("Starting an emulator")) return
        val spec = CommandSpec(emulator, listOf("-avd", avd), File(emulator).parentFile ?: appDir)
        val session = addSession("Emulator · $avd", emptyList(), appDir, spec)
        ApplicationManager.getApplication().executeOnPooledThread {
            val adb = Probe.adb(appDir)
            val before = adb?.let { Probe.run(it, "devices", "-l") }?.let { DeviceOutputParser.parseAdbDevices(it.stdout).map { d -> d.serial }.toSet() }.orEmpty()
            session.start()
            if (adb == null) {
                session.error("adb not found: can't tell when the emulator has booted.\n")
                return@executeOnPooledThread
            }
            session.system("Waiting for Android to finish booting …\n")
            val result = EmulatorBoot.waitForBoot(
                before = before,
                runAdb = { args -> Probe.run(adb, *args.toTypedArray(), timeoutMs = 10_000)?.takeIf { it.exitCode == 0 }?.stdout },
                emulatorAlive = { session.isRunning },
            )
            when (result) {
                is EmulatorBoot.Result.Booted -> {
                    session.system("Booted as ${result.serial}.\n")
                    ApplicationManager.getApplication().invokeLater({
                        if (!disposed) {
                            properties.setValue(KEY + "device", "${Platform.ANDROID}:${result.serial}")
                            deviceCombo.selectedItem = null
                            refresh()
                        }
                    }, project.disposed)
                    notify("Emulator $avd is ready", result.serial, NotificationType.INFORMATION)
                }
                EmulatorBoot.Result.EmulatorExited -> session.error("The emulator exited before it finished booting. Its output above says why.\n")
                EmulatorBoot.Result.TimedOut -> session.error("The emulator didn't finish booting in ${EmulatorBoot.DEFAULT_TIMEOUT_MS / 60_000} minutes.\n")
            }
        }
    }

    private class PresetItem(val preset: Preset) {
        override fun toString(): String = preset.name
    }

    private fun runPreset() {
        refreshProLabels()
        if (!ProGate.allow("Team presets")) return
        val base = root ?: return
        val preset = (presetCombo.selectedItem as? PresetItem)?.preset
        if (preset == null) {
            Messages.showInfoMessage(
                project,
                "Add ${TeamPresets.FILE_NAME} at the project root to share runs with your team. The README shows the format.",
                "Team Presets",
            )
            return
        }
        val appDir = AppDirectoryDiscovery.resolve(base, preset.app)
        if (appDir == null) {
            Messages.showErrorDialog(project, "Preset \"${preset.name}\": folder \"${preset.app}\" doesn't exist in the project.", "Team Presets")
            return
        }
        if (preset.env != null && !File(appDir, preset.env).isFile) {
            Messages.showErrorDialog(project, "Preset \"${preset.name}\": ${preset.env} doesn't exist in ${preset.app}.", "Team Presets")
            return
        }
        val device = deviceCombo.selectedItem as? DeviceTarget
        ApplicationManager.getApplication().executeOnPooledThread {
            val presetKind = ProjectKind.detect(File(appDir, "package.json").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() })
            val env = preset.env?.takeIf { CommandPlan.usesEnvFile(presetKind) }
            val presetManager = PackageManager.detect(appDir, base)
            ApplicationManager.getApplication().invokeLater({
                if (!disposed) launch(preset.action, appDir, device, env, preset.options, preset.name, presetKind, presetManager)
            }, project.disposed)
        }
    }

    private fun export(s: ProcessSession, appDir: File) {
        if (!ProGate.allow("Exporting a session log")) return
        val spec = s.currentSpec
        val descriptor = FileSaverDescriptor("Export Session Log", "Markdown (.md) or JSON (.json); secrets are masked", "md", "json")
        val name = s.title.replace(Regex("[^A-Za-z0-9._-]+"), "-").trim('-').ifEmpty { "session" } + ".md"
        val target = FileChooserFactory.getInstance().createSaveFileDialog(descriptor, project).save(appDir.toPath(), name)?.file ?: return
        val format = if (target.name.endsWith(".json", ignoreCase = true)) SessionExport.Format.JSON else SessionExport.Format.MARKDOWN
        val env = spec?.envFile
        val summary = SessionSummary(
            title = s.title,
            command = spec?.displayLine ?: "(no command)",
            appDirectory = root?.let { r -> appDir.relativeToOrNull(r)?.path?.ifEmpty { "." } } ?: appDir.name,
            packageManager = packageManager.displayName,
            toolchain = kind.displayName,
            device = s.currentTarget,
            envFile = env,
            startedAt = s.startedAt ?: Instant.now(),
            endedAt = s.endedAt,
            exitCode = s.exitCode,
            pluginVersion = BuildInfo.version,
            ideVersion = ApplicationInfo.getInstance().fullApplicationName,
            os = "${System.getProperty("os.name")} ${System.getProperty("os.version")}",
        )
        ApplicationManager.getApplication().executeOnPooledThread {
            val masker = SecretMasker(SecretMasker.secretsFromEnvFile(appDir, env))
            val text = SessionExport.render(format, summary, s.buffer.snapshot(), s.buffer.dropped, masker)
            try {
                target.writeText(text)
                notify("Session log exported", target.path, NotificationType.INFORMATION)
            } catch (e: Exception) {
                notify("The session log couldn't be saved", e.message ?: target.path, NotificationType.ERROR)
            }
        }
    }

    // ---- helpers -----------------------------------------------------------------------------

    private fun row(): JPanel = JPanel(FlowLayout(FlowLayout.LEFT, 4, 2))

    /** A label that names the field after it, set apart from the control before it so the row doesn't read as one phrase. */
    private fun fieldLabel(text: String): JLabel = JLabel(text).apply { border = JBUI.Borders.emptyLeft(FIELD_GAP) }

    private fun button(text: String, tooltip: String?, onClick: () -> Unit): JButton =
        JButton(text).apply {
            toolTipText = tooltip
            addActionListener { onClick() }
        }

    override fun dispose() {
        disposed = true
        // Each session is a child disposable: disposing the panel stops every process tree.
    }

    companion object {
        const val TOOL_WINDOW_ID = "React Native"
        const val PLUGIN_ID = "dev.gaphunter.reactnativecompanion"
        const val MAX_TABS = 10
        const val NOTIFY_AFTER_SECONDS = 30L
    }
}
