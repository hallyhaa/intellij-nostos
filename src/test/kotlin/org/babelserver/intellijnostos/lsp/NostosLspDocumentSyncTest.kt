package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.PlatformTestUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.testFramework.replaceService
import com.intellij.testFramework.utils.parameterInfo.MockCreateParameterInfoContext
import org.babelserver.intellijnostos.NostosLspParameterInfoHandler
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.launch.LSPLauncher
import org.eclipse.lsp4j.services.LanguageServer
import org.eclipse.lsp4j.services.TextDocumentService
import org.eclipse.lsp4j.services.WorkspaceService
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CopyOnWriteArrayList

/**
 * What the server is told when files are renamed, moved, edited and closed. The
 * manager talks JSON-RPC to an in-process server that records what it receives.
 */
class NostosLspDocumentSyncTest : BasePlatformTestCase() {

    private lateinit var root: VirtualFile
    private lateinit var manager: NostosLspServerManager

    /** Every document notification received, with paths relative to [root]. */
    private val received = CopyOnWriteArrayList<String>()

    override fun setUp() {
        super.setUp()
        root = myFixture.addFileToProject("nostos.toml", "").virtualFile.parent
        manager = NostosLspServerManager(project)
        Disposer.register(testRootDisposable, manager)
    }

    fun testRenamedOpenFileIsReopenedUnderItsNewUri() {
        val file = startWithOpenFile("a.nos")
        write { file.rename(this, "b.nos") }
        assertReceived("close a.nos", "Deleted a.nos", "Created b.nos", "open b.nos: one")
    }

    fun testMovedOpenFileIsReopenedUnderItsNewUri() {
        val target = myFixture.tempDirFixture.findOrCreateDir("sub")
        val file = startWithOpenFile("a.nos")
        write { file.move(this, target) }
        assertReceived("close a.nos", "Deleted a.nos", "Created sub/a.nos", "open sub/a.nos: one")
    }

    fun testOpenFileInRenamedDirectoryIsReopenedUnderItsNewUri() {
        val file = startWithOpenFile("old/a.nos")
        write { file.parent.rename(this, "new") }
        assertReceived("close old/a.nos", "Deleted old/a.nos", "Created new/a.nos", "open new/a.nos: one")
    }

    fun testEditAfterRenameIsSentToTheNewUri() {
        val file = startWithOpenFile("a.nos")
        write { file.rename(this, "b.nos") }
        assertReceived("close a.nos", "Deleted a.nos", "Created b.nos", "open b.nos: one")

        edit(file, "two")
        assertReceived("change b.nos: two")
    }

    fun testUnsentEditIsIncludedWhenTheFileIsReopened() {
        val file = startWithOpenFile("a.nos")
        edit(file, "two")
        write { file.rename(this, "b.nos") }
        assertReceived("close a.nos", "Deleted a.nos", "Created b.nos", "open b.nos: two")
    }

    fun testFileRenamedBackIsReopenedWithItsCurrentContent() {
        val file = startWithOpenFile("a.nos")
        write { file.rename(this, "b.nos") }
        edit(file, "two")
        write { file.rename(this, "a.nos") }
        assertReceived(
            "close a.nos", "Deleted a.nos", "Created b.nos", "open b.nos: one",
            "close b.nos", "Deleted b.nos", "Created a.nos", "open a.nos: two",
        )
    }

    fun testClosingARenamedFileClosesTheNewUri() {
        val file = startWithOpenFile("a.nos")
        write { file.rename(this, "b.nos") }
        manager.didClose(file)
        assertReceived("close a.nos", "Deleted a.nos", "Created b.nos", "open b.nos: one", "close b.nos")
    }

    fun testRenamedUnopenedFileIsReportedAsDeletedAndCreated() {
        startWithOpenFile("a.nos")
        val unopened = myFixture.addFileToProject("c.nos", "three").virtualFile
        waitFor("creation of c.nos") { "Created c.nos" in received }
        received.clear()

        write { unopened.rename(this, "d.nos") }
        assertReceived("Deleted c.nos", "Created d.nos")
    }

    fun testUnopenedFileInRenamedDirectoryIsReportedAsDeletedAndCreated() {
        startWithOpenFile("a.nos")
        val unopened = myFixture.addFileToProject("old/c.nos", "three").virtualFile
        waitFor("creation of old/c.nos") { "Created old/c.nos" in received }
        received.clear()

        write { unopened.parent.rename(this, "new") }
        assertReceived("Deleted old/c.nos", "Created new/c.nos")
    }

    fun testUnsentEditIsSentBeforeCompletionIsRequested() {
        project.replaceService(NostosLspServerManager::class.java, manager, testRootDisposable)
        val file = startWithOpenFile("a.nos")
        edit(file, "one.")
        myFixture.editor.caretModel.moveToOffset(4)
        myFixture.completeBasic()
        assertReceived("change a.nos: one.", "completion a.nos")
    }

    fun testUnsentEditIsSentBeforeParameterInfoIsRequested() {
        project.replaceService(NostosLspServerManager::class.java, manager, testRootDisposable)
        val file = startWithOpenFile("a.nos")
        edit(file, "f(")
        val context = MockCreateParameterInfoContext(myFixture.editor, myFixture.file)
        myFixture.editor.caretModel.moveToOffset(2)
        ApplicationManager.getApplication().executeOnPooledThread {
            runReadActionBlocking { NostosLspParameterInfoHandler().findElementForParameterInfo(context) }
        }
        assertReceived("change a.nos: f(", "signatureHelp a.nos")
    }

    /** Opens a file containing "one" at [path] and starts the server, which is then told about it. */
    private fun startWithOpenFile(path: String): VirtualFile {
        val file = myFixture.addFileToProject(path, "one").virtualFile
        myFixture.openFileInEditor(file)

        val process = InProcessServer()
        LSPLauncher.createServerLauncher(RecordingServer(), process.serverInput, process.serverOutput).startListening()
        manager.startWith(process, root.path)
        assertReceived("open $path: one")
        return file
    }

    private fun write(action: () -> Unit) = WriteAction.runAndWait<Exception> { action() }

    private fun edit(file: VirtualFile, text: String) = WriteCommandAction.runWriteCommandAction(project) {
        FileDocumentManager.getInstance().getDocument(file)!!.setText(text)
    }

    /** Waits for as many notifications as [expected], checks them, and starts afresh. */
    private fun assertReceived(vararg expected: String) {
        waitFor("${expected.size} notifications") { received.size >= expected.size }
        assertEquals(expected.toList(), received.toList())
        received.clear()
    }

    private fun waitFor(what: String, condition: () -> Boolean) =
        PlatformTestUtil.waitWithEventsDispatching({ "No $what, received: $received" }, condition, 10)

    private fun relative(uri: String) = uri.removePrefix(NostosLspUri.of(root.path) + "/")

    private inner class RecordingServer : LanguageServer, TextDocumentService, WorkspaceService {
        override fun initialize(params: InitializeParams): CompletableFuture<InitializeResult> =
            CompletableFuture.completedFuture(
                InitializeResult(ServerCapabilities().apply { setTextDocumentSync(TextDocumentSyncKind.Full) })
            )

        override fun shutdown(): CompletableFuture<Any> = CompletableFuture.completedFuture(Any())
        override fun exit() = Unit
        override fun getTextDocumentService(): TextDocumentService = this
        override fun getWorkspaceService(): WorkspaceService = this

        override fun didOpen(params: DidOpenTextDocumentParams) {
            received += "open ${relative(params.textDocument.uri)}: ${params.textDocument.text}"
        }

        override fun didChange(params: DidChangeTextDocumentParams) {
            received += "change ${relative(params.textDocument.uri)}: ${params.contentChanges.single().text}"
        }

        override fun completion(
            params: CompletionParams,
        ): CompletableFuture<Either<List<CompletionItem>, CompletionList>> {
            received += "completion ${relative(params.textDocument.uri)}"
            // Two items, since a single one would be inserted straight away.
            return CompletableFuture.completedFuture(
                Either.forLeft(listOf(CompletionItem("first"), CompletionItem("second")))
            )
        }

        override fun signatureHelp(params: SignatureHelpParams): CompletableFuture<SignatureHelp> {
            received += "signatureHelp ${relative(params.textDocument.uri)}"
            return CompletableFuture.completedFuture(SignatureHelp(emptyList(), 0, 0))
        }

        override fun didClose(params: DidCloseTextDocumentParams) {
            received += "close ${relative(params.textDocument.uri)}"
        }

        override fun didChangeWatchedFiles(params: DidChangeWatchedFilesParams) {
            params.changes.forEach { received += "${it.type} ${relative(it.uri)}" }
        }

        override fun didSave(params: DidSaveTextDocumentParams) = Unit
        override fun didChangeConfiguration(params: DidChangeConfigurationParams) = Unit
    }

    /** Stands in for the nostos-lsp process, with its standard streams piped to this JVM. */
    private class InProcessServer : Process() {
        val serverInput = PipedInputStream(PIPE_SIZE)
        val serverOutput = PipedOutputStream()
        private val stdin = PipedOutputStream(serverInput)
        private val stdout = PipedInputStream(serverOutput, PIPE_SIZE)
        private val exit = CompletableFuture<Process>()

        override fun getOutputStream(): OutputStream = stdin
        override fun getInputStream(): InputStream = stdout
        override fun getErrorStream(): InputStream = InputStream.nullInputStream()
        override fun onExit(): CompletableFuture<Process> = exit
        override fun isAlive(): Boolean = !exit.isDone

        override fun waitFor(): Int {
            exit.join()
            return 0
        }

        override fun exitValue(): Int = if (exit.isDone) 0 else throw IllegalThreadStateException("Still running")

        override fun destroy() {
            stdin.close()
            serverOutput.close()
            exit.complete(this)
        }
    }

    private companion object {
        const val PIPE_SIZE = 64 * 1024
    }
}
