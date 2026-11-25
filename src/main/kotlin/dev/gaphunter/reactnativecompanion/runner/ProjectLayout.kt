package dev.gaphunter.reactnativecompanion.runner

import java.io.File

/**
 * Which package manager runs the CLI. `npx` works in most projects, but not
 * in a Yarn Plug'n'Play project (there is no `node_modules/.bin` to find the
 * CLI in) and it ignores a project that standardised on pnpm or Bun. Each
 * [prefix] is that manager's own documented way to run a local binary:
 * `npx <bin>`, `yarn <bin>` (Yarn 1 and Yarn 2+), `pnpm exec <bin>`,
 * `bun x <bin>`.
 */
enum class PackageManager(val displayName: String, val executable: String, val prefix: List<String>) {
    NPM("npm", "npx", emptyList()),
    YARN("Yarn", "yarn", emptyList()),
    PNPM("pnpm", "pnpm", listOf("exec")),
    BUN("Bun", "bun", listOf("x"));

    companion object {
        private val PACKAGE_MANAGER_FIELD = Regex(""""packageManager"\s*:\s*"(npm|yarn|pnpm|bun)@""")

        /**
         * Walks from [appDirectory] up to [rootDirectory] (inclusive) and takes
         * the first answer: the `packageManager` field of a `package.json`
         * (Corepack's convention), then a lockfile. In a monorepo the lockfile
         * lives at the workspace root, not in the app's folder -- that's why
         * the walk goes up. Never goes above [rootDirectory]. Defaults to npm.
         */
        fun detect(appDirectory: File, rootDirectory: File): PackageManager {
            val root = rootDirectory.canonicalFile
            var dir: File? = appDirectory.canonicalFile
            while (dir != null) {
                fromFolder(dir)?.let { return it }
                if (dir == root) break
                dir = dir.parentFile?.takeIf { it.path.startsWith(root.path) }
            }
            return NPM
        }

        private fun fromFolder(dir: File): PackageManager? {
            val packageJson = File(dir, "package.json").takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }
            PACKAGE_MANAGER_FIELD.find(packageJson ?: "")?.let { match ->
                return when (match.groupValues[1]) {
                    "yarn" -> YARN
                    "pnpm" -> PNPM
                    "bun" -> BUN
                    else -> NPM
                }
            }
            return when {
                File(dir, "bun.lockb").isFile || File(dir, "bun.lock").isFile -> BUN
                File(dir, "pnpm-lock.yaml").isFile -> PNPM
                File(dir, "yarn.lock").isFile -> YARN
                File(dir, "package-lock.json").isFile || File(dir, "npm-shrinkwrap.json").isFile -> NPM
                else -> null
            }
        }
    }
}

/**
 * Finds the React Native / Expo apps inside the project: every folder whose
 * `package.json` depends on `react-native` or `expo`. In a monorepo the app
 * usually lives in `apps/mobile` or `packages/app`, not at the root the IDE
 * opened, and running `react-native run-android` from the root fails.
 *
 * Bounded on purpose: at most [MAX_DEPTH] levels below the root, never inside
 * `node_modules` or native/build folders, and at most [MAX_RESULTS] apps --
 * a project with a huge tree never turns this into a full disk walk.
 * Returns paths relative to the root, with `/` separators and "." for the
 * root itself, sorted with the root first.
 */
object AppDirectoryDiscovery {
    const val MAX_DEPTH = 4
    const val MAX_RESULTS = 20

    private val APP_DEPENDENCY = Regex(""""(react-native|expo)"\s*:\s*"""")

    private val SKIPPED = setOf(
        "node_modules", ".git", "android", "ios", "build", "dist", "out", ".expo", "Pods", ".gradle", ".idea",
        "vendor", "coverage", ".yarn", ".turbo", ".next", ".nx", "web-build", "tmp",
    )

    fun discover(rootDirectory: File): List<String> {
        val root = rootDirectory.canonicalFile
        if (!root.isDirectory) return emptyList()
        val found = mutableListOf<String>()
        var level = listOf(root)
        for (depth in 0..MAX_DEPTH) {
            val next = mutableListOf<File>()
            for (dir in level) {
                if (isApp(dir)) {
                    found += relative(root, dir)
                    if (found.size >= MAX_RESULTS) return sort(found)
                }
                if (depth < MAX_DEPTH) {
                    dir.listFiles { f -> f.isDirectory && f.name !in SKIPPED && !isLink(f) }?.let { next += it.sortedBy { f -> f.name } }
                }
            }
            level = next
        }
        return sort(found)
    }

    /** Resolves a relative app path against the root, refusing anything that escapes it. */
    fun resolve(rootDirectory: File, relativePath: String): File? {
        // An absolute path or a drive letter is never relative to the root (and File(root, "C:\x") isn't even a valid path).
        if (File(relativePath).isAbsolute || relativePath.startsWith("/") || relativePath.startsWith("\\") || relativePath.contains(':')) return null
        return try {
            val root = rootDirectory.canonicalFile
            val dir = (if (relativePath == "." || relativePath.isEmpty()) root else File(root, relativePath)).canonicalFile
            dir.takeIf { (it == root || it.path.startsWith(root.path + File.separator)) && it.isDirectory }
        } catch (e: java.io.IOException) {
            null
        }
    }

    private fun isApp(dir: File): Boolean {
        val packageJson = File(dir, "package.json").takeIf { it.isFile && it.length() < 1_000_000 } ?: return false
        return APP_DEPENDENCY.containsMatchIn(runCatching { packageJson.readText() }.getOrDefault(""))
    }

    private fun isLink(f: File): Boolean = runCatching { java.nio.file.Files.isSymbolicLink(f.toPath()) }.getOrDefault(true)

    private fun relative(root: File, dir: File): String =
        if (dir == root) "." else dir.relativeTo(root).path.replace('\\', '/')

    private fun sort(list: List<String>): List<String> = list.sortedWith(compareBy({ it != "." }, { it }))
}
