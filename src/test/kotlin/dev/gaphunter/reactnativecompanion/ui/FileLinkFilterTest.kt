package dev.gaphunter.reactnativecompanion.ui

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import java.io.File
import kotlin.io.path.createTempDirectory

/**
 * `path:line[:column]` in the console becomes a link to the file, through the real virtual file system. Files are
 * real files on disk (the filter resolves `java.io.File`s), in a temporary folder that stands for the project.
 */
class FileLinkFilterTest : BasePlatformTestCase() {

    private lateinit var root: File
    private lateinit var app: File

    override fun setUp() {
        super.setUp()
        root = createTempDirectory("rnc-links-").toFile()
        app = File(root, "apps/mobile").apply { mkdirs() }
    }

    override fun tearDown() {
        try {
            root.deleteRecursively()
        } finally {
            super.tearDown()
        }
    }

    private fun file(dir: File, path: String, lines: Int = 20): File =
        File(dir, path).apply {
            parentFile.mkdirs()
            writeText((1..lines).joinToString("\n") { "line $it" })
            LocalFileSystem.getInstance().refreshAndFindFileByIoFile(this)
        }

    private fun filter(vararg bases: File) = FileLinkFilter(project) { bases.toList() }

    /** The console passes the line with its newline and the length of everything printed so far, this line included. */
    private fun links(f: FileLinkFilter, line: String, printedBefore: Int = 0): Filter.Result? =
        f.applyFilter("$line\n", printedBefore + line.length + 1)

    /**
     * Where the link lands, as zero-based line and column. The descriptor keeps a line and column when the line is
     * past the end of the file, and an offset into the document when it exists: both are read back here.
     */
    private fun target(item: Filter.ResultItem): Triple<String, Int, Int> {
        val d = (item.hyperlinkInfo as OpenFileHyperlinkInfo).descriptor!!
        if (d.line >= 0) return Triple(d.file.path, d.line, d.column)
        val doc = FileDocumentManager.getInstance().getDocument(d.file)!!
        val line = doc.getLineNumber(d.offset)
        return Triple(d.file.path, line, d.offset - doc.getLineStartOffset(line))
    }

    private fun vfsPath(f: File) = LocalFileSystem.getInstance().findFileByIoFile(f)!!.path

    fun `test a relative path resolves against the app folder before the project root`() {
        val inApp = file(app, "src/App.tsx")
        file(root, "src/App.tsx")
        val item = links(filter(app, root), "Error: Unable to resolve module (src/App.tsx:12:5)")!!.resultItems.single()
        assertEquals(Triple(vfsPath(inApp), 11, 4), target(item))
    }

    fun `test the project root is the fallback for a relative path`() {
        val inRoot = file(root, "packages/ui/Button.tsx")
        val item = links(filter(app, root), "packages/ui/Button.tsx:3")!!.resultItems.single()
        assertEquals(Triple(vfsPath(inRoot), 2, 0), target(item))
    }

    fun `test the link covers the reference only, at its offset in the whole console`() {
        file(app, "src/App.tsx")
        val line = "ERROR  in src/App.tsx:7:2, see above"
        val item = links(filter(app), line, printedBefore = 1_000)!!.resultItems.single()
        val start = 1_000 + line.indexOf("src/App.tsx")
        assertEquals(start, item.highlightStartOffset)
        assertEquals(start + "src/App.tsx:7:2".length, item.highlightEndOffset)
    }

    fun `test two references in one line are two links`() {
        file(app, "a.ts")
        file(app, "b.ts")
        assertEquals(2, links(filter(app), "a.ts:1:1 imported from b.ts:2:3")!!.resultItems.size)
    }

    fun `test a Windows absolute path, a file URL and backslashes all open the file`() {
        val kt = file(app, "android/app/src/main/java/com/app/MainActivity.kt")
        val forward = kt.path.replace('\\', '/')
        for (line in listOf(
            "e: file:///$forward:12:5 Unresolved reference",
            "${kt.path}:12: error: cannot find symbol",
            "$forward:12:5",
        )) {
            val item = links(filter(), line)?.resultItems?.single() ?: error("no link in: $line")
            assertEquals(line, vfsPath(kt), target(item).first)
            assertEquals(line, 11, target(item).second)
        }
    }

    fun `test an absolute path outside the project still opens, as the build printed it`() {
        val elsewhere = createTempDirectory("rnc-outside-").toFile()
        try {
            val kt = file(elsewhere, "Gen.kt")
            assertNotNull(links(filter(app), "${kt.path}:4:1"))
        } finally {
            elsewhere.deleteRecursively()
        }
    }

    fun `test a missing file, a folder named like a file and no base folder stay plain text`() {
        File(app, "dir.ts").mkdirs()
        assertNull(links(filter(app, root), "src/Missing.tsx:3:1"))
        assertNull(links(filter(app, root), "dir.ts:3:1"))
        file(app, "src/App.tsx")
        assertNull("a relative path with no folder to resolve it", links(filter(), "src/App.tsx:3:1"))
        assertNull(links(filter(app), "${File(root, "nope/Gone.kt").path}:3:1"))
    }

    fun `test a line past the end of the file still links, without a negative position`() {
        file(app, "short.ts", lines = 3)
        val (_, line, column) = target(links(filter(app), "short.ts:500:1")!!.resultItems.single())
        assertEquals(499, line)
        assertEquals(0, column)
    }

    fun `test column zero is clamped to the first column`() {
        file(app, "a.ts")
        assertEquals(0, target(links(filter(app), "a.ts:2:0")!!.resultItems.single()).third)
    }

    /**
     * A file the build writes after the IDE read its folder (generated sources): the link has to work the first time
     * the reference is printed.
     */
    fun `test a file created after its folder was read still becomes a link`() {
        val generated = File(app, "android/app/build/generated").apply { mkdirs() }
        val dir = LocalFileSystem.getInstance().refreshAndFindFileByIoFile(generated)!!
        dir.children // the folder's listing is now cached, without the new file
        File(generated, "BuildConfig.java").writeText("class BuildConfig {}\n")
        val item = links(filter(app), "android/app/build/generated/BuildConfig.java:1: error: duplicate class")?.resultItems?.single()
        assertNotNull("the reference became a link", item)
        item!!.hyperlinkInfo!!.navigate(project)
        assertTrue("clicking it opens the file", FileEditorManager.getInstance(project).openFiles.any { it.name == "BuildConfig.java" })
    }

    fun `test a console line longer than the finder's limit is ignored`() {
        file(app, "a.ts")
        assertNull(links(filter(app), "a.ts:1:1 " + "x".repeat(9_000)))
    }
}
