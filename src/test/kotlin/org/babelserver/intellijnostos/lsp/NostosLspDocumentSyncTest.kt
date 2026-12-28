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
import org.babelserver.intellijnostos.NostosDiagnosticsCache
import org.babelserver.intellijnostos.NostosExternalAnnotator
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

    /** What the server answers. Two items, since a single one would be inserted straight away. */
    private var completions = listOf(CompletionItem("first"), CompletionItem("second"))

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

    fun testServerFillsInWhatThePluginDoesNotKnow() {
        val offered = complete(
            "main(value) = {\n    val\n}\n", "    val",
            function("value", "Int"), function("valid", "a -> Bool"), keyword("valve"),
        )
        assertContainsElements(offered, "valid")
        assertEquals("Known to both", 1, offered.count { it == "value" })
        assertDoesntContain(offered, "valve")
    }

    fun testNamesThatCannotBeImportedAreLeftOut() {
        myFixture.addFileToProject("helpers.nos", "pub helpOne() = 1\nhelpPrivate() = 2\n")
        val offered = complete(
            "use helpers.{helpOne}\nuse stdlib.json.{helpParse}\nuse stdlib.pool.*\nmain() = {\n    help\n}\n", "    help",
            function("helpOne", "Int (helpers.helpOne/)"),
            function("helpPrivate", "Int (helpers.helpPrivate/)"),
            function("helpParse", "String -> (Int, Int) (stdlib.json.helpParse/_)"),
            function("helpConn", "((Int) -> a) -> b (stdlib.pool.helpConn/_)"),
            function("helpRandom", "Int (Random.helpRandom)"),
            function("helpTuple", "Int -> (Int, Int)"),
        )
        assertSameElements(offered, "helpOne", "helpParse", "helpConn", "helpTuple")
    }

    fun testTypesAndConstructorsInTheProjectComeFromThePlugin() {
        myFixture.addFileToProject("helpers.nos", "pub type T = HelpMade | HelpOther\npub type S = HelpRound | HelpFlat\n")
        val offered = complete(
            "use helpers.{HelpRound}\ntype Own = HelpOwn | Other\nmain() = {\n    Help\n}\n", "    Help",
            type("HelpType", "helpers.HelpType"),
            type("HelpBuiltIn", "HelpBuiltIn"),
            constructor("HelpMade", "T"),
            constructor("HelpRound", "S"),
            constructor("HelpOwn", "Own"),
            constructor("HelpSome", "Option"),
        )
        assertSameElements(
            offered, "HelpBuiltIn", "HelpRound", "HelpOwn", "HelpSome", "HelpMade", "HelpOther", "HelpFlat",
        )
    }

    fun testFunctionInTheStandardLibraryIsImported() {
        complete(
            "main() = {\n    help\n}\n", "    help",
            function("helpParse", "String -> Json (stdlib.json.helpParse/_)"),
            function("helpRandom", "Int (Random.helpRandom)"),
        )
        myFixture.checkResult("use stdlib.json.{helpParse}\n\nmain() = {\n    helpParse\n}\n")
    }

    fun testOnlyTypesAreOfferedWhereATypeIsExpected() {
        val offered = complete(
            "main(x: Help) = 1\n", "x: Help",
            function("Helper", "Int"), type("HelpType", "HelpType"), type("HelpOther", "stdlib.json.HelpOther"),
            constructor("HelpSome", "Option"),
        )
        assertSameElements(offered, "HelpType", "HelpOther")
    }

    /** The server takes everything after a dot on the line for members of what stands before it. */
    fun testServerIsNotAskedForANameAfterADotEarlierOnTheLine() {
        val offered = complete(
            "main(value) = {\n    a.b(val\n}\n", "    a.b(val", function("valid", "Int"), function("valued", "Int"),
        )
        assertDoesntContain(offered, "valid", "valued")
        assertEquals(emptyList<String>(), received.filter { it.startsWith("completion") })
    }

    fun testMembersAreOfferedAfterADot() {
        val offered = complete(
            "main(value) = {\n    value.val\n}\n", "    value.val",
            function("valid", "Int (Helpers.valid)"), function("valued", "Int (Helpers.valued)"),
        )
        assertSameElements(offered, "valid", "valued")
    }

    fun testServerIsNotAskedForCompletionInComment() {
        project.replaceService(NostosLspServerManager::class.java, manager, testRootDisposable)
        val file = startWithOpenFile("a.nos")
        edit(file, "# one.")
        myFixture.editor.caretModel.moveToOffset(6)
        myFixture.completeBasic()
        manager.didClose(file)
        assertReceived("change a.nos: # one.", "close a.nos")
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

    fun testFixesAreRequestedForEachDiagnostic() {
        project.replaceService(NostosLspServerManager::class.java, manager, testRootDisposable)
        val file = startWithOpenFile("a.nos")
        val uri = NostosLspUri.of(file)
        val range = Range(Position(0, 0), Position(0, 3))
        val diagnostics = NostosDiagnosticsCache.getInstance(project).cache
        diagnostics[uri] = listOf(Diagnostic(range, "fixable"), Diagnostic(range, "other"))
        try {
            val annotator = NostosExternalAnnotator()
            val info = annotator.collectInformation(myFixture.file, myFixture.editor, false)!!
            val problems = ApplicationManager.getApplication()
                .executeOnPooledThread<List<NostosExternalAnnotator.Problem>> { annotator.doAnnotate(info) }
            waitFor("fixes") { problems.isDone }
            assertReceived("codeAction a.nos: fixable", "codeAction a.nos: other")
            assertEquals(
                listOf("fixable" to listOf("Fix it"), "other" to emptyList()),
                problems.get().map { (diagnostic, fixes) -> diagnostic.messageText to fixes.map { it.text } },
            )
        } finally {
            diagnostics.remove(uri)
        }
    }

    /** What completion offers right after [before] in a file with [text], when the server answers with [items]. */
    private fun complete(text: String, before: String, vararg items: CompletionItem): List<String> {
        project.replaceService(NostosLspServerManager::class.java, manager, testRootDisposable)
        completions = items.toList()
        val file = startWithOpenFile("a.nos")
        edit(file, text)
        myFixture.editor.caretModel.moveToOffset(text.indexOf(before) + before.length)
        return myFixture.completeBasic()?.map { it.lookupString }.orEmpty()
    }

    private fun item(name: String, kind: CompletionItemKind, detail: String) = CompletionItem(name).apply {
        this.kind = kind
        this.detail = detail
    }

    private fun function(name: String, detail: String) = item(name, CompletionItemKind.Function, detail)
    private fun type(name: String, detail: String) = item(name, CompletionItemKind.Class, detail)
    private fun constructor(name: String, type: String) =
        item(name, CompletionItemKind.EnumMember, "constructor of $type")
    private fun keyword(name: String) = item(name, CompletionItemKind.Keyword, "keyword")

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
            return CompletableFuture.completedFuture(Either.forLeft(completions))
        }

        override fun signatureHelp(params: SignatureHelpParams): CompletableFuture<SignatureHelp> {
            received += "signatureHelp ${relative(params.textDocument.uri)}"
            return CompletableFuture.completedFuture(SignatureHelp(emptyList(), 0, 0))
        }

        override fun codeAction(params: CodeActionParams): CompletableFuture<List<Either<Command, CodeAction>>> {
            val message = params.context.diagnostics.single().messageText
            received += "codeAction ${relative(params.textDocument.uri)}: $message"
            if (message != "fixable") return CompletableFuture.completedFuture(emptyList())
            val action = CodeAction("Fix it").apply {
                edit = WorkspaceEdit(mapOf(params.textDocument.uri to listOf(TextEdit(params.range, "two"))))
            }
            return CompletableFuture.completedFuture(listOf(Either.forRight(action)))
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
