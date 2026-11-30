package dev.gaphunter.reactnativecompanion.logs

/**
 * Finds `path:line[:column]` references in one output line, as Metro, Babel,
 * TypeScript, Gradle (Java and Kotlin), Xcode and JavaScript stack traces
 * print them:
 *
 * - `src/App.tsx:12:5`, `(/Users/me/app/App.tsx:12:5)`
 * - `e: file:///C:/app/android/app/src/main/java/com/app/MainActivity.kt:12:5`
 * - `C:\app\android\app\src\main\java\com\app\MainApplication.java:31: error:`
 * - `/Users/me/app/ios/App/AppDelegate.mm:12:5: error:`
 * - `src/App.tsx(12,5): error TS2322` (tsc's own format)
 *
 * Only files with a source extension count, so `localhost:8081` or a time
 * stamp never becomes a link. Whether the file exists is decided by the
 * caller, which resolves the path against the app folder.
 */
object FileLinkFinder {
    data class Match(val start: Int, val end: Int, val path: String, val line: Int, val column: Int?)

    private const val EXTENSIONS =
        "tsx|ts|jsx|js|mjs|cjs|json|kt|kts|java|gradle|swift|mm|m|h|hpp|cpp|c|xml|plist|podspec|rb|properties"

    /**
     * The anchor of every reference: a source extension right before `:line[:column]` or tsc's `(line,column)`. The
     * path is then read leftwards from the dot. One regex that matched the whole path at once backtracked over every
     * possible length from every position: a long path-like line with no reference took 18 s, on the console's thread.
     */
    private val ANCHOR = Regex("""\.($EXTENSIONS)(?::(\d{1,7})(?::(\d{1,5}))?|\((\d{1,7}),(\d{1,5})\))""")

    /** A longer path than any OS allows is not a reference; it also bounds the leftward walk. */
    private const val MAX_PATH = 4_096

    /** Letters and digits of any script (José, diseño), and the punctuation paths use. */
    private fun isPathChar(c: Char) = c.isLetterOrDigit() || c in "._-@+~\\/[]"

    private fun isAsciiLetter(c: Char) = c in 'A'..'Z' || c in 'a'..'z'

    fun find(text: String): List<Match> {
        if (text.length > LogBuffer.MAX_LINE) return emptyList()
        val matches = mutableListOf<Match>()
        for (m in ANCHOR.findAll(text)) {
            val dot = m.range.first
            if (dot == 0 || !(text[dot - 1].isLetterOrDigit() || text[dot - 1] == '_' || text[dot - 1] == '-')) continue
            val g = m.groupValues
            val line = (g[2].ifEmpty { g[4] }).toIntOrNull() ?: continue
            if (line < 1) continue
            val column = g[3].ifEmpty { g[5] }.toIntOrNull()
            val start = pathStart(text, dot)
            val path = text.substring(start, dot + 1 + g[1].length)
            val end = m.range.last + 1
            if (matches.none { start < it.end && it.start < end }) matches += Match(start, end, path, line, column)
        }
        return matches.sortedBy { it.start }
    }

    /**
     * Where the path ending at [dot] starts. Reads leftwards over path characters; a drive letter (`C:\`, `C:/`,
     * `/C:/` after `file://`) ends the path. "file:///Users/x.kt" keeps "/Users/x.kt". A space ends the path too,
     * except inside a Windows absolute path (`C:\Users\Ana Maria\app\x.kt`), recognised only when the part from the
     * drive uses backslashes and no slash, so "see C:\temp and src/App.tsx" stays "src/App.tsx".
     */
    private fun pathStart(text: String, dot: Int): Int {
        var s = dot
        while (s > 0 && dot - s < MAX_PATH) {
            val c = text[s - 1]
            if (isPathChar(c)) {
                s--
                continue
            }
            if (c == ':' && isDrive(text, s - 1)) {
                s -= 2
                if (s >= 1 && text[s - 1] == '/') s-- // "file:///C:/x.kt" keeps "/C:/x.kt"
                return s
            }
            break
        }
        if (s >= 2 && text.startsWith("//", s) && text.regionMatches(s - 5, "file:", 0, 5)) return s + 2
        if (s > 0 && text[s - 1] == ' ' && '/' !in text.substring(s, dot)) windowsPathWithSpaces(text, s, dot)?.let { return it }
        return s
    }

    /** A colon at [colon] is a drive letter's: one ASCII letter before it, a separator after, a boundary before the letter. */
    private fun isDrive(text: String, colon: Int): Boolean =
        colon >= 1 && isAsciiLetter(text[colon - 1]) && colon + 1 < text.length && text[colon + 1] in "\\/" &&
            (colon < 2 || !text[colon - 2].isLetterOrDigit())

    /** The start of `C:\...` reached from [s] over path characters and spaces, backslashes only; null if there's none. */
    private fun windowsPathWithSpaces(text: String, s: Int, dot: Int): Int? {
        var j = s
        while (j > 0 && dot - j < MAX_PATH) {
            val c = text[j - 1]
            when {
                c == ':' -> return if (isDrive(text, j - 1) && text[j] == '\\') j - 2 else null
                c == '/' -> return null
                c == ' ' || isPathChar(c) -> j--
                else -> return null
            }
        }
        return null
    }
}
