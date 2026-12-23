package org.babelserver.intellijnostos

import com.intellij.openapi.application.QueryExecutorBase
import com.intellij.psi.PsiReference
import com.intellij.psi.search.LocalSearchScope
import com.intellij.psi.search.UsageSearchContext
import com.intellij.psi.search.searches.ReferencesSearch
import com.intellij.util.Processor
import org.babelserver.intellijnostos.psi.NostosNamedElement

/**
 * Finds usages through an alias, as `size` after `use shapes.{area as size}`.
 * The platform only looks for the name of the declaration itself.
 */
class NostosAliasReferencesSearcher :
    QueryExecutorBase<PsiReference, ReferencesSearch.SearchParameters>(true) {

    override fun processQuery(
        parameters: ReferencesSearch.SearchParameters,
        consumer: Processor<in PsiReference>,
    ) {
        val target = parameters.elementToSearch
        val name = when (target) {
            is NostosNamedElement -> target.name
            is NostosFile -> target.virtualFile?.nameWithoutExtension
            else -> null
        } ?: return
        val aliases = NostosResolveSupport.importAliases(target.project)[name].orEmpty()
            .filter { it.alias != name && it.resolve().any { found -> NostosOverloads.isSameFunction(found, target) } }
            .distinctBy { it.file to it.alias }
        for (alias in aliases) {
            val scope = parameters.effectiveSearchScope.intersectWith(LocalSearchScope(alias.file))
            parameters.optimizer.searchWord(alias.alias, scope, UsageSearchContext.ANY, true, target)
        }
    }
}
