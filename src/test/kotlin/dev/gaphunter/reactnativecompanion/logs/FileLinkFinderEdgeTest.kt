package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * File references as they appear on real machines: user folders with a space or an accent (common on Windows and
 * for Spanish speakers), long path-like lines the console must not stall on, Metro's URLs, and the line limits.
 */
class FileLinkFinderEdgeTest {

    private fun one(text: String) = FileLinkFinder.find(text).single()

    /** A Windows user folder often has a space: the link has to cover the whole path, not its last words. */
    @Test
    fun aWindowsPathWithASpaceIsFoundWhole() {
        val m = one("C:\\Users\\Ana Maria\\app\\src\\App.tsx:12:5: error TS2322")
        assertEquals("C:\\Users\\Ana Maria\\app\\src\\App.tsx", m.path)
        assertEquals(12, m.line)
        assertEquals(5, m.column)
    }

    /** A space only joins a Windows absolute path written with backslashes: prose before a relative path stays out. */
    @Test
    fun aSpaceDoesntPullProseIntoAPath() {
        assertEquals("src/App.tsx", one("see C:\\temp and src/App.tsx:3:1").path)
        assertEquals("a slash before the space also stops it", "App.tsx", one("see C:\\temp/x and App.tsx:3:1").path)
        assertEquals("App.tsx", one("Error in the build App.tsx:3:1").path)
        assertEquals("x.kt", one("abcC:\\x.kt:1").path.substringAfterLast('\\'))
    }

    @Test
    fun aLongRealPathAndManyReferencesStayFast() {
        val longPath = "/" + "d/".repeat(3_990) + "App.tsx"
        val started = System.nanoTime()
        assertEquals(longPath.takeLast(4_096).length <= 4_096, true)
        FileLinkFinder.find("$longPath:1:1")
        val many = (1..300).joinToString(" ") { "src/f$it.ts:$it:1" }
        assertTrue("within the line limit", many.length <= LogBuffer.MAX_LINE)
        assertEquals(300, FileLinkFinder.find(many).size)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 500)
    }

    @Test
    fun accentedFolderAndFileNamesAreFoundWhole() {
        assertEquals("C:\\Users\\José\\app\\App.tsx", one("C:\\Users\\José\\app\\App.tsx:3:1").path)
        assertEquals("src/diseño/Botón.tsx", one("ERROR in src/diseño/Botón.tsx:8:2").path)
    }

    /** The console runs this on every line: a long line that looks like a path but isn't one stays fast. */
    @Test
    fun aLongPathLikeLineWithoutAReferenceIsFast() {
        for (line in listOf("a/".repeat(3_999), "x".repeat(7_999), "a.b.".repeat(1_999), "C:\\" + "dir\\".repeat(1_995))) {
            val started = System.nanoTime()
            assertEquals(emptyList<FileLinkFinder.Match>(), FileLinkFinder.find(line))
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue("took $ms ms on a ${line.length}-character line", ms < 500)
        }
    }

    @Test
    fun metroUrlsAreNotFiles() {
        for (line in listOf(
            "http://localhost:8081/index.bundle?platform=android&dev=true:1234:56",
            "    at anonymous (http://10.0.2.2:8081/index.bundle//&platform=android:52141:28)",
        )) {
            assertEquals(line, emptyList<FileLinkFinder.Match>(), FileLinkFinder.find(line))
        }
    }

    @Test
    fun lineNumbersAtTheirLimits() {
        assertEquals(9_999_999, one("src/App.tsx:9999999").line)
        assertEquals(emptyList<FileLinkFinder.Match>(), FileLinkFinder.find("src/App.tsx:0:1"))
        assertEquals(1, one("src/App.tsx:1:99999").line)
    }

    @Test
    fun severalReferencesInOneLineKeepTheirOrderAndOffsets() {
        val text = "src/a.ts:1:1 -> src/b.ts(2,3) -> /abs/c.kt:4"
        val all = FileLinkFinder.find(text)
        assertEquals(listOf("src/a.ts", "src/b.ts", "/abs/c.kt"), all.map { it.path })
        for (m in all) assertTrue(text.substring(m.start, m.end).startsWith(m.path))
    }
}
