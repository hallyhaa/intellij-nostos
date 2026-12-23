package org.babelserver.intellijnostos.lsp

import com.google.gson.JsonObject
import com.intellij.notification.NotificationType
import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnAction
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.Project

/**
 * Maintenance commands for nostos' on-disk module cache (the .nostos-cache
 * directory), exposed from nostos-lsp over workspace/executeCommand. The
 * server reports the outcome through window/showMessage, surfaced as a
 * notification balloon. Enabled while the language server is running.
 */
internal abstract class NostosCacheAction(private val command: String) : AnAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible =
            project != null && NostosLspServerManager.getInstance(project).activeServer != null
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        NostosLspServerManager.getInstance(project).executeCommand(command, emptyList())
            ?.thenAccept { response -> if (!project.isDisposed) handleResponse(project, response) }
    }

    /** Called with the server's response to the command, on an arbitrary thread. */
    internal open fun handleResponse(project: Project, response: Any?) {}
}

/**
 * Persists the compiled modules to the cache, for faster engine startup
 * ("nostos.buildCache").
 *
 * [NostosLspClient.showMessage] hides the success message, since it cannot tell
 * this action from the persist chained after a commit. The response only
 * reaches the caller, so the success is confirmed from there. Other outcomes
 * are not hidden, and must not be shown a second time.
 */
internal class NostosBuildCacheAction : NostosCacheAction("nostos.buildCache") {

    override fun handleResponse(project: Project, response: Any?) {
        val message = (response as? JsonObject)?.stringField("message") ?: return
        if (isBuiltCacheMessage(message)) {
            showServerMessage(project, message, NotificationType.INFORMATION)
        }
    }
}

/** Deletes the caches — the cure when stale cache content misbehaves ("nostos.clearCache"). */
internal class NostosClearCacheAction : NostosCacheAction("nostos.clearCache")
