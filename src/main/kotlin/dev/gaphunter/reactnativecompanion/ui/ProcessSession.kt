package dev.gaphunter.reactnativecompanion.ui

import com.intellij.execution.ExecutionException
import com.intellij.execution.filters.TextConsoleBuilderFactory
import com.intellij.execution.process.BaseProcessHandler
import com.intellij.execution.process.ProcessEvent
import com.intellij.execution.process.ProcessHandler
import com.intellij.execution.process.ProcessListener
import com.intellij.execution.process.ProcessOutputType
import com.intellij.execution.process.ProcessOutputTypes
import com.intellij.execution.ui.ConsoleView
import com.intellij.execution.ui.ConsoleViewContentType
import com.intellij.icons.AllIcons
import com.intellij.openapi.Disposable
import com.intellij.openapi.actionSystem.ActionManager
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.actionSystem.DefaultActionGroup
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.project.DumbAwareAction
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.util.Key
import com.intellij.openapi.util.SystemInfo
import dev.gaphunter.reactnativecompanion.logs.InteractivePrompt
import dev.gaphunter.reactnativecompanion.logs.LogBuffer
import dev.gaphunter.reactnativecompanion.logs.LogFilter
import dev.gaphunter.reactnativecompanion.logs.LogLine
import dev.gaphunter.reactnativecompanion.runner.CommandSpec
import dev.gaphunter.reactnativecompanion.runner.ProcessTree
import dev.gaphunter.reactnativecompanion.runner.ReactNativeCommandRunner
import java.awt.BorderLayout
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit
import javax.swing.Icon
import javax.swing.JComponent
import javax.swing.JPanel

/**
 * One step of a session: a command and what it's for ("SM-A325M").
 * A session usually has one step; "Run on several devices" queues one per
 * device and runs them one after another.
 */
data class SessionStep(val spec: CommandSpec, val target: String?)

/**
 * One tab of the tool window: its own console, its own process (or queue of
 * processes), and its own Stop / Restart / Clear. Closing the tab, closing
 * the project or closing the IDE ends whatever is still running, so no dev
 * server is left holding port 8081 in the background.
 *
 * Output is printed by this class, not by attaching the console to the
 * process, so the same lines can be filtered (Pro) and exported (Pro) from
 * [buffer]. Without a filter every chunk is printed as it arrives, with the
 * CLI's colours.
 */
class ProcessSession(
    private val project: Project,
    val title: String,
    private val steps: List<SessionStep>,
    private val baseDirectories: () -> List<File>,
    private val onStateChanged: (ProcessSession) -> Unit,
    private val onFinished: (ProcessSession) -> Unit,
    private val onClose: (ProcessSession) -> Unit,
    private val onExport: (ProcessSession) -> Unit,
) : JPanel(BorderLayout()), Disposable {

    enum class State { NOT_STARTED, RUNNING, FINISHED, FAILED, STOPPED }

    val console: ConsoleView = TextConsoleBuilderFactory.getInstance().createBuilder(project).console
    val buffer = LogBuffer()
    val filterBar: LogFilterBar

    @Volatile var state: State = State.NOT_STARTED
        private set
    @Volatile var startedAt: Instant? = null
        private set
    @Volatile var endedAt: Instant? = null
        private set
    @Volatile var exitCode: Int? = null
        private set

    /** Results of each step, for the summary of a multi-device run. */
    private val results = mutableListOf<Pair<String?, Int?>>()

    @Volatile private var handler: ProcessHandler? = null
    @Volatile private var stepIndex = 0
    @Volatile private var stopRequested = false
    @Volatile private var restartRequested = false
    @Volatile private var filter = LogFilter()
    @Volatile private var disposed = false
    private val printLock = Any()

    val currentSpec: CommandSpec? get() = steps.getOrNull(stepIndex)?.spec ?: steps.lastOrNull()?.spec
    val currentTarget: String? get() = steps.getOrNull(stepIndex)?.target
    val isRunning: Boolean get() = state == State.RUNNING
    val hasProcess: Boolean get() = steps.isNotEmpty()

    init {
        Disposer.register(this, console)
        console.addMessageFilter(FileLinkFilter(project, baseDirectories))
        filterBar = LogFilterBar(project) { newFilter -> applyFilter(newFilter) }

        val group = DefaultActionGroup()
        group.add(SessionAction("Stop", "Stop the process and everything it started", AllIcons.Actions.Suspend, { isRunning }) { stop() })
        group.add(SessionAction("Restart", "Stop and run the same command again", AllIcons.Actions.Restart, { hasProcess }) { restart() })
        group.add(SessionAction("Clear", "Clear the output of this tab", AllIcons.Actions.GC, { true }) { clear() })
        group.add(SessionAction("Export Log", "Save this session's output with secrets masked (Pro)", AllIcons.ToolbarDecorator.Export, { true }) { onExport(this) })
        group.add(SessionAction("Close Tab", "Stop the process if it's running and close this tab", AllIcons.Actions.Cancel, { true }) { onClose(this) })
        val toolbar = ActionManager.getInstance().createActionToolbar("ReactNativeCompanionSession", group, false)
        toolbar.targetComponent = this

        add(toolbar.component, BorderLayout.WEST)
        add(filterBar, BorderLayout.NORTH)
        add(console.component, BorderLayout.CENTER)
    }

    val component: JComponent get() = this

    private val startLock = Any()

    /**
     * Starts the first step. Safe to call from any thread. A tab runs one process at a time: while it runs, another
     * start does nothing (Restart is the way to run it again). A second process here would lose its first one, which
     * would then outlive the tab, Stop and the IDE.
     */
    fun start() {
        synchronized(startLock) {
            if (isRunning) return
            begin()
        }
    }

    /** Starts the first step without the running check: the restart path, called once the old process has ended. */
    private fun begin() {
        if (steps.isEmpty()) return
        stopRequested = false
        results.clear()
        stepIndex = 0
        startedAt = Instant.now()
        endedAt = null
        exitCode = null
        startStep()
    }

    private fun startStep() {
        val step = steps[stepIndex]
        promptReported = false
        if (steps.size > 1) {
            system("\n== ${stepIndex + 1} of ${steps.size}: ${step.target ?: "default device"} ==\n")
        }
        system("> ${step.spec.displayLine}\n  in ${step.spec.workDirectory}\n")
        val h = try {
            ReactNativeCommandRunner.start(step.spec)
        } catch (e: ExecutionException) {
            failToStart(e.message ?: "the process couldn't start")
            return
        }
        handler = h
        h.addProcessListener(object : ProcessListener {
            override fun startNotified(event: ProcessEvent) {}

            override fun onTextAvailable(event: ProcessEvent, outputType: Key<*>) {
                if (outputType == ProcessOutputTypes.SYSTEM) return // the plugin prints its own system lines instead, without the raw command
                print(event.text, outputType)
            }

            override fun processTerminated(event: ProcessEvent) {
                buffer.finish().forEach { printLine(it) }
                stepFinished(event.exitCode)
            }
        })
        setState(State.RUNNING)
        h.startNotify()
    }

    private fun stepFinished(code: Int) {
        results += currentTarget to code
        handler = null
        when {
            restartRequested -> {
                restartRequested = false
                system("\n-- restarting --\n")
                begin() // the state still reads RUNNING here: the old process ended, the new one starts now
                return
            }
            stopRequested -> {
                system("\nStopped.\n")
                finish(State.STOPPED, code)
                return
            }
            stepIndex + 1 < steps.size -> {
                stepIndex++
                startStep()
                return
            }
        }
        if (steps.size > 1) {
            system("\nSummary:\n" + results.joinToString("\n") { (target, c) -> "  ${if (c == 0) "OK  " else "FAIL"} ${target ?: "default device"} (exit code $c)" } + "\n")
        } else {
            system("\nProcess finished with exit code $code\n")
        }
        val allOk = results.all { it.second == 0 }
        finish(if (allOk) State.FINISHED else State.FAILED, if (steps.size > 1) (if (allOk) 0 else results.first { it.second != 0 }.second) else code)
    }

    private fun failToStart(message: String) {
        error("Couldn't start: $message\nUse Check environment to see what's missing.\n")
        results += currentTarget to null
        finish(State.FAILED, null)
    }

    private fun finish(newState: State, code: Int?) {
        exitCode = code
        endedAt = Instant.now()
        setState(newState)
        if (!disposed) onFinished(this)
    }

    private fun setState(newState: State) {
        state = newState
        if (!disposed) ApplicationManager.getApplication().invokeLater({ if (!disposed) onStateChanged(this) }, project.disposed)
    }

    /**
     * Ends the process tree. On macOS and Linux a soft stop first (SIGINT, so Metro closes cleanly),
     * then the whole tree is ended if it's still alive after [KILL_AFTER_MS]. On Windows the tree is
     * ended at once: a Ctrl+C there can stop at cmd.exe's "Terminate batch job (Y/N)?".
     */
    fun stop() {
        val h = handler ?: return
        stopRequested = true
        if (SystemInfo.isWindows) {
            killTree(h)
            return
        }
        h.destroyProcess()
        ApplicationManager.getApplication().executeOnPooledThread {
            if (!h.waitFor(KILL_AFTER_MS) && !h.isProcessTerminated) killTree(h)
        }
    }

    private fun killTree(h: ProcessHandler) {
        val process = (h as? BaseProcessHandler<*>)?.process
        if (process != null) ProcessTree.kill(process.toHandle()) else h.destroyProcess()
    }

    fun restart() {
        if (isRunning) {
            restartRequested = true
            stop()
        } else {
            start()
        }
    }

    fun clear() {
        synchronized(printLock) {
            buffer.clear()
            console.clear()
        }
    }

    /** Lines printed by the plugin itself ("> npx expo start"), kept in the log too. */
    fun system(text: String) = printChunk(text, ProcessOutputTypes.STDOUT, ConsoleViewContentType.SYSTEM_OUTPUT)

    fun error(text: String) = printChunk(text, ProcessOutputTypes.STDERR, ConsoleViewContentType.ERROR_OUTPUT)

    private fun print(text: String, outputType: Key<*>) =
        printChunk(text, outputType, ConsoleViewContentType.getConsoleViewType(outputType))

    @Volatile private var promptReported = false

    private fun printChunk(text: String, outputType: Key<*>, contentType: ConsoleViewContentType) {
        val stderr = ProcessOutputType.isStderr(outputType)
        if (!promptReported && isRunning && contentType != ConsoleViewContentType.SYSTEM_OUTPUT && InteractivePrompt.looksLikePrompt(text)) {
            promptReported = true
            synchronized(printLock) { printChunkUnlocked(text, stderr, contentType) }
            error(InteractivePrompt.MESSAGE)
            return
        }
        synchronized(printLock) { printChunkUnlocked(text, stderr, contentType) }
    }

    private fun printChunkUnlocked(text: String, stderr: Boolean, contentType: ConsoleViewContentType) {
        val completed = buffer.append(text, stderr)
        val f = filter
        if (!f.isActive) {
            console.print(text, contentType)
        } else {
            completed.filter { f.accepts(it.text) }.forEach { printLineUnlocked(it) }
        }
    }

    /** A line completed by the process ending. Without a filter it was already printed as a chunk. */
    private fun printLine(line: LogLine) {
        synchronized(printLock) {
            val f = filter
            if (f.isActive && f.accepts(line.text)) printLineUnlocked(line)
        }
    }

    private fun printLineUnlocked(line: LogLine) {
        console.print(line.text + "\n", if (line.stderr) ConsoleViewContentType.ERROR_OUTPUT else ConsoleViewContentType.NORMAL_OUTPUT)
    }

    /** Re-renders the console from the buffer with [newFilter]. Called on the UI thread by the filter bar. */
    private fun applyFilter(newFilter: LogFilter) {
        synchronized(printLock) {
            filter = newFilter
            console.clear()
            val lines = buffer.snapshot()
            if (!newFilter.isActive) {
                lines.forEach { printLineUnlocked(it) }
            } else {
                val shown = lines.filter { newFilter.accepts(it.text) }
                shown.forEach { printLineUnlocked(it) }
                console.print("-- filter: ${shown.size} of ${lines.size} lines --\n", ConsoleViewContentType.SYSTEM_OUTPUT)
            }
        }
    }

    /**
     * Closing the tab, the project or the IDE: the tree ends at once, never after a soft stop and a
     * wait. On IDE exit there's no time for the wait, and a dev server would outlive the IDE.
     */
    override fun dispose() {
        disposed = true
        val h = handler ?: return
        stopRequested = true
        killTree(h)
    }

    private class SessionAction(
        text: String,
        description: String,
        icon: Icon,
        private val enabled: () -> Boolean,
        private val perform: () -> Unit,
    ) : DumbAwareAction(text, description, icon) {
        override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.EDT
        override fun update(e: AnActionEvent) {
            e.presentation.isEnabled = enabled()
        }
        override fun actionPerformed(e: AnActionEvent) = perform()
    }

    companion object {
        val KILL_AFTER_MS: Long = TimeUnit.SECONDS.toMillis(4)
    }
}
