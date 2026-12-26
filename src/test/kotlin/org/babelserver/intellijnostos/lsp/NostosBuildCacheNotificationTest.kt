package org.babelserver.intellijnostos.lsp

import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MessageType

/** nostos-lsp reports the outcome of a cache build with a window/showMessage, which gives one balloon. */
class NostosBuildCacheNotificationTest : BasePlatformTestCase() {

    private val notifications = mutableListOf<Notification>()

    override fun setUp() {
        super.setUp()
        project.messageBus.connect(testRootDisposable).subscribe(
            Notifications.TOPIC,
            object : Notifications {
                override fun notify(notification: Notification) {
                    if (notification.groupId == "Nostos") notifications += notification
                }
            },
        )
    }

    fun testOutcomeIsShownOnce() {
        val outcomes = listOf(
            Triple(MessageType.Info, "Built cache: 3 module(s) persisted", NotificationType.INFORMATION),
            Triple(MessageType.Error, "Failed to build cache: disk full", NotificationType.ERROR),
        )
        for ((serverType, message, type) in outcomes) {
            notifications.clear()
            NostosLspClient(project).showMessage(MessageParams(serverType, message))

            val notification = assertOneElement(notifications)
            assertEquals(message, notification.content)
            assertEquals(type, notification.type)
        }
    }
}
