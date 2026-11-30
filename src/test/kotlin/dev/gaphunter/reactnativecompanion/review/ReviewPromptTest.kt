package dev.gaphunter.reactnativecompanion.review

import com.intellij.ide.util.PropertiesComponent
import com.intellij.notification.Notification
import com.intellij.notification.Notifications
import com.intellij.openapi.application.ApplicationManager
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase

/**
 * The rating request: once, on the fifth command launched, never again after an answer. The property keys are
 * pinned on purpose: renaming one would ask again users who already answered. "Rate on Marketplace" is never
 * fired here (it opens a browser); its effect on the answered flag is the same one-line write as "Don't ask again".
 */
class ReviewPromptTest : BasePlatformTestCase() {

    private val countKey = "dev.gaphunter.reactnativecompanion.review.hitCount"
    private val answeredKey = "dev.gaphunter.reactnativecompanion.review.answered"
    private val shown = mutableListOf<Notification>()

    override fun setUp() {
        super.setUp()
        reset()
        val listener = object : Notifications {
            override fun notify(notification: Notification) {
                if ("rating on the Marketplace" in notification.content) shown += notification
            }
        }
        project.messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, listener)
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable).subscribe(Notifications.TOPIC, listener)
    }

    override fun tearDown() {
        try {
            reset()
        } finally {
            super.tearDown()
        }
    }

    private fun reset() {
        PropertiesComponent.getInstance().unsetValue(countKey)
        PropertiesComponent.getInstance().unsetValue(answeredKey)
    }

    private fun hits(n: Int, onProject: Boolean = true) {
        repeat(n) { ReviewPrompt.recordHit(if (onProject) project else null) }
        PlatformTestUtil.dispatchAllEventsInIdeEventQueue()
    }

    fun `test nothing is asked before the fifth command`() {
        hits(4)
        assertEquals(0, shown.size)
        assertEquals(4, PropertiesComponent.getInstance().getInt(countKey, 0))
    }

    fun `test the fifth command asks once, and later ones never ask again`() {
        hits(5)
        assertEquals(1, shown.size)
        hits(50)
        assertEquals("ignoring the balloon is not a reason to ask twice", 1, shown.size)
    }

    fun `test the request offers both answers and carries the plugin icon`() {
        hits(5)
        val n = shown.single()
        assertEquals(listOf("Rate on Marketplace", "Don't ask again"), n.actions.map { it.templatePresentation.text })
        assertNotNull("the icon resource exists", n.icon)
        assertNotNull(ReviewPrompt::class.java.getResource("/META-INF/pluginIcon.svg"))
    }

    fun `test after don't ask again the count stops and nothing is asked`() {
        hits(5)
        val n = shown.single()
        Notification.fire(n, n.actions.single { it.templatePresentation.text == "Don't ask again" }, null)
        assertTrue(PropertiesComponent.getInstance().getBoolean(answeredKey))
        reset()
        PropertiesComponent.getInstance().setValue(answeredKey, true)
        hits(10)
        assertEquals(1, shown.size)
        assertEquals("an answered prompt doesn't count anymore", 0, PropertiesComponent.getInstance().getInt(countKey, 0))
    }

    fun `test the count is shared across projects and works without one`() {
        hits(2)
        hits(3, onProject = false)
        assertEquals(1, shown.size)
    }

    fun `test a stored count past the threshold never asks`() {
        PropertiesComponent.getInstance().setValue(countKey, 7, 0)
        hits(20)
        assertEquals(0, shown.size)
    }
}
