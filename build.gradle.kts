import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.changelog")
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    intellijPlatform {
        intellijIdea("2025.2.6.2")

        testFramework(TestFrameworkType.Platform)
    }
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            // 243 = 2024.3, so as not to exclude the real installed base.
            sinceBuild = "243"
            untilBuild = provider { null }
        }
    }

    // Same tooling bug as the Ansible Companion plugin (Gradle 9.5 +
    // IntelliJ Platform Gradle Plugin 2.16 + IDE 2025.2.6.2): the
    // bytecode instrumenter fails with "instrumentIdeaExtensions
    // doesn't support the nested element". Not required for
    // build/test/verifyPlugin.
    instrumentCode = false

    // Catch experimental/internal API usage locally, before Marketplace's
    // own verifier flags it post-upload.
    pluginVerification {
        failureLevel = listOf(
            VerifyPluginTask.FailureLevel.COMPATIBILITY_PROBLEMS,
            VerifyPluginTask.FailureLevel.INTERNAL_API_USAGES,
            VerifyPluginTask.FailureLevel.OVERRIDE_ONLY_API_USAGES,
            VerifyPluginTask.FailureLevel.EXPERIMENTAL_API_USAGES,
            VerifyPluginTask.FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
        )
    }

    // Publish token read from a LOCAL, non-repo Gradle property
    // (~/.gradle/gradle.properties, never committed) -- never hardcoded
    // here or in any file this repo tracks.
    publishing {
        token.set(providers.gradleProperty("gapHunterLabs.marketplace.token"))
    }

    // Same pattern: signing material lives only in the local, non-repo
    // gradle.properties (self-signed cert generated once for the whole
    // catalog, 10-year validity).
    signing {
        certificateChain.set(providers.gradleProperty("gapHunterLabs.marketplace.certificateChain"))
        privateKey.set(providers.gradleProperty("gapHunterLabs.marketplace.privateKey"))
        password.set(providers.gradleProperty("gapHunterLabs.marketplace.privateKeyPassword"))
    }
}

// Local testing of the Pro features: a sandbox IDE has no Marketplace
// license. The switch that opens them (src/devSandbox) is compiled only with
// `-PdevSandbox=true`, which only local runIde sessions pass; every other
// build -- tests, buildPlugin, signPlugin, publishPlugin -- compiles the
// always-closed version in src/release, so the published plugin never
// contains it.
val devSandbox = providers.gradleProperty("devSandbox").orNull == "true"
kotlin.sourceSets["main"].kotlin.srcDir(if (devSandbox) "src/devSandbox/kotlin" else "src/release/kotlin")
kotlin.sourceSets["test"].kotlin.srcDir(if (devSandbox) "src/devSandboxTest/kotlin" else "src/releaseTest/kotlin")
if (devSandbox) {
    tasks.withType<JavaExec>().matching { it.name.startsWith("runIde") }.configureEach {
        jvmArgs("-Dreactnativecompanion.pro.dev=true")
    }
}

// The opt-in end-to-end tests read RNC_E2E_* from the environment. Without
// this, Gradle sees nothing new and reports an earlier run as up to date.
tasks.test {
    inputs.property("e2eEnvironment", System.getenv().filterKeys { it.startsWith("RNC_E2E_") }.toSortedMap().toString())
}

// The exported session log names the plugin version. It's written into a
// resource at build time, so the plugin never asks the platform for its own
// descriptor (those lookups are internal API in recent IDEs).
tasks.processResources {
    val pluginVersion = project.version.toString()
    inputs.property("pluginVersion", pluginVersion)
    filesMatching("dev/gaphunter/reactnativecompanion/build.properties") {
        expand("version" to pluginVersion)
    }
}
