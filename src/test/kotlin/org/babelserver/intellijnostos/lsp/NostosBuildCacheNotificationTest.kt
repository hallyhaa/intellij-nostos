package org.babelserver.intellijnostos.lsp

import com.google.gson.JsonParser
import com.intellij.notification.Notification
import com.intellij.notification.NotificationType
import com.intellij.notification.Notifications
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.eclipse.lsp4j.MessageParams
import org.eclipse.lsp4j.MessageType

/**
 * nostos-lsp reports a cache build both as a window/showMessage and in the
 * response to the command. A successful build must give one balloon when the
 * user asked for it, and none when it was chained after a commit.
 */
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

    private fun serverMessage(text: String) =
        NostosLspClient(project).showMessage(MessageParams(MessageType.Info, text))

    private fun commandResponse(text: String) =
        NostosBuildCacheAction().handleResponse(project, JsonParser.parseString("""{"message": "$text"}"""))

    fun testServerMessageAloneIsSilentOnSuccess() {
        serverMessage("Built cache: 3 module(s) persisted")
        assertEmpty(notifications)
    }

    fun testManualBuildIsConfirmedOnce() {
        serverMessage("Built cache: 3 module(s) persisted")
        commandResponse("Built cache: 3 module(s) persisted")

        val notification = assertOneElement(notifications)
        assertEquals("Built cache: 3 module(s) persisted", notification.content)
        assertEquals(NotificationType.INFORMATION, notification.type)
    }

    fun testOtherOutcomesAreShownOnce() {
        for (message in listOf("Failed to build cache: disk full", "No project loaded")) {
            notifications.clear()
            serverMessage(message)
            commandResponse(message)
            assertEquals(message, assertOneElement(notifications).content)
        }
    }

    fun testUnexpectedResponsesAreIgnored() {
        val action = NostosBuildCacheAction()
        for (response in listOf(null, "text", JsonParser.parseString("{}"), JsonParser.parseString("""{"message": 1}"""))) {
            action.handleResponse(project, response)
        }
        assertEmpty(notifications)
    }
}
