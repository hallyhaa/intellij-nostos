package org.babelserver.intellijnostos.lsp

import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.project.Project
import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.util.PsiTreeUtil
import org.babelserver.intellijnostos.NostosFileType
import org.babelserver.intellijnostos.NostosMemberReference
import org.babelserver.intellijnostos.NostosModules
import org.babelserver.intellijnostos.NostosNameReference
import org.babelserver.intellijnostos.psi.NostosDotExpr
import org.babelserver.intellijnostos.psi.NostosImplDecl
import org.babelserver.intellijnostos.psi.NostosTraitDecl
import org.eclipse.lsp4j.DefinitionParams
import org.eclipse.lsp4j.Location
import org.eclipse.lsp4j.LocationLink
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.Range
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Fallback for Go to Declaration (Ctrl+B): when the PSI reference at the caret
 * does not resolve, ask nostos-lsp's textDocument/definition instead. This
 * covers what the PSI lookup cannot: the standard library, definitions in
 * `[extensions]` dependencies outside the project, and method calls.
 *
 * The server may answer with any declaration that has the right name, so an
 * answer in the project is only used if the name can refer to it.
 *
 * When the PSI reference resolves, this handler steps aside (returns null), so
 * the existing offline-capable navigation is untouched.
 */
class NostosLspGotoDeclarationHandler : GotoDeclarationHandler {

    private val log = Logger.getInstance(NostosLspGotoDeclarationHandler::class.java)

    override fun getGotoDeclarationTargets(
        sourceElement: PsiElement?,
        offset: Int,
        editor: Editor?,
    ): Array<PsiElement>? {
        val file = sourceElement?.containingFile ?: return null
        if (file.fileType != NostosFileType) return null
        val virtualFile = file.virtualFile ?: return null
        if (isNostosReplFile(virtualFile)) return null

        // Fallback only: with a resolving PSI reference, keep today's behavior.
        val reference = file.findReferenceAt(offset) as? NostosNameReference
        if (reference != null && reference.multiResolve(false).isNotEmpty()) return null

        val project = file.project
        val server = NostosLspServerManager.getInstance(project).activeServer ?: return null
        val document = PsiDocumentManager.getInstance(project).getDocument(file) ?: return null
        if (offset > document.textLength) return null
        val line = document.getLineNumber(offset)
        val position = Position(line, offset - document.getLineStartOffset(line))

        val response = try {
            server.textDocumentService
                .definition(DefinitionParams(TextDocumentIdentifier(NostosLspUri.of(virtualFile)), position))
                .get(DEFINITION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            log.debug("textDocument/definition request failed", e)
            null
        } ?: return null

        val targets = definitionLocations(response)
            .mapNotNull { psiElementAtLocation(project, it) }
            .filter { canReferTo(sourceElement, reference, it) }
        return if (targets.isEmpty()) null else targets.toTypedArray()
    }

    private companion object {
        private const val DEFINITION_TIMEOUT_MS = 1_500L
    }
}

/**
 * Normalises a textDocument/definition response to plain [Location]s: the
 * left side is already locations; the right side (LocationLink, LSP 3.14+)
 * is reduced to its target, preferring the precise selection range.
 */
internal fun definitionLocations(response: Either<List<Location>, List<LocationLink>>?): List<Location> = when {
    response == null -> emptyList()
    response.isLeft -> response.left ?: emptyList()
    else -> (response.right ?: emptyList()).mapNotNull { link ->
        val uri = link.targetUri ?: return@mapNotNull null
        Location(uri, link.targetSelectionRange ?: link.targetRange ?: Range())
    }
}

/**
 * Whether the name at [source] can refer to [target], given that its
 * [reference], if it has one, does not resolve.
 */
internal fun canReferTo(source: PsiElement, reference: NostosNameReference?, target: PsiElement): Boolean {
    val file = source.containingFile
    val targetFile = target as? PsiFile ?: target.containingFile ?: return true
    val targetModule = NostosModules.moduleIdOf(targetFile)
    // Names from other projects and from the standard library need no import that the PSI can see.
    if (targetModule == null || targetModule.root != NostosModules.moduleIdOf(file)?.root) return true
    if (targetModule.path.first() == NostosModules.STDLIB) return true

    // Fields and methods belong to the type of a value, which only the server knows.
    val isMemberOfValue = if (reference != null) {
        reference is NostosMemberReference && !reference.isInModule()
    } else {
        source.parent is NostosDotExpr
    }
    if (isMemberOfValue) return true

    // Trait methods can be called as functions, but are not declared directly in a module.
    val isMethod =
        PsiTreeUtil.getParentOfType(target, NostosImplDecl::class.java, NostosTraitDecl::class.java) != null
    if (reference != null && !isMethod) return false
    return targetFile == file || NostosModules.importsFrom(file, targetFile)
}

/** The PSI element at an LSP [location], or null when it cannot be mapped. */
private fun psiElementAtLocation(project: Project, location: Location): PsiElement? {
    val path = try {
        URI(location.uri).path
    } catch (_: Exception) {
        null
    } ?: return null
    val vfile = LocalFileSystem.getInstance().findFileByPath(path) ?: return null
    val psiFile = PsiManager.getInstance(project).findFile(vfile) ?: return null
    val document = PsiDocumentManager.getInstance(project).getDocument(psiFile) ?: return null
    val start = location.range?.start ?: return psiFile
    if (start.line < 0 || start.line >= document.lineCount) return psiFile
    val offset = (document.getLineStartOffset(start.line) + start.character)
        .coerceAtMost(document.getLineEndOffset(start.line))
    return psiFile.findElementAt(offset) ?: psiFile
}
