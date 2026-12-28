package org.babelserver.intellijnostos

import com.intellij.codeInsight.completion.InsertHandler
import com.intellij.codeInsight.completion.InsertionContext
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.psi.PsiFile
import org.babelserver.intellijnostos.psi.NostosTypes
import org.babelserver.intellijnostos.psi.NostosUseDecl

/** Imports [name] from [module] when a suggestion for it is chosen. */
internal class NostosImportInsertHandler(
    private val module: List<String>,
    private val name: String,
) : InsertHandler<LookupElement> {

    override fun handleInsert(context: InsertionContext, item: LookupElement) {
        context.commitDocument()
        val (offset, text) = importIn(context.file)
        context.document.insertString(offset, text)
    }

    /** Where to insert what: in the braces of an import from the same module, or else on a line of its own. */
    private fun importIn(file: PsiFile): Pair<Int, String> {
        val uses = file.children.filterIsInstance<NostosUseDecl>()
        for (use in uses) {
            val path = use.usePath?.let { NostosModules.nameLeaves(it.node) }?.map { it.text }
            val brace = use.node.findChildByType(NostosTypes.LBRACE)
            if (path != module || brace == null) continue
            val names = use.useImportList ?: return brace.textRange.endOffset to name
            return names.textRange.endOffset to if (names.text.endsWith(',')) " $name" else ", $name"
        }
        val line = "use ${module.joinToString(".")}.{$name}"
        return uses.lastOrNull()?.let { it.textRange.endOffset to "\n$line" } ?: (0 to "$line\n\n")
    }
}
