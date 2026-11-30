package dev.gaphunter.reactnativecompanion.logs

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Questions the tools under the CLIs ask, as they print them. A question the tab doesn't recognise makes it wait in
 * silence forever, so each shape below is one a user would otherwise be stuck on.
 */
class InteractivePromptEdgeTest {

    private val esc = "\u001B"

    @Test
    fun npxAskingToInstallAMissingPackageIsAQuestion() {
        assertTrue(InteractivePrompt.looksLikePrompt("Need to install the following packages:\n  react-native@0.88.1\nOk to proceed? (y) "))
    }

    @Test
    fun sdkmanagerLicensePromptIsAQuestion() {
        assertTrue(InteractivePrompt.looksLikePrompt("Review licenses that have not been accepted (y/N)? "))
        assertTrue(InteractivePrompt.looksLikePrompt("Accept? (y/N): "))
    }

    @Test
    fun cmdExeAskingToTerminateABatchJobIsAQuestion() {
        assertTrue(InteractivePrompt.looksLikePrompt("Terminate batch job (Y/N)? "))
    }

    @Test
    fun bracketConfirmationsAreQuestions() {
        assertTrue(InteractivePrompt.looksLikePrompt("Do you want to continue? [y/N] "))
        assertTrue(InteractivePrompt.looksLikePrompt("Overwrite ios/Podfile? [Y/n]"))
    }

    /** prompts and inquirer colour the `?` and the arrow when they think they're on a terminal. */
    @Test
    fun aColouredPromptIsStillAQuestion() {
        assertTrue(InteractivePrompt.looksLikePrompt("$esc[36m?$esc[39m $esc[1mUse port 8082 instead?$esc[22m $esc[90m»$esc[39m - Use arrow-keys."))
        assertTrue(InteractivePrompt.looksLikePrompt("$esc[32m?$esc[39m $esc[1mWhat would you like your Android package name to be?$esc[22m $esc[90m›$esc[39m"))
    }

    @Test
    fun theSizeLimitIsInclusive() {
        val prompt = "\n? Use port 8082 instead? »"
        assertTrue(InteractivePrompt.looksLikePrompt("x".repeat(4_000 - prompt.length) + prompt))
        assertFalse(InteractivePrompt.looksLikePrompt("x".repeat(4_001 - prompt.length) + prompt))
    }

    @Test
    fun outputThatOnlyMentionsAnswersIsNotAQuestion() {
        listOf(
            "Pass --yes to answer (y/n) prompts automatically, or set CI=1.",
            "info Use arrow-key navigation in the dev menu", // not "use arrow keys" as an instruction to answer
            "› Press a │ open Android",
            "› Press ? │ show all commands",
            "BUILD SUCCESSFUL in 41s [y/N tasks up-to-date]",
            "(y) yarn.lock updated",
            "$esc[32minfo$esc[39m Installing the app...",
        ).forEach { assertFalse(it, InteractivePrompt.looksLikePrompt(it)) }
    }
}
