package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.editor.Document
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PsiTestUtil
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.services.TextDocumentService
import java.util.concurrent.CompletableFuture

/** The fixes the server offers. The files are on disk, since the edits name them by their paths. */
class NostosCodeActionQuickFixTest : HeavyPlatformTestCase() {

    private lateinit var file: VirtualFile
    private lateinit var document: Document

    private val diagnostic = Diagnostic(Range(Position(1, 9), Position(1, 13)), "unknown function `area`")

    override fun setUp() {
        super.setUp()
        val root = createTempDir("nostos").let { VfsUtil.findFileByIoFile(it, true)!! }
        PsiTestUtil.addContentRoot(module, root)
        file = WriteAction.computeAndWait<VirtualFile, Exception> {
            root.createChildData(this, "a.nos").also { VfsUtil.saveText(it, "# A file\nmain() = area(1)\n") }
        }
        document = FileDocumentManager.getInstance().getDocument(file)!!
    }

    fun testNoFixWhenTheServerHasNone() {
        assertEquals(emptyList<String>(), titles(request(answer())))
        assertEquals(emptyList<String>(), titles(request(CompletableFuture.completedFuture(null))))
    }

    fun testEveryFixHasTheTitleFromTheServer() {
        val fixes = request(answer(import("shapes"), import("maps")))
        assertEquals(
            listOf("Add missing import: use shapes.{area}", "Add missing import: use maps.{area}"),
            titles(fixes),
        )
    }

    fun testActionThatCannotBeAppliedIsNotOffered() {
        val withoutEdit = CodeAction("No edit")
        val withoutChanges = CodeAction("No changes").apply { edit = WorkspaceEdit() }
        val disabled = import("shapes").apply { disabled = CodeActionDisabled("Not now") }
        assertEquals(emptyList<String>(), titles(request(answer(withoutEdit, withoutChanges, disabled))))

        val command = Either.forLeft<Command, CodeAction>(Command("Command", "nostos.command"))
        assertEquals(emptyList<String>(), titles(request(CompletableFuture.completedFuture(listOf(command)))))
    }

    fun testFailedOrLateAnswerGivesNoFix() {
        assertEquals(emptyList<String>(), titles(request(CompletableFuture.failedFuture(IllegalStateException()))))
        assertEquals(emptyList<String>(), titles(request(CompletableFuture())))
    }

    fun testFixDoesWhatTheServerDescribed() {
        val fixes = request(answer(import("shapes"), import("maps")))
        fixes[1].invoke(project, null, null)
        assertEquals("use maps.{area}\n# A file\nmain() = area(1)\n", document.text)
    }

    fun testFixIsNotAvailableAfterAnEdit() {
        val fix = request(answer(import("shapes"))).single()
        assertTrue(fix.isAvailable(project, null, null))
        WriteCommandAction.runWriteCommandAction(project) { document.insertString(0, "\n") }
        assertFalse(fix.isAvailable(project, null, null))
    }

    private fun titles(fixes: List<NostosCodeActionQuickFix>) = fixes.map { it.text }

    private fun request(answer: CompletableFuture<List<Either<Command, CodeAction>>>) =
        NostosCodeActionQuickFix.request(Server(answer), NostosLspUri.of(file), document, listOf(diagnostic)).single()

    private fun answer(vararg actions: CodeAction): CompletableFuture<List<Either<Command, CodeAction>>> =
        CompletableFuture.completedFuture(actions.map { Either.forRight(it) })

    private fun import(module: String): CodeAction {
        val start = Position(0, 0)
        val change = TextEdit(Range(start, start), "use $module.{area}\n")
        return CodeAction("Add missing import: use $module.{area}").apply {
            edit = WorkspaceEdit(mapOf(NostosLspUri.of(file) to listOf(change)))
        }
    }

    private class Server(
        private val answer: CompletableFuture<List<Either<Command, CodeAction>>>,
    ) : TextDocumentService {
        override fun codeAction(params: CodeActionParams) = answer
        override fun didOpen(params: DidOpenTextDocumentParams) = Unit
        override fun didChange(params: DidChangeTextDocumentParams) = Unit
        override fun didClose(params: DidCloseTextDocumentParams) = Unit
        override fun didSave(params: DidSaveTextDocumentParams) = Unit
    }
}
