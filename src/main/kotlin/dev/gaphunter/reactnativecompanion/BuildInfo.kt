package dev.gaphunter.reactnativecompanion

import java.util.Properties

/** Facts fixed when the plugin was built (see processResources in build.gradle.kts). */
object BuildInfo {
    val version: String by lazy {
        val props = Properties()
        BuildInfo::class.java.getResourceAsStream("/dev/gaphunter/reactnativecompanion/build.properties")?.use { props.load(it) }
        props.getProperty("version")?.takeIf { it.isNotBlank() && !it.contains("\${") } ?: "unknown"
    }
}
