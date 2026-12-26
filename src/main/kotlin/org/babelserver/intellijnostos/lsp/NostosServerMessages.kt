package org.babelserver.intellijnostos.lsp

import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.project.Project

/** Shows a message from nostos-lsp as a notification balloon. */
internal fun showServerMessage(project: Project, message: String, type: NotificationType) {
    NotificationGroupManager.getInstance()
        .getNotificationGroup("Nostos")
        .createNotification(message, type)
        .notify(project)
}
