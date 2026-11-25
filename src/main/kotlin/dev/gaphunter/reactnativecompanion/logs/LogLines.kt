package dev.gaphunter.reactnativecompanion.logs

/**
 * Level of one output line from Metro, Expo, Gradle, Xcode or logcat. A
 * heuristic over each tool's own markers, not a parser: an unmarked line is
 * INFO. Ordered so that "at least WARNING" is a comparison.
 */
enum class LogLevel(val label: String) {
    INFO("All output"),
    WARNING("Warnings and errors"),
    ERROR("Errors only");

    companion object {
        private val ERROR_MARKERS = listOf(
            Regex("""(?i)\berror\b"""), // "ERROR  Metro...", "error: ...", "error TS2322"
            Regex("""^\s*e: """), // Kotlin compiler
            Regex("""^\s*E/"""), // logcat brief format
            Regex("""^\s*\d{2}-\d{2} [\d:.]+\s+\d+\s+\d+ E """), // logcat threadtime format
            Regex("""\bFAILURE:"""), // Gradle
            Regex("""BUILD FAILED"""), // Gradle, xcodebuild
            Regex("""\*\* BUILD FAILED \*\*"""),
            Regex("""\b\w*(Exception|Error)\b:"""), // "TypeError:", "java.lang.IllegalStateException:"
            Regex("""(?i)\bfatal\b"""),
            Regex("""^\s*❌"""),
        )
        private val WARNING_MARKERS = listOf(
            Regex("""(?i)\bwarn(ing)?\b"""),
            Regex("""^\s*w: """), // Kotlin compiler
            Regex("""^\s*W/"""),
            Regex("""^\s*\d{2}-\d{2} [\d:.]+\s+\d+\s+\d+ W """),
            Regex("""(?i)\bdeprecated\b"""),
            Regex("""^\s*⚠"""),
        )

        fun classify(line: String): LogLevel = when {
            ERROR_MARKERS.any { it.containsMatchIn(line) } -> ERROR
            WARNING_MARKERS.any { it.containsMatchIn(line) } -> WARNING
            else -> INFO
        }
    }
}

/**
 * A saved or current filter: minimum level plus plain text (case-insensitive,
 * not a regex, so a typed `(` never throws).
 */
data class LogFilter(val minimum: LogLevel = LogLevel.INFO, val text: String = "") {
    val isActive: Boolean get() = minimum != LogLevel.INFO || text.isNotEmpty()

    fun accepts(line: String): Boolean =
        LogLevel.classify(line).ordinal >= minimum.ordinal && (text.isEmpty() || line.contains(text, ignoreCase = true))

    companion object {
        const val MAX_TEXT = 200
    }
}

/** One complete output line, with the console content type key of its first segment. */
data class LogLine(val text: String, val stderr: Boolean)

/**
 * Turns the chunks a process prints (not aligned to lines: a chunk can end
 * mid-line, or hold many lines) into complete lines, and keeps the last
 * [capacity] of them for filtering and export. A line longer than
 * [MAX_LINE] is cut so one runaway line can't grow memory without bound.
 * Thread-safe: process output arrives on reader threads.
 */
class LogBuffer(private val capacity: Int = DEFAULT_CAPACITY) {
    private val lines = ArrayDeque<LogLine>()
    private val partial = mapOf(false to StringBuilder(), true to StringBuilder())

    /** Lines dropped from the start because the buffer was full. */
    var dropped: Long = 0
        private set

    init {
        require(capacity > 0) { "capacity must be positive, was $capacity" }
    }

    /** Adds a chunk and returns the lines it completed. */
    @Synchronized
    fun append(chunk: String, stderr: Boolean): List<LogLine> {
        val pending = partial.getValue(stderr)
        val completed = mutableListOf<LogLine>()
        for (ch in chunk) {
            when (ch) {
                '\n' -> {
                    completed += LogLine(pending.toString().removeSuffix("\r"), stderr)
                    pending.setLength(0)
                }
                else -> if (pending.length < MAX_LINE) pending.append(ch)
            }
        }
        completed.forEach { add(it) }
        return completed
    }

    /** Flushes what's left without a final newline (the process ended). */
    @Synchronized
    fun finish(): List<LogLine> {
        val completed = partial.entries.filter { it.value.isNotEmpty() }.map { LogLine(it.value.toString(), it.key) }
        partial.values.forEach { it.setLength(0) }
        completed.forEach { add(it) }
        return completed
    }

    @Synchronized
    fun snapshot(): List<LogLine> = lines.toList()

    @Synchronized
    fun clear() {
        lines.clear()
        partial.values.forEach { it.setLength(0) }
        dropped = 0
    }

    private fun add(line: LogLine) {
        lines.addLast(line)
        while (lines.size > capacity) {
            lines.removeFirst()
            dropped++
        }
    }

    companion object {
        const val DEFAULT_CAPACITY = 20_000
        const val MAX_LINE = 8_000
    }
}
