package dev.gaphunter.reactnativecompanion.logs

/**
 * Recognises a CLI asking a question. A tool window tab isn't a terminal, so
 * nothing can answer it and the process would wait silently forever; the
 * session says so instead. The shapes are the prompt libraries the React
 * Native and Expo CLIs use (prompts, inquirer): `? Question » ...`,
 * "Use arrow-keys", and `(y/N)` confirmations.
 */
object InteractivePrompt {
    private val SHAPES = listOf(
        Regex("""(?m)^\s*\?\s+.+\s[»›]"""),
        Regex("""(?i)use arrow[- ]keys"""),
        Regex("""(?m)\((y/N|Y/n|y/n)\)\s*$"""),
    )

    fun looksLikePrompt(text: String): Boolean = text.length <= 4_000 && SHAPES.any { it.containsMatchIn(text) }

    const val MESSAGE =
        "\nThe command is asking a question, and this tab can't answer it (it isn't a terminal). " +
            "Stop it, then run the command in a terminal, or remove the reason for the question " +
            "(for a port in use: stop the other dev server, or start one from this tool window first).\n"
}
