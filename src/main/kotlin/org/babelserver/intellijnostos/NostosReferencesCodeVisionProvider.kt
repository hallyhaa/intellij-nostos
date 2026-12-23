package org.babelserver.intellijnostos

import com.intellij.codeInsight.codeVision.CodeVisionAnchorKind
import com.intellij.codeInsight.codeVision.CodeVisionRelativeOrdering
import com.intellij.codeInsight.codeVision.ui.model.TextCodeVisionEntry
import com.intellij.codeInsight.hints.codeVision.DaemonBoundCodeVisionProvider
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.project.DumbService
import com.intellij.openapi.util.TextRange
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker
import org.babelserver.intellijnostos.lsp.isNostosReplFile
import org.babelserver.intellijnostos.psi.*

/**
 * Shows a "N references" CodeVision hint above each function and type, with the
 * same count as Find Usages.
 *
 * Methods in traits and implementations have no hint, because a call such as
 * `p.show()` cannot be tied to its declaration without the type of `p`.
 */
class NostosReferencesCodeVisionProvider : DaemonBoundCodeVisionProvider {

    override val id: String get() = ID
    override val name: String get() = "Nostos references"
    override val groupId: String get() = ID
    override val relativeOrderings: List<CodeVisionRelativeOrdering> get() = emptyList()
    override val defaultAnchor: CodeVisionAnchorKind get() = CodeVisionAnchorKind.Top

    override fun computeForEditor(editor: Editor, file: PsiFile): List<Pair<TextRange, TextCodeVisionEntry>> {
        if (file.fileType != NostosFileType) return emptyList()
        if (isNostosReplFile(file.virtualFile ?: return emptyList())) return emptyList()
        if (DumbService.isDumb(file.project)) return emptyList()

        val document = editor.document
        return declarationsIn(file).mapNotNull { declaration ->
            val nameOffset = declaration.textOffset
            if (nameOffset > document.textLength) return@mapNotNull null
            val count = referenceCount(declaration)
            val title = if (count == 1) "1 reference" else "$count references"
            val offset = document.getLineStartOffset(document.getLineNumber(nameOffset))
            TextRange(offset, offset) to TextCodeVisionEntry(title, id)
        }
    }

    /**
     * The functions and types in [module] and the modules inside it. The clauses
     * and overloads of a function share one hint, since a call cannot be tied to
     * one overload without the types of its arguments.
     */
    private fun declarationsIn(module: PsiElement): List<NostosNamedElement> {
        val declarations = module.children.filterIsInstance<NostosNamedElement>()
        return declarations.filter(::hasHint).distinctBy { it.name } +
            declarations.filterIsInstance<NostosModuleDecl>().flatMap(::declarationsIn)
    }

    private fun hasHint(declaration: PsiElement) =
        declaration is NostosFnDecl || declaration is NostosTypeDecl ||
            declaration is NostosReactiveDecl || declaration is NostosTraitDecl

    private fun referenceCount(declaration: PsiElement): Int =
        CachedValuesManager.getCachedValue(declaration) {
            val scope = GlobalSearchScope.projectScope(declaration.project)
            CachedValueProvider.Result.create(
                ReferencesSearch.search(declaration, scope).findAll().size,
                PsiModificationTracker.MODIFICATION_COUNT,
            )
        }

    companion object {
        const val ID = "nostos.references"
    }
}
