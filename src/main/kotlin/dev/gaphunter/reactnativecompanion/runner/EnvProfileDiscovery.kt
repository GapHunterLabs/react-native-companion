package dev.gaphunter.reactnativecompanion.runner

import java.io.File

/**
 * Finds `.env*` files in the app's folder -- the real convention
 * `react-native-config` uses for multi-environment profiles
 * (`.env`, `.env.development`, `.env.staging`, `.env.production`, ...),
 * not an invented format. Returns bare file names (not full paths):
 * `ENVFILE` is set relative to the working directory the react-native
 * CLI process already runs in, matching how react-native-config itself
 * expects it (`ENVFILE=.env.staging npx react-native run-android`).
 *
 * Not profiles, so never offered: `.envrc` (direnv's shell script), and the
 * templates teams commit next to the real files (`.env.example`,
 * `.env.sample`, `.env.template`, `.env.dist`, `.env.defaults`).
 *
 * Pure and file-IO-only, no PSI/platform dependency -- testable against
 * a real temp directory without booting the IDE.
 */
object EnvProfileDiscovery {
    /** `.env` or `.env.<part>[.<part>...]`, parts of letters, digits, `_` and `-` only. */
    val PROFILE_NAME = Regex("""^\.env(\.[A-Za-z0-9_-]+)*$""")

    private val TEMPLATE_SUFFIXES = setOf("example", "sample", "template", "dist", "defaults")

    fun isProfileName(name: String): Boolean =
        PROFILE_NAME.matches(name) && name.substringAfterLast('.').lowercase() !in TEMPLATE_SUFFIXES

    fun discover(workDirectory: String): List<String> {
        val files = File(workDirectory).listFiles { file -> file.isFile && isProfileName(file.name) }
            ?: return emptyList()
        return files.map { it.name }.sorted()
    }
}
