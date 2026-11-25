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

    // Optional file:// prefix, optional drive letter, then a path without spaces or quotes.
    // "file:///Users/me/x.kt" keeps "/Users/me/x.kt"; "file:///C:/x.kt" keeps "/C:/x.kt" (the caller drops that slash).
    private val COLON_FORM = Regex(
        """(?:file://)?((?:/?[A-Za-z]:)?[\\/]?[\w.@+\-~\\/\[\]]*?[\w\-]\.(?:$EXTENSIONS)):(\d{1,7})(?::(\d{1,5}))?""",
    )
    private val TSC_FORM = Regex("""((?:[A-Za-z]:)?[\\/]?[\w.@+\-~\\/]*?[\w\-]\.(?:$EXTENSIONS))\((\d{1,7}),(\d{1,5})\)""")

    fun find(text: String): List<Match> {
        if (text.length > LogBuffer.MAX_LINE) return emptyList()
        val matches = mutableListOf<Match>()
        for (regex in listOf(COLON_FORM, TSC_FORM)) {
            for (m in regex.findAll(text)) {
                val path = m.groupValues[1]
                val line = m.groupValues[2].toIntOrNull() ?: continue
                if (line < 1) continue
                val column = m.groupValues[3].toIntOrNull()
                // The link covers the path and numbers, not a leading "file://".
                val start = m.range.first + m.value.indexOf(path)
                if (matches.none { start < it.end && it.start < m.range.last + 1 }) {
                    matches += Match(start, m.range.last + 1, path, line, column)
                }
            }
        }
        return matches.sortedBy { it.start }
    }
}
