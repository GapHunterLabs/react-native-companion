package dev.gaphunter.reactnativecompanion.logs

import com.google.gson.GsonBuilder
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * What an exported session says about itself. [command] is the display
 * line (no environment values); [envFile] is only the file's name.
 */
data class SessionSummary(
    val title: String,
    val command: String,
    val appDirectory: String,
    val packageManager: String,
    val toolchain: String,
    val device: String?,
    val envFile: String?,
    val startedAt: Instant,
    val endedAt: Instant?,
    val exitCode: Int?,
    val pluginVersion: String,
    val ideVersion: String,
    val os: String,
)

/**
 * A session log to attach to a bug report or share with the team, as
 * Markdown or JSON. Every line and every header field goes through the
 * [SecretMasker] first; there is no option to turn that off.
 */
object SessionExport {
    enum class Format(val extension: String) { MARKDOWN("md"), JSON("json") }

    private val ISO = DateTimeFormatter.ISO_INSTANT

    fun render(format: Format, summary: SessionSummary, lines: List<LogLine>, dropped: Long, masker: SecretMasker): String {
        val s = summary.copy(
            command = masker.mask(summary.command),
            title = masker.mask(summary.title),
            device = summary.device?.let(masker::mask),
        )
        // Masked as one text, so a secret printed over several lines (a private key) is masked whole.
        val texts = masker.maskLines(lines.map { it.text })
        val masked = lines.mapIndexed { i, line -> line.copy(text = texts[i]) }
        return when (format) {
            Format.MARKDOWN -> markdown(s, masked, dropped)
            Format.JSON -> json(s, masked, dropped)
        }
    }

    private fun duration(s: SessionSummary): String? = s.endedAt?.let { formatDuration(Duration.between(s.startedAt, it)) }

    fun formatDuration(d: Duration): String {
        val seconds = d.seconds.coerceAtLeast(0)
        return if (seconds >= 60) "${seconds / 60} min ${seconds % 60} s" else "$seconds s"
    }

    private fun status(s: SessionSummary): String = when {
        s.endedAt == null -> "still running"
        s.exitCode == null -> "failed to start" // the command never ran, so there is no exit code to show
        s.exitCode == 0 -> "finished (exit code 0)"
        else -> "failed (exit code ${s.exitCode})"
    }

    /** One table cell: a `|` would end the cell and a newline the row (simulator names are the user's own). */
    private fun cell(text: String): String = text.replace(Regex("""[\r\n]+"""), " ").replace("|", "\\|")

    /** Text inside a code span in a cell: a backtick would end the span. */
    private fun codeCell(text: String): String = cell(text.replace("`", "'"))

    /**
     * The log block's fence. Backticks unless the log holds them; then tildes, one longer than the longest run of
     * tildes in the log (at least 4), so no log line can close the block early.
     */
    private fun fenceFor(lines: List<LogLine>): String {
        if (lines.none { it.text.contains("```") }) return "```"
        val longest = lines.maxOfOrNull { line -> Regex("~+").findAll(line.text).maxOfOrNull { it.value.length } ?: 0 } ?: 0
        return "~".repeat(maxOf(4, longest + 1))
    }

    private fun markdown(s: SessionSummary, lines: List<LogLine>, dropped: Long): String {
        val fence = fenceFor(lines)
        return buildString {
            appendLine("# ${s.title.replace(Regex("""[\r\n]+"""), " ")}")
            appendLine()
            appendLine("| | |")
            appendLine("|---|---|")
            appendLine("| Command | `${codeCell(s.command)}` |")
            appendLine("| App folder | `${codeCell(s.appDirectory)}` |")
            appendLine("| Toolchain | ${cell(s.toolchain)}, ${cell(s.packageManager)} |")
            s.device?.let { appendLine("| Device | ${cell(it)} |") }
            s.envFile?.let { appendLine("| Environment file | `${codeCell(it)}` (values not included) |") }
            appendLine("| Started | ${ISO.format(s.startedAt.atOffset(ZoneOffset.UTC))} |")
            duration(s)?.let { appendLine("| Duration | $it |") }
            appendLine("| Result | ${status(s)} |")
            appendLine("| Plugin | React Native Companion ${cell(s.pluginVersion)} |")
            appendLine("| IDE | ${cell(s.ideVersion)} |")
            appendLine("| OS | ${cell(s.os)} |")
            appendLine()
            appendLine(
                "Secrets were masked as `${SecretMasker.MASK}` (known token formats, `key=value` pairs whose key names a secret, " +
                    "and the secret values of the selected environment file). Review the file before sharing it.",
            )
            if (dropped > 0) {
                appendLine()
                appendLine("The first $dropped lines aren't included: the session kept the last ${lines.size}.")
            }
            appendLine()
            appendLine(fence)
            lines.forEach { appendLine(it.text) }
            appendLine(fence)
        }
    }

    private fun json(s: SessionSummary, lines: List<LogLine>, dropped: Long): String {
        val root = JsonObject()
        root.addProperty("title", s.title)
        root.addProperty("command", s.command)
        root.addProperty("appDirectory", s.appDirectory)
        root.addProperty("toolchain", s.toolchain)
        root.addProperty("packageManager", s.packageManager)
        s.device?.let { root.addProperty("device", it) }
        s.envFile?.let { root.addProperty("envFile", it) }
        root.addProperty("startedAt", ISO.format(s.startedAt.atOffset(ZoneOffset.UTC)))
        s.endedAt?.let { root.addProperty("endedAt", ISO.format(it.atOffset(ZoneOffset.UTC))) }
        s.exitCode?.let { root.addProperty("exitCode", it) }
        root.addProperty("pluginVersion", s.pluginVersion)
        root.addProperty("ide", s.ideVersion)
        root.addProperty("os", s.os)
        root.addProperty("secretsMasked", true)
        root.addProperty("droppedLines", dropped)
        val array = JsonArray()
        lines.forEach { line ->
            val o = JsonObject()
            o.addProperty("level", LogLevel.classify(line.text).name.lowercase())
            o.addProperty("stream", if (line.stderr) "stderr" else "stdout")
            o.addProperty("text", line.text)
            array.add(o)
        }
        root.add("lines", array)
        return GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(root) + "\n"
    }
}
