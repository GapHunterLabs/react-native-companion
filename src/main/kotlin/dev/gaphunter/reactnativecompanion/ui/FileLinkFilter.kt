package dev.gaphunter.reactnativecompanion.ui

import com.intellij.execution.filters.Filter
import com.intellij.execution.filters.OpenFileHyperlinkInfo
import com.intellij.openapi.project.DumbAware
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import dev.gaphunter.reactnativecompanion.logs.FileLinkFinder
import java.io.File

/**
 * Turns `path:line[:column]` references in the console into links that open
 * the file at that line. A relative path is resolved against the app folder,
 * then the project root; a path that doesn't name an existing file stays
 * plain text.
 */
class FileLinkFilter(private val project: Project, private val baseDirectories: () -> List<File>) : Filter, DumbAware {

    override fun applyFilter(line: String, entireLength: Int): Filter.Result? {
        val matches = FileLinkFinder.find(line)
        if (matches.isEmpty()) return null
        val lineStart = entireLength - line.length
        val items = matches.mapNotNull { m ->
            val file = resolve(m.path) ?: return@mapNotNull null
            val virtualFile = LocalFileSystem.getInstance().findFileByIoFile(file) ?: return@mapNotNull null
            val info = OpenFileHyperlinkInfo(project, virtualFile, m.line - 1, ((m.column ?: 1) - 1).coerceAtLeast(0))
            Filter.ResultItem(lineStart + m.start, lineStart + m.end, info)
        }
        return if (items.isEmpty()) null else Filter.Result(items)
    }

    private fun resolve(rawPath: String): File? {
        // "file:///C:/app/x.kt" leaves "/C:/app/x.kt": drop the slash before the drive letter.
        val path = if (Regex("""^/[A-Za-z]:[\\/]""").containsMatchIn(rawPath)) rawPath.substring(1) else rawPath
        val direct = File(path)
        if (direct.isAbsolute) return direct.takeIf { it.isFile }
        return baseDirectories().asSequence().map { File(it, path) }.firstOrNull { it.isFile }
    }
}
