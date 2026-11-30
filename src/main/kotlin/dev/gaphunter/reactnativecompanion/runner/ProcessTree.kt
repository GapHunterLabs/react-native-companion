package dev.gaphunter.reactnativecompanion.runner

/**
 * Ends a process and everything it started, with the JDK's own process API.
 *
 * `npx` on Windows is a `.cmd` file: cmd.exe starts node, which starts the
 * CLI, which starts Metro or Gradle. Ending only the top process leaves the
 * rest running (and Metro holding port 8081). The descendants are listed
 * while the top process is still alive, so the parent links are still
 * there, then ended deepest first, then the top process.
 */
object ProcessTree {
    /** @return how many processes were asked to end (0 if [root] had already exited). */
    fun kill(root: ProcessHandle): Int {
        if (!root.isAlive) return 0
        val descendants = root.descendants().toList()
        // deepest first: a child that outlives its parent for a moment can't respawn anything
        val ordered = descendants.sortedByDescending { depth(it, root) }
        ordered.forEach { runCatching { it.destroyForcibly() } }
        runCatching { root.destroyForcibly() }
        return ordered.size + 1
    }

    private fun depth(p: ProcessHandle, root: ProcessHandle): Int {
        var d = 0
        var cur: ProcessHandle? = p
        while (cur != null && cur.pid() != root.pid() && d < 64) {
            cur = cur.parent().orElse(null)
            d++
        }
        return d
    }
}
