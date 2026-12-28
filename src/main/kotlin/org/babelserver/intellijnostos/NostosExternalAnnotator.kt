package org.babelserver.intellijnostos

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.ExternalAnnotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.components.Service
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.Project
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiFile
import org.babelserver.intellijnostos.lsp.NostosCodeActionQuickFix
import org.babelserver.intellijnostos.lsp.NostosLspServerManager
import org.babelserver.intellijnostos.lsp.NostosLspUri
import org.babelserver.intellijnostos.lsp.messageText
import org.eclipse.lsp4j.Diagnostic
import org.eclipse.lsp4j.DiagnosticSeverity
import java.util.concurrent.ConcurrentHashMap

class NostosExternalAnnotator :
    ExternalAnnotator<NostosExternalAnnotator.Info, List<NostosExternalAnnotator.Problem>>() {

    /** A diagnostic from the server, and the fixes that the server offers for it. */
    data class Problem(val diagnostic: Diagnostic, val fixes: List<NostosCodeActionQuickFix>)

    data class Info(
        val filePath: String,
        val fileUri: String,
        val document: Document,
        val project: com.intellij.openapi.project.Project,
        /**
         * Cache contents key. Including this makes `Info.equals` change whenever
         * the LSP cache for this file changes, so IDEA's ExternalToolPass cannot
         * short-circuit `doAnnotate` based on stale equality when diagnostics
         * arrive without an accompanying document edit.
         */
        val diagnosticsKey: Int,
    )

    override fun collectInformation(file: PsiFile, editor: Editor, hasErrors: Boolean): Info? {
        if (file !is NostosFile) return null
        val virtualFile = file.virtualFile ?: return null
        if (org.babelserver.intellijnostos.lsp.isNostosReplFile(virtualFile)) return null
        val uri = NostosLspUri.of(virtualFile)
        val diagnosticsKey = NostosDiagnosticsCache.getInstance(file.project).cache[uri]?.hashCode() ?: 0
        return Info(virtualFile.path, uri, editor.document, file.project, diagnosticsKey)
    }

    override fun doAnnotate(info: Info): List<Problem> {
        val manager = NostosLspServerManager.getInstance(info.project)
        manager.startIfNeeded()
        val diagnostics = NostosDiagnosticsCache.getInstance(info.project).cache[info.fileUri].orEmpty()
        val server = manager.activeServer
        if (server == null || diagnostics.isEmpty()) return diagnostics.map { Problem(it, emptyList()) }
        val fixes = NostosCodeActionQuickFix.request(
            server.textDocumentService, info.fileUri, info.document, diagnostics,
        )
        return diagnostics.zip(fixes, ::Problem)
    }

    override fun apply(file: PsiFile, problems: List<Problem>, holder: AnnotationHolder) {
        val document = file.viewProvider.document ?: return
        for ((diag, fixes) in problems) {
            val startOffset = lspPositionToOffset(document, diag.range.start.line, diag.range.start.character)
            val endOffset = lspPositionToOffset(document, diag.range.end.line, diag.range.end.character)
            if (startOffset < 0 || endOffset < 0) continue

            val range = TextRange(
                startOffset.coerceAtMost(document.textLength),
                endOffset.coerceAtMost(document.textLength).coerceAtLeast(startOffset),
            )
            if (range.isEmpty) continue

            val severity = when (diag.severity) {
                DiagnosticSeverity.Error -> HighlightSeverity.ERROR
                DiagnosticSeverity.Warning -> HighlightSeverity.WARNING
                DiagnosticSeverity.Information -> HighlightSeverity.WEAK_WARNING
                DiagnosticSeverity.Hint -> HighlightSeverity.INFORMATION
                else -> HighlightSeverity.WARNING
            }

            val builder = holder.newAnnotation(severity, diag.messageText ?: continue).range(range)
            fixes.forEach { builder.withFix(it) }
            builder.create()
        }
    }

    private fun lspPositionToOffset(document: Document, line: Int, character: Int): Int {
        if (line < 0 || line >= document.lineCount) return -1
        val lineStart = document.getLineStartOffset(line)
        val lineEnd = document.getLineEndOffset(line)
        // coerceIn, not coerceAtMost: a negative character would otherwise land
        // before the line start (while still >= 0) and mark the wrong range.
        return (lineStart + character).coerceIn(lineStart, lineEnd)
    }

}

/**
 * Per-project store of the diagnostics nostos-lsp last published, keyed by file
 * URI. Project-scoped (not a global object) so two open projects cannot collide
 * on same-named paths, and so the entries can be cleared when this project's
 * server stops. Populated by the diagnostics listener in NostosLspStartupActivity.
 */
@Service(Service.Level.PROJECT)
class NostosDiagnosticsCache {
    val cache = ConcurrentHashMap<String, List<Diagnostic>>()

    companion object {
        fun getInstance(project: Project): NostosDiagnosticsCache =
            project.getService(NostosDiagnosticsCache::class.java)
    }
}
