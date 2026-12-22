package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.actionSystem.ActionUpdateThread
import com.intellij.openapi.actionSystem.AnActionEvent
import com.intellij.openapi.project.DumbAwareAction

/**
 * Restarts nostos-lsp on request. Available whenever a start has been attempted
 * in the project, so it also works when the server hangs or has been given up on.
 */
internal class NostosRestartLspAction : DumbAwareAction() {

    override fun getActionUpdateThread(): ActionUpdateThread = ActionUpdateThread.BGT

    override fun update(e: AnActionEvent) {
        val project = e.project
        e.presentation.isEnabledAndVisible =
            project != null && NostosLspServerManager.getInstance(project).canRestart
    }

    override fun actionPerformed(e: AnActionEvent) {
        val project = e.project ?: return
        NostosLspServerManager.getInstance(project).restartInBackground()
    }
}
