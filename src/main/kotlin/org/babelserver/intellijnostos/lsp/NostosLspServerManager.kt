package org.babelserver.intellijnostos.lsp

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer
import com.intellij.ide.BrowserUtil
import com.intellij.ide.actions.ShowLogAction
import com.intellij.openapi.Disposable
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.components.Service
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.EditorFactory
import com.intellij.openapi.options.ShowSettingsUtil
import com.intellij.openapi.util.Version
import com.intellij.notification.NotificationAction
import com.intellij.notification.NotificationGroupManager
import com.intellij.notification.NotificationType
import com.intellij.openapi.editor.event.DocumentEvent
import com.intellij.openapi.editor.event.DocumentListener
import com.intellij.openapi.fileEditor.FileDocumentManager
import com.intellij.openapi.fileEditor.FileEditorManager
import com.intellij.openapi.fileEditor.FileEditorManagerListener
import com.intellij.openapi.progress.ProgressIndicator
import com.intellij.openapi.progress.ProgressManager
import com.intellij.openapi.progress.Task
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.Disposer
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.VirtualFileVisitor
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileContentChangeEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCopyEvent
import com.intellij.openapi.vfs.newvfs.events.VFileCreateEvent
import com.intellij.openapi.vfs.newvfs.events.VFileDeleteEvent
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.openapi.vfs.newvfs.events.VFileMoveEvent
import com.intellij.openapi.vfs.newvfs.events.VFilePropertyChangeEvent
import com.intellij.util.Alarm
import com.intellij.util.concurrency.AppExecutorUtil
import org.babelserver.intellijnostos.NostosDiagnosticsCache
import org.babelserver.intellijnostos.NostosFileType
import org.babelserver.intellijnostos.settings.NostosAppSettings
import org.babelserver.intellijnostos.settings.NostosSettingsConfigurable
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.launch.LSPLauncher
import org.eclipse.lsp4j.services.LanguageServer
import org.jetbrains.annotations.TestOnly
import java.io.File
import java.io.IOException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

@Service(Service.Level.PROJECT)
class NostosLspServerManager(private val project: Project) : Disposable {

    private val log = Logger.getInstance(NostosLspServerManager::class.java)

    private enum class State {
        /** Not running. [startIfNeeded] may start it. */
        STOPPED,

        /** The process is being spawned, or the initialise handshake is under way. */
        STARTING,

        RUNNING,

        /** Crashed, with a new start scheduled. */
        RESTARTING,

        /** Crashed too often. Only an explicit [restart] leaves this state. */
        FAILED,

        DISPOSED,
    }

    /** Everything that belongs to one server process. */
    private class Session(
        val process: Process,
        val client: NostosLspClient,
        val server: LanguageServer,
        val listeners: Disposable,
    )

    /**
     * Guards [state], [session], [generation], [pendingRestart],
     * [restartPolicy] and writes to [root]. Held only for short state
     * transitions, never while waiting for the server, so that the EDT can
     * take it.
     */
    private val lock = Any()

    @Volatile
    private var state = State.STOPPED

    @Volatile
    private var session: Session? = null

    /**
     * Identifies the current start attempt. It changes on every start and every
     * stop, which is how a late callback from an earlier process is recognised
     * and how a deliberate stop is told apart from a crash.
     */
    private var generation = 0
    private var pendingRestart: ScheduledFuture<*>? = null
    private val restartPolicy = NostosLspRestartPolicy()

    private val isRunning: Boolean get() = state == State.RUNNING
    private val server: LanguageServer? get() = session?.server

    private val openFiles = NostosOpenFiles()

    /**
     * Whether the server negotiated incremental document sync at initialise.
     * When true we send ranged edits; otherwise we resend the whole document.
     */
    @Volatile
    private var incrementalSync = false

    /** Per-document LSP version, keyed by URI. Reset when the server stops. */
    private val documentVersions = ConcurrentHashMap<String, Int>()

    /**
     * Documents edited since the last flush. A burst of typing collapses into a
     * single didChange per quiet window. In full-sync mode we keep the Document
     * and read its text once at flush; in incremental mode we accumulate the
     * ranged edits as they happen (each tiny, no full-buffer copy) and send them
     * as one ordered batch.
     */
    private val pendingFullText = ConcurrentHashMap<VirtualFile, Document>()
    private val pendingIncremental = ConcurrentHashMap<VirtualFile, List<TextDocumentContentChangeEvent>>()

    /**
     * Held while recorded edits are sent and while a file is opened, so that the
     * server gets the notifications about a document in order.
     */
    private val sendLock = Any()
    private val changeDebounceLazy = lazy { Alarm(Alarm.ThreadToUse.SWING_THREAD, this) }
    private val changeDebounce by changeDebounceLazy

    /** Workspace root last handed to nostos-lsp, reused when restarting after a crash. */
    @Volatile
    private var root: NostosFollowedDirectory? = null

    /** The path of [root] as the server was told it. */
    private val lastLspRoot: String? get() = root?.path

    var diagnosticsListener: ((PublishDiagnosticsParams) -> Unit)? = null
        set(value) {
            field = value
            session?.client?.diagnosticsHandler = value
        }

    /**
     * Starts the language server if it is stopped. Does nothing while it is
     * running, starting or waiting to be restarted after a crash, nor once
     * automatic restarts have been given up. The annotator calls this on every
     * pass, so it must not bypass the restart delays.
     *
     * Blocks on the initialise handshake, so call it off the EDT.
     *
     * @param notifyIfMissing when true, a warning notification is shown if nostos
     *   or nostos-lsp cannot be located. Callers pass false for projects without
     *   Nostos files to avoid pestering unrelated projects.
     * @param lspRoot the workspace root to hand to nostos-lsp (the directory
     *   containing nostos.toml). When null, the previous root is reused, or the
     *   root is looked up from the project's manifests.
     */
    fun startIfNeeded(notifyIfMissing: Boolean = true, lspRoot: String? = null) {
        val attempt = synchronized(lock) {
            if (state != State.STOPPED) return
            beginStart()
        }
        launch(attempt, notifyIfMissing, lspRoot)
    }

    /** Claims the right to start a server. Call with [lock] held. */
    private fun beginStart(): Int {
        state = State.STARTING
        return ++generation
    }

    /** Returns to [State.STOPPED] when a start was given up before any process was spawned. */
    private fun abandonStart(attempt: Int) = synchronized(lock) {
        if (generation == attempt) state = State.STOPPED
    }

    /**
     * Runs the start sequence for [attempt]. Non-cancellable, because an
     * annotator pass cancelled by typing must not count as a failed start.
     */
    private fun launch(attempt: Int, notifyIfMissing: Boolean, lspRoot: String?) {
        ProgressManager.getInstance().executeNonCancelableSection {
            var process: Process? = null
            try {
                val lspPath = findUsableLsp(notifyIfMissing)
                if (lspPath == null) {
                    abandonStart(attempt)
                    return@executeNonCancelableSection
                }
                val rootDir = lspRoot ?: root?.currentPath?.takeIf { File(it).isDirectory } ?: lookUpLspRoot()
                if (!claimRoot(attempt, rootDir)) return@executeNonCancelableSection
                log.info("Starting nostos-lsp: $lspPath (root: $rootDir)")
                process = ProcessBuilder(lspPath)
                    .directory(File(rootDir ?: "."))
                    .redirectErrorStream(false)
                    .start()
                connect(attempt, process, rootDir)
            } catch (e: Exception) {
                process?.destroyForcibly()
                recoverFromCrash(attempt, "nostos-lsp failed to start", e)
            }
        }
    }

    /** Puts an already running [process] into service as the language server, rooted at [rootDir]. */
    @TestOnly
    internal fun startWith(process: Process, rootDir: String) {
        val attempt = synchronized(lock) { beginStart() }
        if (!claimRoot(attempt, rootDir)) return
        connect(attempt, process, rootDir)
    }

    /**
     * Records [rootDir] as the workspace root, unless [attempt] was superseded
     * meanwhile. A superseded start must not overwrite the root of a newer one.
     */
    private fun claimRoot(attempt: Int, rootDir: String?): Boolean {
        val directory = rootDir?.let { NostosFollowedDirectory(it) }
        return synchronized(lock) {
            (generation == attempt).also { if (it) root = directory }
        }
    }

    /** Finds the workspace root from the manifests currently on disk. */
    private fun lookUpLspRoot(): String? = NostosProjectRoot.lookUp(project.basePath, root?.currentPath)

    /** Locates nostos-lsp, or returns null (after notifying the user if asked to) when it cannot be used. */
    private fun findUsableLsp(notifyIfMissing: Boolean): String? {
        val lspPath = when (val lookup = resolveLspExecutable()) {
            is LspLookup.Found -> lookup.path
            is LspLookup.LspMissing -> {
                log.info("nostos found in ${lookup.nostosDir}, but no nostos-lsp beside it")
                if (notifyIfMissing) notifyLspMissing(lookup.nostosDir)
                return null
            }
            LspLookup.NostosMissing -> {
                log.info("No nostos installation found; LSP features disabled")
                if (notifyIfMissing) notifyNostosMissing()
                return null
            }
        }

        return if (checkMinimumVersion()) lspPath else null
    }

    /**
     * Performs the LSP handshake with a freshly spawned [process] and puts it
     * into service. Returns quietly when [attempt] was superseded meanwhile.
     */
    private fun connect(attempt: Int, process: Process, rootDir: String?) {
        val lspClient = NostosLspClient(project)
        lspClient.diagnosticsHandler = diagnosticsListener
        val launcher = LSPLauncher.createClientLauncher(lspClient, process.inputStream, process.outputStream)
        val newSession = Session(
            process,
            lspClient,
            launcher.remoteProxy,
            Disposer.newDisposable("NostosLspListeners"),
        )
        val current = synchronized(lock) {
            (generation == attempt).also { if (it) session = newSession }
        }
        if (!current) {
            process.destroyForcibly()
            return
        }

        drainStderr(process)
        launcher.startListening()

        val initParams = InitializeParams().apply {
            // nostos-lsp is single-root, so we hand it one folder. workspaceFolders
            // replaces the deprecated rootUri; the server reads either, preferring
            // rootUri and falling back to the first workspace folder.
            workspaceFolders = rootDir?.let {
                // Same URI spelling as the per-file requests, so a server
                // that prefix-matches document URIs against the root agrees.
                listOf(WorkspaceFolder(NostosLspUri.of(it), File(it).name))
            }
            capabilities = ClientCapabilities().apply {
                textDocument = TextDocumentClientCapabilities().apply {
                    synchronization = SynchronizationCapabilities().apply {
                        this.didSave = true
                        this.willSave = false
                        dynamicRegistration = false
                    }
                    publishDiagnostics = PublishDiagnosticsCapabilities()
                    completion = CompletionCapabilities()
                    signatureHelp = SignatureHelpCapabilities()
                    hover = HoverCapabilities()
                    definition = DefinitionCapabilities()
                    references = ReferencesCapabilities()
                    rename = RenameCapabilities().apply { prepareSupport = true }
                    semanticTokens = SemanticTokensCapabilities().apply {
                        requests = SemanticTokensClientCapabilitiesRequests().apply {
                            full = org.eclipse.lsp4j.jsonrpc.messages.Either.forLeft(true)
                        }
                        tokenTypes = listOf("namespace", "type", "function", "variable", "parameter", "property", "enumMember", "keyword", "string", "number", "operator", "comment", "method", "struct", "enum", "interface", "typeParameter")
                        tokenModifiers = listOf("declaration", "definition")
                        formats = listOf(TokenFormat.Relative)
                    }
                    inlayHint = InlayHintCapabilities()
                }
                workspace = WorkspaceClientCapabilities().apply {
                    didChangeWatchedFiles = DidChangeWatchedFilesCapabilities()
                }
                window = WindowClientCapabilities().apply {
                    workDoneProgress = true
                }
            }
        }

        // A process that dies during the handshake never answers, so wait for
        // whichever comes first.
        val initialisation = newSession.server.initialize(initParams)
        CompletableFuture.anyOf(initialisation, process.onExit()).get(INITIALISE_TIMEOUT_S, TimeUnit.SECONDS)
        if (!initialisation.isDone) {
            throw IOException("nostos-lsp exited with code ${process.exitValue()} during initialisation")
        }
        val capabilities = initialisation.get().capabilities
        log.info("LSP initialized: $capabilities")
        newSession.server.initialized(InitializedParams())

        synchronized(lock) {
            if (generation != attempt) return
            incrementalSync = isIncrementalSync(capabilities?.textDocumentSync)
            setupListeners(newSession.listeners)
            state = State.RUNNING
        }
        process.onExit().thenAcceptAsync(
            { recoverFromCrash(attempt, "nostos-lsp exited unexpectedly with code ${it.exitValue()}") },
            AppExecutorUtil.getAppExecutorService(),
        )
        // The listeners were not there to notice a rename during the start.
        root?.newPath?.let {
            restartInBackground(it)
            return
        }
        notifyOpenFiles()
    }

    /**
     * Cleans up after the server of [attempt] died or failed to start, and
     * schedules a new start unless it has crashed too often. Does nothing when
     * the server was stopped deliberately.
     */
    private fun recoverFromCrash(attempt: Int, reason: String, cause: Exception? = null) {
        val dead: Session?
        val delayMs: Long?
        val wasRunning: Boolean
        synchronized(lock) {
            if (generation != attempt) return
            wasRunning = isRunning
            dead = detach()
            delayMs = restartPolicy.nextDelayMs(TimeUnit.NANOSECONDS.toMillis(System.nanoTime()))
            if (delayMs == null) {
                state = State.FAILED
            } else {
                state = State.RESTARTING
                val expected = generation
                pendingRestart = AppExecutorUtil.getAppScheduledExecutorService()
                    .schedule({ startAfterCrash(expected) }, delayMs, TimeUnit.MILLISECONDS)
            }
        }
        val outcome = if (delayMs == null) "giving up" else "restarting in $delayMs ms"
        log.warn("$reason, $outcome", cause)

        dead?.let {
            close(it, graceful = false)
            // A server that never got into service has not reported anything.
            if (wasRunning) clearServerResults(it)
        }
        if (delayMs == null) notifyGaveUp()
    }

    private fun startAfterCrash(expected: Int) {
        val attempt = synchronized(lock) {
            if (state != State.RESTARTING || generation != expected) return
            pendingRestart = null
            beginStart()
        }
        launch(attempt, notifyIfMissing = true, lspRoot = null)
    }

    /** Removes what a [closed] server reported, so the editor does not show stale errors and badges. */
    private fun clearServerResults(closed: Session) {
        if (project.isDisposed) return
        // Cleared here rather than on the EDT, where a modal dialog could delay
        // it until after the next server has published fresh diagnostics.
        NostosDiagnosticsCache.getInstance(project).cache.clear()
        closed.client.applyFileStatuses(emptyList())
        ApplicationManager.getApplication().invokeLater({
            DaemonCodeAnalyzer.getInstance(project).restart("Nostos LSP stopped")
        }, project.disposed)
    }

    /** Registers the editor and VFS listeners that feed the server, all bound to [disposable]. */
    private fun setupListeners(disposable: Disposable) {
        Disposer.register(this, disposable)

        val connection = project.messageBus.connect(disposable)
        connection.subscribe(FileEditorManagerListener.FILE_EDITOR_MANAGER, object : FileEditorManagerListener {
            override fun fileOpened(source: FileEditorManager, file: VirtualFile) {
                if (file.fileType == NostosFileType) {
                    didOpen(file)
                }
            }

            override fun fileClosed(source: FileEditorManager, file: VirtualFile) {
                if (file.fileType == NostosFileType) {
                    didClose(file)
                }
            }
        })

        EditorFactory.getInstance().eventMulticaster.addDocumentListener(object : DocumentListener {
            override fun documentChanged(event: DocumentEvent) {
                if (!isRunning) return
                val file = FileDocumentManager.getInstance().getFile(event.document) ?: return
                if (file.fileType != NostosFileType) return
                // Record the edit and debounce; flush sends one didChange per
                // quiet window. didChange's own openFiles guard filters out
                // files this server doesn't own.
                if (incrementalSync) {
                    // Capture the ranged edit now (cheap); the range arithmetic
                    // needs this event's old/new fragments.
                    pendingIncremental.merge(file, listOf(incrementalChange(event))) { old, new -> old + new }
                } else {
                    pendingFullText[file] = event.document
                }
                changeDebounce.cancelAllRequests()
                changeDebounce.addRequest(::flushPendingChanges, CHANGE_DEBOUNCE_MS)
            }
        }, disposable)

        // Report on-disk changes to .nos files that are not open in an editor.
        // Editors are covered by didChange above; this catches external edits,
        // VCS operations, and changes to files the user never opened. An open
        // file that changes path is closed under the old URI and reopened under
        // the new one, since a document cannot change URI in LSP.
        val appConnection = ApplicationManager.getApplication().messageBus.connect(disposable)
        appConnection.subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
            override fun after(events: List<VFileEvent>) {
                if (!isRunning) return
                // The server only learns the path of the workspace root when it starts
                val root = lastLspRoot?.trimEnd('/')
                val newRoot = root?.let { relocatedRoot(it, events) }
                if (newRoot != root) {
                    restartInBackground(newRoot)
                    return
                }
                val relocated = closeRelocatedFiles()
                val fileEvents = (relocated + events.flatMap { pathChanges(it, ::isUnderWorkspaceRoot) })
                    .distinct()
                    .mapNotNull { (path, type) -> watchedFileEvent(path, type) }
                if (fileEvents.isNotEmpty()) {
                    server?.workspaceService?.didChangeWatchedFiles(DidChangeWatchedFilesParams(fileEvents))
                }
                if (relocated.isNotEmpty()) notifyOpenFiles()
            }
        })
    }

    /**
     * Closes every open file whose path has changed, and returns the path
     * changes this amounts to. Also covers files below a renamed or moved
     * directory, for which the VFS only reports the directory.
     */
    private fun closeRelocatedFiles(): List<Pair<String, FileChangeType>> =
        openFiles.relocated().flatMap { file ->
            val oldPath = openFiles.pathOf(file) ?: return@flatMap emptyList()
            didClose(file)
            NostosDiagnosticsCache.getInstance(project).cache.remove(NostosLspUri.of(oldPath))
            listOf(oldPath to FileChangeType.Deleted, file.path to FileChangeType.Created)
        }

    /**
     * Builds the LSP [FileEvent] for a change to [path], or null when it is
     * irrelevant (outside this project's workspace root, or a file already
     * tracked as open and therefore handled by didChange).
     *
     * The VFS_CHANGES listener is application-wide, so without the root check a
     * project's server would be told about .nos changes in every other open
     * project too.
     */
    private fun watchedFileEvent(path: String, type: FileChangeType): FileEvent? {
        if (!isUnderWorkspaceRoot(path)) return null
        if (openFiles.containsPath(path)) return null
        return FileEvent(NostosLspUri.of(path), type)
    }

    /** True when [filePath] lives inside the workspace root handed to nostos-lsp. */
    private fun isUnderWorkspaceRoot(filePath: String): Boolean {
        val root = (lastLspRoot ?: project.basePath)?.trimEnd('/') ?: return false
        return filePath == root || filePath.startsWith("$root/")
    }

    private fun notifyOpenFiles() {
        val fem = FileEditorManager.getInstance(project)
        for (file in fem.openFiles) {
            if (file.fileType == NostosFileType) {
                didOpen(file)
            }
        }
    }

    fun didOpen(file: VirtualFile) {
        if (!isRunning || file in openFiles) return
        // One read action for all of it: no edit can slip in between reading
        // the text and marking the file open. Edits recorded before this point
        // are already part of the text and must not be sent again.
        ApplicationManager.getApplication().runReadAction {
            synchronized(sendLock) { openInServer(file) }
        }
    }

    private fun openInServer(file: VirtualFile) {
        // Without a document the file must stay out of openFiles, or a later
        // didChange/didClose would be sent for a document the server never
        // received a didOpen for.
        val text = FileDocumentManager.getInstance().getDocument(file)?.text
        if (text != null && openFiles.add(file)) {
            val uri = file.toUri()
            pendingFullText.remove(file)
            pendingIncremental.remove(file)
            documentVersions[uri] = 1
            server?.textDocumentService?.didOpen(DidOpenTextDocumentParams(
                TextDocumentItem(uri, "nostos", 1, text)
            ))
        }
    }

    fun didClose(file: VirtualFile) {
        if (!isRunning) return
        val uri = NostosLspUri.of(openFiles.remove(file) ?: return)
        documentVersions.remove(uri)
        pendingFullText.remove(file)
        pendingIncremental.remove(file)
        server?.textDocumentService?.didClose(DidCloseTextDocumentParams(
            TextDocumentIdentifier(uri)
        ))
    }

    /**
     * Sends every document edited since the last flush, as one didChange each.
     * Call it before a request whose answer depends on the latest edits. Must
     * run on the EDT or in a read action, so that no edit is made meanwhile.
     */
    internal fun flushPendingChanges() = synchronized(sendLock) {
        if (pendingIncremental.isNotEmpty()) {
            val snapshot = HashMap(pendingIncremental)
            pendingIncremental.clear()
            for ((file, changes) in snapshot) sendDidChange(file, changes)
        }
        if (pendingFullText.isNotEmpty()) {
            val snapshot = HashMap(pendingFullText)
            pendingFullText.clear()
            for ((file, document) in snapshot) didChange(file, document.text)
        }
    }

    fun didChange(file: VirtualFile, content: String) {
        // Whole-document replacement (full-sync mode, or an explicit caller).
        sendDidChange(file, listOf(TextDocumentContentChangeEvent(content)))
    }

    /**
     * Commits [file]'s current content to the running live system
     * (workspace/executeCommand "nostos.commit"). (DidSave never
     * touches the live system.)
     *
     * Pending debounced edits are flushed firstm so the server
     * commits exactly what the editor shows. The server reports the
     * outcome through window/showMessage, surfaced as a notification.
     */
    fun commitToLive(file: VirtualFile) {
        if (!isRunning) return
        flushPendingChanges()
        executeCommand("nostos.commit", listOf(file.toUri()))
    }

    /** Commits every open document to the running live system ("nostos.commitAll"). */
    fun commitAllToLive() {
        if (!isRunning) return
        flushPendingChanges()
        executeCommand("nostos.commitAll", emptyList())
    }

    /**
     * Sends a workspace/executeCommand request. Returns the future for the
     * server's JSON response (a gson JsonElement for nostos-lsp's commands),
     * or null when the server is not running. The future fails if the server
     * exits before it has answered.
     */
    internal fun executeCommand(command: String, arguments: List<Any>): CompletableFuture<Any?>? {
        if (!isRunning) return null
        val current = session ?: return null
        val response: CompletableFuture<Any?> =
            current.server.workspaceService.executeCommand(ExecuteCommandParams(command, arguments))
        current.process.onExit().thenRun {
            response.completeExceptionally(IOException("The Nostos language server stopped"))
        }
        return response
    }

    private fun sendDidChange(file: VirtualFile, changes: List<TextDocumentContentChangeEvent>) {
        if (!isRunning) return
        val uri = NostosLspUri.of(openFiles.pathOf(file) ?: return)
        // Per-document monotonic version: LSP wants the version to increase per
        // URI, not across all files from one shared counter.
        val nextVersion = documentVersions.merge(uri, 1) { old, _ -> old + 1 } ?: 1
        server?.textDocumentService?.didChange(DidChangeTextDocumentParams(
            VersionedTextDocumentIdentifier(uri, nextVersion),
            changes,
        ))
    }

    /**
     * Builds the LSP ranged change for one [DocumentEvent]. The start position
     * is read from the (new) document at the edit offset — content before the
     * offset is untouched, so its line/column is identical in the pre-edit
     * document the range must describe. The end position is that start plus the
     * shape of the removed text ([DocumentEvent.getOldFragment]).
     */
    private fun incrementalChange(event: DocumentEvent): TextDocumentContentChangeEvent {
        val doc = event.document
        val offset = event.offset
        val startLine = doc.getLineNumber(offset)
        val start = Position(startLine, offset - doc.getLineStartOffset(startLine))
        val range = Range(start, changeEndPosition(start, event.oldFragment))
        return TextDocumentContentChangeEvent(range, event.newFragment.toString())
    }

    private fun isIncrementalSync(
        sync: org.eclipse.lsp4j.jsonrpc.messages.Either<TextDocumentSyncKind, TextDocumentSyncOptions>?,
    ): Boolean = when {
        sync == null -> false
        sync.isLeft -> sync.left == TextDocumentSyncKind.Incremental
        else -> sync.right?.change == TextDocumentSyncKind.Incremental
    }

    val activeServer: LanguageServer? get() = if (isRunning) server else null

    /**
     * The directory nostos writes its caches into: the workspace root handed
     * to nostos-lsp (the nostos.toml directory), falling back to the project
     * base path when no server has run yet. Used by [NostosCachesInvalidator].
     */
    internal val cacheRoot: String? get() = lastLspRoot ?: project.basePath

    /** True once a start has been attempted, so that a manual restart makes sense. */
    internal val canRestart: Boolean get() = lastLspRoot != null

    /**
     * Stops the language server and starts it again, whatever state it is in.
     * Also gives it a fresh set of automatic restarts.
     *
     * Runs synchronously (the start path blocks on initialisation), so callers
     * must invoke this off the EDT, or use [restartInBackground].
     *
     * @param newRoot when non-null, the workspace root to re-root the server at
     *   (used after a nostos.toml is generated in a directory other than the
     *   current root). When null, the root is looked up again, so that a
     *   manifest added, moved or deleted since the last start is respected.
     */
    internal fun restart(newRoot: String? = null) {
        log.info("Restarting nostos-lsp${newRoot?.let { " (root: $it)" } ?: ""}")
        val newDirectory = newRoot?.let { NostosFollowedDirectory(it) }
        val old: Session?
        val attempt: Int
        // Stop and start in one transition, so that a concurrent startIfNeeded
        // cannot get in between and start with the old root.
        synchronized(lock) {
            if (state == State.DISPOSED) return
            old = detach()
            restartPolicy.reset()
            attempt = beginStart()
        }
        old?.let {
            close(it, graceful = true)
            clearServerResults(it)
        }
        launch(attempt, notifyIfMissing = true, lspRoot = newDirectory?.currentPath ?: lookUpLspRoot())
    }

    /** Restarts the server from any thread, with a progress indicator. See [restart] for [newRoot]. */
    internal fun restartInBackground(newRoot: String? = null) {
        val newDirectory = newRoot?.let { NostosFollowedDirectory(it) }
        object : Task.Backgroundable(project, "Restarting Nostos language server", false) {
            override fun run(indicator: ProgressIndicator) = restart(newDirectory?.currentPath)
        }.queue()
    }

    /** Stops the server if running. Exposed for deterministic test teardown. */
    internal fun stop() = stopServer(State.STOPPED)

    private fun stopServer(newState: State) {
        val old = synchronized(lock) {
            restartPolicy.reset()
            detach().also { state = newState }
        }
        old?.let { close(it, graceful = true) }
    }

    /**
     * Takes the current session out of service and resets everything tied to it.
     * Call with [lock] held, set the new [state], and [close] the returned
     * session after releasing the lock.
     */
    private fun detach(): Session? {
        val old = session
        session = null
        generation++
        pendingRestart?.cancel(false)
        pendingRestart = null
        // Only touch the Alarm if it was actually created. Reading the lazy here
        // during disposal would construct it with an already-disposed parent and
        // throw IncorrectOperationException.
        if (changeDebounceLazy.isInitialized()) changeDebounce.cancelAllRequests()
        incrementalSync = false
        openFiles.clear()
        documentVersions.clear()
        pendingFullText.clear()
        pendingIncremental.clear()
        return old
    }

    /** Releases a detached [session]. A [graceful] close asks a live server to shut down first. */
    private fun close(session: Session, graceful: Boolean) {
        Disposer.dispose(session.listeners)
        session.client.diagnosticsHandler = null
        session.client.progressTracker.cancelAll()
        if (graceful && session.process.isAlive) {
            try {
                session.server.shutdown().get(5, TimeUnit.SECONDS)
                session.server.exit()
            } catch (_: Exception) {
                // Best-effort shutdown — process is force-killed below regardless
            }
        }
        session.process.destroyForcibly()
    }

    /**
     * Drains the LSP process's stderr on a pooled thread and forwards it to the
     * log. Without this the OS pipe buffer can fill and block the server, and we
     * would lose any panic or crash output it writes. The loop ends on EOF when
     * the process dies, so it needs no explicit cancellation.
     *
     * Each line is logged at the level the server itself declares, so routine
     * INFO chatter stays out of idea.log's warnings. Lines without a recognised
     * level (panics, crash dumps) are kept at WARN so they stay visible.
     */
    private fun drainStderr(process: Process) {
        ApplicationManager.getApplication().executeOnPooledThread {
            try {
                process.errorStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        val message = "nostos-lsp stderr: $line"
                        when (stderrRouting(line)) {
                            StderrRouting.DEBUG -> log.debug(message)
                            StderrRouting.INFO -> log.info(message)
                            StderrRouting.WARN -> log.warn(message)
                        }
                    }
                }
            } catch (_: IOException) {
                // Stream closed as the process exited — expected on shutdown.
            }
        }
    }

    override fun dispose() {
        stopServer(State.DISPOSED)
        // Drop this project's diagnostics on project close. (Not on a plain
        // stop/restart: the next server publishes fresh diagnostics anyway, and
        // clearing there would race with code that seeds the cache directly.)
        NostosDiagnosticsCache.getInstance(project).cache.clear()
    }

    private fun checkMinimumVersion(): Boolean {
        val settings = NostosAppSettings.getInstance()
        val versionStr = settings.cachedVersion(settings.getEffectiveNostosPath())
            ?: return true // Can't determine version — proceed optimistically

        val version = parseNostosVersion(versionStr)
        if (version != null && version < MIN_VERSION) {
            NotificationGroupManager.getInstance()
                .getNotificationGroup("Nostos")
                .createNotification(
                    "Nostos $versionStr is too old",
                    "The Nostos IntelliJ plugin requires version $MIN_VERSION or later for LSP diagnostics.",
                    NotificationType.WARNING
                )
                .notify(project)
            return false
        }
        return true
    }

    companion object {
        internal val MIN_VERSION = Version(0, 2, 18)

        private const val INITIALISE_TIMEOUT_S = 10L

        /** Quiet window before a burst of edits is flushed to the server. */
        private const val CHANGE_DEBOUNCE_MS = 150

        /**
         * End position of an incremental edit, given its [start] position and
         * the text it removed. Within a single line the column advances by the
         * removed length; across lines it moves down one line per newline and
         * the column becomes the offset within the final removed line. Pure and
         * separated out so the off-by-one-prone arithmetic can be unit-tested.
         */
        internal fun changeEndPosition(start: Position, removed: CharSequence): Position {
            val newlines = removed.count { it == '\n' }
            return if (newlines == 0) {
                Position(start.line, start.character + removed.length)
            } else {
                Position(start.line + newlines, removed.length - (removed.lastIndexOf('\n') + 1))
            }
        }

        private const val NOSTOS_INSTALL_URL = "https://heynostos.tech"

        private val VERSION_PATTERN = Regex("""\d+(?:\.\d+)+""")

        /**
         * Parse the dotted version out of `nostos --version` output. Handles
         * "0.2.17", "nostos 0.2.17", and forms with trailing build metadata
         * such as "nostos 0.2.18 (abcdef0)" by picking the first dotted-number
         * token rather than the last whitespace-separated one.
         */
        internal fun parseNostosVersion(versionOutput: String): Version? {
            val numPart = VERSION_PATTERN.find(versionOutput)?.value ?: return null
            return Version.parseVersion(numPart)
        }

        /** The path of [root] after [events], where it or a directory above it can have been renamed or moved. */
        internal fun relocatedRoot(root: String, events: List<VFileEvent>): String =
            events.fold(root) { path, event ->
                val (oldPath, newPath) = when {
                    event is VFileMoveEvent -> event.oldPath to event.newPath
                    event is VFilePropertyChangeEvent && event.isRename -> event.oldPath to event.newPath
                    else -> return@fold path
                }
                if (path == oldPath || path.startsWith("$oldPath/")) newPath + path.removePrefix(oldPath) else path
            }

        /**
         * The changes to `.nos` files that a VFS event amounts to, as paths. A
         * rename or move is a deletion and a creation. A directory stands for
         * every file below it, except that a deleted one is given itself, since
         * its files are gone. Directories that are not [isRelevant] before or
         * after the change are not searched.
         */
        internal fun pathChanges(
            event: VFileEvent,
            isRelevant: (String) -> Boolean = { true },
        ): List<Pair<String, FileChangeType>> {
            val file = event.file
            if (event is VFileDeleteEvent && file?.isDirectory == true) {
                return listOf(event.path to FileChangeType.Deleted)
            }
            return changedPaths(event, isRelevant).filter { (path, _) -> path.endsWith(".nos") }
        }

        private fun changedPaths(
            event: VFileEvent,
            isRelevant: (String) -> Boolean,
        ): List<Pair<String, FileChangeType>> = when (event) {
            is VFileCreateEvent, is VFileCopyEvent -> {
                val created = if (event is VFileCopyEvent) event.findCreatedFile() else event.file
                if (created?.isDirectory != true) listOf(event.path to FileChangeType.Created)
                else if (isRelevant(event.path)) nosFilesBelow(created).map { it.path to FileChangeType.Created }
                else emptyList()
            }
            is VFileDeleteEvent -> listOf(event.path to FileChangeType.Deleted)
            is VFileContentChangeEvent -> listOf(event.path to FileChangeType.Changed)
            is VFileMoveEvent -> relocation(event.file, event.oldPath, event.newPath, isRelevant)
            is VFilePropertyChangeEvent ->
                if (event.isRename) relocation(event.file, event.oldPath, event.newPath, isRelevant) else emptyList()
            else -> emptyList()
        }

        private fun relocation(
            file: VirtualFile,
            oldPath: String,
            newPath: String,
            isRelevant: (String) -> Boolean,
        ): List<Pair<String, FileChangeType>> {
            val suffixes = when {
                !file.isDirectory -> listOf("")
                isRelevant(oldPath) || isRelevant(newPath) -> nosFilesBelow(file).map { it.path.removePrefix(file.path) }
                else -> emptyList()
            }
            return suffixes.flatMap {
                listOf(oldPath + it to FileChangeType.Deleted, newPath + it to FileChangeType.Created)
            }
        }

        /** The `.nos` files below [directory], leaving out hidden directories such as .git. */
        private fun nosFilesBelow(directory: VirtualFile): List<VirtualFile> {
            val found = mutableListOf<VirtualFile>()
            VfsUtilCore.visitChildrenRecursively(
                directory,
                object : VirtualFileVisitor<Unit>(NO_FOLLOW_SYMLINKS) {
                    override fun visitFile(file: VirtualFile): Boolean {
                        if (!file.isDirectory && file.extension == "nos") found += file
                        return file == directory || !file.name.startsWith(".")
                    }
                },
            )
            return found
        }

        fun getInstance(project: Project): NostosLspServerManager =
            project.getService(NostosLspServerManager::class.java)
    }

    private fun resolveLspExecutable(): LspLookup {
        val settings = NostosAppSettings.getInstance()
        return NostosExecutableResolver(
            effectiveNostosPath = { settings.getEffectiveNostosPath() },
            detectNostos = { settings.cachedDetectNostos() },
            isExecutable = { it.canExecute() },
        ).resolve()
    }

    private fun notifyNostosMissing() {
        nostosNotification(
            "Nostos not found",
            "The Nostos plugin could not find a <code>nostos</code> installation, " +
                "so language server features such as diagnostics are unavailable."
        )
    }

    private fun notifyLspMissing(nostosDir: String) {
        nostosNotification(
            "nostos-lsp not found",
            "Found <code>nostos</code> in $nostosDir, but no <code>nostos-lsp</code> executable " +
                "beside it. Language server features are unavailable until nostos-lsp is installed."
        )
    }

    private fun notifyGaveUp() {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Nostos")
            .createNotification(
                "Nostos language server keeps crashing",
                "It has been stopped after several failed restarts. " +
                    "Diagnostics, completion and navigation are limited until it is restarted.",
                NotificationType.ERROR,
            )
            .addAction(NotificationAction.createSimpleExpiring("Restart") { restartInBackground() })
            .addAction(NotificationAction.createSimple("Show log") { ShowLogAction.showLog() })
            .notify(project)
    }

    private fun nostosNotification(title: String, content: String) {
        NotificationGroupManager.getInstance()
            .getNotificationGroup("Nostos")
            .createNotification(title, content, NotificationType.WARNING)
            .addAction(NotificationAction.createSimple("Configure path…") {
                ShowSettingsUtil.getInstance()
                    .showSettingsDialog(project, NostosSettingsConfigurable::class.java)
            })
            .addAction(NotificationAction.createSimple("Installation instructions") {
                BrowserUtil.browse(NOSTOS_INSTALL_URL)
            })
            .notify(project)
    }

}

private fun VirtualFile.toUri(): String = NostosLspUri.of(this)

/** Matches the level token in an env_logger-formatted line: "[<timestamp> LEVEL target] message". */
private val STDERR_LEVEL_REGEX = Regex("""^\[\S+ +(TRACE|DEBUG|INFO|WARN|ERROR) """)

/** The log level nostos-lsp declared for a stderr [line], or null when the line has none. */
internal fun stderrLevel(line: String): String? = STDERR_LEVEL_REGEX.find(line)?.groupValues?.get(1)

/** How one line of nostos-lsp's stderr should be logged in idea.log. */
internal enum class StderrRouting { DEBUG, INFO, WARN }

/**
 * Classifies one line of nostos-lsp's stderr:
 *
 * - env_logger-formatted lines follow their own level token
 *   (TRACE/DEBUG → DEBUG, INFO → INFO, WARN/ERROR → WARN);
 * - the engine's informal progress prints ("LSP: …") carry no level token but
 *   are routine, so they go to INFO;
 * - anything else (panics, crash dumps) must stay visible: WARN.
 *
 * TODO: Remove the "LSP: " prefix rule once the engine routes those prints
 *  through the logging framework instead of raw eprintln.
 */
internal fun stderrRouting(line: String): StderrRouting = when (stderrLevel(line)) {
    "TRACE", "DEBUG" -> StderrRouting.DEBUG
    "INFO" -> StderrRouting.INFO
    null -> if (line.startsWith("LSP: ")) StderrRouting.INFO else StderrRouting.WARN
    else -> StderrRouting.WARN
}
