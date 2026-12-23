package org.babelserver.intellijnostos

import com.intellij.openapi.project.DumbService
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiManager
import com.intellij.psi.search.FileTypeIndex
import com.intellij.psi.search.GlobalSearchScope
import com.intellij.psi.util.CachedValueProvider
import com.intellij.psi.util.CachedValuesManager
import com.intellij.psi.util.PsiModificationTracker

/**
 * Shared support for cross-file reference resolution. Resolving and completion
 * run per highlighting pass and per keystroke, so the project's `.nos` files are
 * looked up once per PSI change instead of once per call.
 */
internal object NostosResolveSupport {

    /** Every `.nos` PSI file in [project], cached until the next PSI modification. */
    fun projectNosFiles(project: Project): List<PsiFile> {
        // FileTypeIndex.getFiles throws IndexNotReadyException while the project
        // is dumb (indexing), and resolve/completion run during indexing. Bail
        // with an empty list instead — references just stay unresolved until
        // indexing finishes. Returning before getCachedValue also avoids caching
        // a transient-empty result that would persist past indexing.
        if (DumbService.isDumb(project)) return emptyList()
        return CachedValuesManager.getManager(project).getCachedValue(project) {
            val psiManager = PsiManager.getInstance(project)
            val files = FileTypeIndex
                .getFiles(NostosFileType, GlobalSearchScope.projectScope(project))
                .mapNotNull { psiManager.findFile(it) }
            CachedValueProvider.Result.create(files, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** Every import with an alias in [project], by the original name, cached like [projectNosFiles]. */
    fun importAliases(project: Project): Map<String, List<NostosModules.ImportAlias>> {
        if (DumbService.isDumb(project)) return emptyMap()
        return CachedValuesManager.getManager(project).getCachedValue(project) {
            val aliases = projectNosFiles(project).flatMap(NostosModules::importAliasesIn).groupBy { it.name }
            CachedValueProvider.Result.create(aliases, PsiModificationTracker.MODIFICATION_COUNT)
        }
    }

    /** The file that each file module in [project] is in, cached like [projectNosFiles]. */
    fun moduleFiles(project: Project): Map<NostosModules.ModuleId, PsiFile> {
        if (DumbService.isDumb(project)) return emptyMap()
        return CachedValuesManager.getManager(project).getCachedValue(project) {
            val files = projectNosFiles(project)
                .mapNotNull { file -> NostosModules.moduleIdOf(file)?.let { it to file } }
                .toMap()
            CachedValueProvider.Result.create(
                files,
                PsiModificationTracker.MODIFICATION_COUNT,
                VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS,
                ProjectRootManager.getInstance(project),
            )
        }
    }
}
