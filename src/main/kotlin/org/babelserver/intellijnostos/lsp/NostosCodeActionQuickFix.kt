package org.babelserver.intellijnostos.lsp

import com.intellij.codeInsight.hint.HintManager
import com.intellij.codeInsight.intention.IntentionAction
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.psi.PsiFile
import org.eclipse.lsp4j.CodeAction
import org.eclipse.lsp4j.CodeActionContext
import org.eclipse.lsp4j.CodeActionParams
import org.eclipse.lsp4j.Command
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.WorkspaceEdit
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.TextDocumentService
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * A quick-fix that the server offers for a diagnostic, such as "Add missing
 * import: use shapes.{area}". The text is the server's, and [edit] is what it
 * describes.
 */
class NostosCodeActionQuickFix(
    private val title: String,
    private val edit: WorkspaceEdit,
    private val document: Document,
) : IntentionAction {

    /** The positions in [edit] are those of the document as it was when the fix was offered. */
    private val offeredAt = document.modificationStamp

    override fun getText(): String = title

    override fun getFamilyName(): String = "Fix error in Nostos code"

    override fun isAvailable(project: Project, editor: Editor?, file: PsiFile?): Boolean =
        document.modificationStamp == offeredAt

    /** [NostosWorkspaceEdits.apply] wraps the edits in a command of its own. */
    override fun startInWriteAction(): Boolean = false

    override fun invoke(project: Project, editor: Editor?, file: PsiFile?) {
        if (NostosWorkspaceEdits.apply(project, edit, title) || editor == null) return
        HintManager.getInstance().showErrorHint(editor, "Could not change the file: $title")
    }

    companion object {
        private val LOG = Logger.getInstance(NostosCodeActionQuickFix::class.java)

        /** The longest wait for the fixes of all diagnostics in a file. */
        private const val TIMEOUT_MS = 1_000L

        /**
         * Asks the server for the fixes for each of the [diagnostics] in the file
         * with this [uri]. Waits for the answers, so it must be called in the
         * background. A diagnostic gets no fixes if the answer is late.
         */
        fun request(
            server: TextDocumentService,
            uri: String,
            document: Document,
            diagnostics: List<Diagnostic>,
        ): List<List<NostosCodeActionQuickFix>> {
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS)
            val answers = diagnostics.map { diagnostic ->
                server.codeAction(
                    CodeActionParams(TextDocumentIdentifier(uri), diagnostic.range, CodeActionContext(listOf(diagnostic)))
                )
            }
            return answers.map { answer ->
                actionsIn(answer, deadline).mapNotNull { action ->
                    // A command would have to be executed by the server, which has none for this.
                    action.right?.let { fixFor(it, document) }
                }
            }
        }

        private fun actionsIn(
            answer: CompletableFuture<List<Either<Command, CodeAction>>>,
            deadline: Long,
        ): List<Either<Command, CodeAction>> = try {
            answer.get((deadline - System.nanoTime()).coerceAtLeast(0), TimeUnit.NANOSECONDS).orEmpty()
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            LOG.debug("interrupted while waiting for code actions", e)
            emptyList()
        } catch (e: Exception) {
            LOG.debug("codeAction request failed", e)
            emptyList()
        }

        private fun fixFor(action: CodeAction, document: Document): NostosCodeActionQuickFix? {
            val edit = action.edit ?: return null
            if (action.title.isNullOrBlank() || action.disabled != null) return null
            if (edit.changes.isNullOrEmpty() && edit.documentChanges.isNullOrEmpty()) return null
            return NostosCodeActionQuickFix(action.title, edit, document)
        }
    }
}
