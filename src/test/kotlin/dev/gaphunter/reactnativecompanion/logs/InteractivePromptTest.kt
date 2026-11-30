package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractivePromptTest {
    /** Copied from a real `react-native run-android` (CLI 20.2) with port 8081 taken, 2026-11-25. */
    private val realRnCliPrompt = "info Another process is running on port 8081.\n? Use port 8082 instead? » - Use arrow-keys. Return to submit.\n>   Yes\n    No"

    @Test
    fun `the CLIs' prompts are recognised`() {
        assertTrue(InteractivePrompt.looksLikePrompt(realRnCliPrompt))
        assertTrue(InteractivePrompt.looksLikePrompt("? What would you like your Android package name to be? › com.anonymous.app"))
        assertTrue(InteractivePrompt.looksLikePrompt("Install the missing packages? (Y/n) "))
        assertTrue(InteractivePrompt.looksLikePrompt("Use arrow keys to pick a device"))
    }

    @Test
    fun `ordinary output is not a prompt`() {
        listOf(
            "info Starting JS server...",
            "BUILD SUCCESSFUL in 41s",
            "Why is this slow? Because Gradle is cold.",
            "› Opening on Android...",
            "Error: ? is not a valid identifier",
            "",
        ).forEach { assertFalse(it, InteractivePrompt.looksLikePrompt(it)) }
    }

    @Test
    fun `a huge chunk is not scanned`() {
        assertFalse(InteractivePrompt.looksLikePrompt("x".repeat(5_000) + "\n? Use port 8082 instead? »"))
    }
}
