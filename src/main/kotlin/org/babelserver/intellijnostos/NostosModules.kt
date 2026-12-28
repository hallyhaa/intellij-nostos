package org.babelserver.intellijnostos

import com.intellij.lang.ASTNode
import com.intellij.openapi.project.Project
import com.intellij.openapi.roots.ProjectRootManager
import com.intellij.openapi.vfs.VfsUtilCore
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.SyntaxTraverser
import com.intellij.psi.tree.TokenSet
import com.intellij.psi.util.PsiTreeUtil
import org.babelserver.intellijnostos.lsp.NostosProjectRoot
import org.babelserver.intellijnostos.psi.*

/**
 * Name lookup by the module rules of Nostos.
 *
 * A module is either a file, named by its path from the project root
 * (`shapes/circle.nos` is `shapes.circle`), or a `module` block inside one. An
 * unqualified name refers to the module it is used in, to a module around that
 * one, or to something imported with `use`. A name that is none of these stays
 * unresolved, even if a declaration elsewhere has the same name.
 */
internal object NostosModules {

    /** A module within the project: the directory its path starts from, and the path. */
    data class ModuleId(val root: VirtualFile, val path: List<String>)

    /** One imported name, or everything that is public in [module] if [name] is null. */
    private class Import(val module: List<String>, val name: String?, val alias: String?) {
        val localName: String? get() = alias ?: name
    }

    /** The import of a name under another one, as in `use shapes.{area as size}`. */
    class ImportAlias(
        private val use: NostosUseDecl,
        private val module: List<String>,
        val name: String,
        val alias: String,
    ) {
        val file: PsiFile get() = use.containingFile

        fun resolve(): List<PsiElement> = findImported(use, module, name, typesOnly = false)
    }

    /**
     * The declarations or modules that the unqualified [name] refers to at
     * [from], leaving out local variables and parameters. There can be more than
     * one, because functions with the same name are overloads if their parameter
     * types differ or they are imported from different modules. An imported
     * function is hidden by one in the file only if that has the same parameter
     * types, but by any in a `module` block.
     */
    fun resolveName(from: PsiElement, name: String, typesOnly: Boolean = false): List<PsiElement> {
        val scopes = enclosingModules(from)
        val own = scopes.firstNotNullOfOrNull { findMembers(it, name, typesOnly).ifEmpty { null } }.orEmpty()
        if (own.any { it !is NostosFnDecl || it.parent !is PsiFile }) return own
        val imported = scopes.firstNotNullOfOrNull { scope ->
            importsIn(scope).flatMap { resolveImport(scope, it, name, typesOnly) }.distinct().ifEmpty { null }
        }.orEmpty()
        if (own.isEmpty()) return imported
        val ownFunctions = own.filterIsInstance<NostosFnDecl>()
        return own + imported.filter { function ->
            function is NostosFnDecl && ownFunctions.none { NostosOverloads.group(listOf(it, function)).size == 1 }
        }
    }

    /**
     * The declarations that can be used without a qualifier at [from], by the
     * name they have there. If a name occurs twice, the first one hides the other.
     */
    fun visibleDeclarations(from: PsiElement, typesOnly: Boolean = false): List<Pair<String, NostosNamedElement>> {
        val scopes = enclosingModules(from)
        val own = scopes.flatMap { declarationsIn(it, typesOnly) }.mapNotNull(::withName)
        val imported = scopes.flatMap { scope ->
            importsIn(scope).flatMap { import ->
                if (import.name == null) {
                    exportedDeclarations(scope, import, typesOnly).mapNotNull(::withName)
                } else {
                    val target = findImported(scope, import.module, import.name, typesOnly).firstOrNull() as? NostosNamedElement
                    listOfNotNull(target?.let { import.localName!! to it })
                }
            }
        }
        return own + imported
    }

    /** The declarations in the module that [qualifier] names at [from], by name. */
    fun declarationsInModule(
        from: PsiElement,
        qualifier: List<String>,
        typesOnly: Boolean,
    ): List<Pair<String, NostosNamedElement>> =
        resolveModule(from, qualifier)?.let { declarationsIn(it, typesOnly) }.orEmpty().mapNotNull(::withName)

    private fun withName(declaration: NostosNamedElement) = declaration.name?.let { it to declaration }

    /** Whether [name] at [from] is an alias from a `use` declaration, not the name of a declaration. */
    fun isImportAlias(from: PsiElement, name: String): Boolean {
        val scopes = enclosingModules(from)
        return scopes.all { findMembers(it, name, typesOnly = false).isEmpty() } &&
            scopes.any { scope -> importsIn(scope).any { it.alias == name } }
    }

    fun importAliasesIn(file: PsiFile): List<ImportAlias> =
        PsiTreeUtil.findChildrenOfType(file, NostosUseDecl::class.java).flatMap { use ->
            parseImports(use).mapNotNull { import ->
                if (import.name == null || import.alias == null) null
                else ImportAlias(use, import.module, import.name, import.alias)
            }
        }

    /** What [name] refers to in the module that [qualifier] names at [from]. */
    fun resolveQualified(
        from: PsiElement,
        qualifier: List<String>,
        name: String,
        typesOnly: Boolean = false,
    ): List<PsiElement> {
        val members = resolveModule(from, qualifier)?.let { findMembers(it, name, typesOnly) }.orEmpty()
        return members.ifEmpty { listOfNotNull(resolveModule(from, qualifier + name)) }
    }

    /** The file or `module` block that [path] names at [from], or null if it is not a module. */
    fun resolveModule(from: PsiElement, path: List<String>): PsiElement? {
        val head = resolveName(from, path.first())
        if (head.any(::isValue)) return null
        head.singleOrNull { isModule(it) }?.let { return submodule(it, path.drop(1)) }
        return findModule(from, path)
    }

    /** The target of a path in a `use` declaration, which is not affected by other imports. */
    fun resolveUsePath(from: PsiElement, path: List<String>): List<PsiElement> =
        findModule(from, path)?.let(::listOf)
            ?: path.dropLast(1).takeIf { it.isNotEmpty() }
                ?.let { findModule(from, it) }
                ?.let { findMembers(it, path.last(), typesOnly = false) }
                .orEmpty()

    /**
     * Whether [name] in [module] is imported at [from] under its own name. This
     * is for modules outside the project, whose declarations have no PSI here.
     */
    fun isImportedFromOutside(from: PsiElement, module: List<String>, name: String): Boolean =
        enclosingModules(from).any { scope ->
            importsIn(scope).any {
                it.module == module && it.alias == null && (it.name == null || it.name == name) &&
                    findModule(scope, module) == null
            }
        }

    /** Whether a file in the project declares a variant called [name]. */
    fun hasVariant(project: Project, name: String): Boolean =
        NostosResolveSupport.moduleFiles(project).values.any { file ->
            PsiTreeUtil.findChildrenOfType(file, NostosTypeVariant::class.java)
                .any { (it as NostosNamedElement).name == name }
        }

    /** What the other files in the project of [from] export, with the module each declaration is in. */
    fun exportsOfOtherFiles(from: PsiElement, typesOnly: Boolean): List<Pair<List<String>, NostosNamedElement>> {
        val own = moduleIdOf(from.containingFile) ?: return emptyList()
        return NostosResolveSupport.moduleFiles(from.project)
            .filterKeys { it.root == own.root && it.path != own.path }
            .flatMap { (id, file) -> declarationsIn(file, typesOnly).filter(::isPublic).map { id.path to it } }
    }

    /** Whether anything in [file] refers to another file, so that it cannot be compiled alone. */
    fun usesOtherFiles(file: PsiFile): Boolean =
        SyntaxTraverser.psiTraverser(file).any { element ->
            element.references.filterIsInstance<NostosNameReference>().any { reference ->
                reference.multiResolve(false).any { it.element?.containingFile != file }
            }
        }

    /** The module that [file] is, or null if it is not a file on disk. */
    fun moduleIdOf(file: PsiFile): ModuleId? =
        file.originalFile.virtualFile?.let { moduleIdOf(file.project, it) }

    fun moduleIdOf(project: Project, file: VirtualFile): ModuleId? {
        val root = moduleRoot(project, file) ?: return null
        val path = VfsUtilCore.getRelativePath(file, root, '/') ?: return null
        return ModuleId(root, path.removeSuffix(".nos").split('/'))
    }

    /** The closest directory with a manifest, or else the source or content root. */
    private fun moduleRoot(project: Project, file: VirtualFile): VirtualFile? {
        val index = ProjectRootManager.getInstance(project).fileIndex
        val contentRoot = index.getContentRootForFile(file)
        var dir = file.parent
        while (dir != null) {
            if (dir.findChild(NostosProjectRoot.MANIFEST_NAME) != null) return dir
            if (dir == contentRoot) break
            dir = dir.parent
        }
        return index.getSourceRootForFile(file) ?: contentRoot ?: file.parent
    }

    /** The modules around [element], innermost first. The last one is the file. */
    private fun enclosingModules(element: PsiElement): List<PsiElement> {
        val result = mutableListOf<PsiElement>()
        var scope: PsiElement? = element
        while (scope != null) {
            if (isModule(scope)) result.add(scope)
            if (scope is PsiFile) break
            scope = scope.parent
        }
        return result
    }

    private fun isModule(element: PsiElement) = element is PsiFile || element is NostosModuleDecl

    private fun isValue(element: PsiElement) =
        element is NostosVarDecl || element is NostosMvarDecl ||
            element is NostosConstDecl || element is NostosBindingDecl

    /** Finds the module [path], first relative to the modules around [from] and then from the project root. */
    private fun findModule(from: PsiElement, path: List<String>): PsiElement? {
        enclosingModules(from).firstNotNullOfOrNull { nestedModule(it, path) }?.let { return it }
        val root = moduleIdOf(from.containingFile)?.root ?: return null
        return findModuleFromRoot(from.project, ModuleId(root, path))
    }

    private fun findModuleFromRoot(project: Project, id: ModuleId): PsiElement? {
        val files = NostosResolveSupport.moduleFiles(project)
        for (length in id.path.size downTo 1) {
            val file = files[ModuleId(id.root, id.path.take(length))] ?: continue
            nestedModule(file, id.path.drop(length))?.let { return it }
        }
        return null
    }

    /** The module [path] below [module], in a `module` block or in a file of its own. */
    private fun submodule(module: PsiElement, path: List<String>): PsiElement? {
        nestedModule(module, path)?.let { return it }
        val id = (module as? PsiFile)?.let(::moduleIdOf) ?: return null
        return findModuleFromRoot(module.project, ModuleId(id.root, id.path + path))
    }

    private fun nestedModule(module: PsiElement, path: List<String>): PsiElement? =
        path.fold(module as PsiElement?) { outer, name ->
            outer?.children?.firstOrNull { it is NostosModuleDecl && (it as NostosNamedElement).name == name }
        }

    /** The declarations directly in [module], with the variants of a type right after the type itself. */
    private fun declarationsIn(module: PsiElement, typesOnly: Boolean): List<NostosNamedElement> =
        module.children.flatMap { child ->
            val variants = (child as? NostosTypeDecl)?.typeBody?.typeVariantList.orEmpty()
            listOfNotNull((child as? NostosNamedElement)?.takeIf { !typesOnly || isType(it) }) +
                variants.filterIsInstance<NostosNamedElement>()
        }

    private fun findMembers(module: PsiElement, name: String, typesOnly: Boolean): List<PsiElement> =
        withName(declarationsIn(module, typesOnly), name)

    /** The first of the [declarations] called [name], or every overload if it is a function. */
    private fun withName(declarations: List<NostosNamedElement>, name: String): List<PsiElement> {
        val named = declarations.filter { it.name == name }
        if (named.firstOrNull() !is NostosFnDecl) return named.take(1)
        return NostosOverloads.group(named.filterIsInstance<NostosFnDecl>()).map { it.first() }
    }

    private fun isType(element: PsiElement) =
        element is NostosTypeDecl || element is NostosTraitDecl || element is NostosReactiveDecl ||
            element is NostosModuleDecl ||
            element is NostosExternDecl && element.node.findChildByType(NostosTypes.TYPE_NAME) != null

    private fun resolveImport(scope: PsiElement, import: Import, name: String, typesOnly: Boolean): List<PsiElement> =
        when {
            import.name == null -> withName(exportedDeclarations(scope, import, typesOnly), name)
            import.localName == name -> findImported(scope, import.module, import.name, typesOnly)
            else -> emptyList()
        }

    private fun findImported(from: PsiElement, module: List<String>, name: String, typesOnly: Boolean): List<PsiElement> =
        findModule(from, module)?.let { findMembers(it, name, typesOnly) }.orEmpty()
            .ifEmpty { listOfNotNull(findModule(from, module + name)) }

    /** What a wildcard import brings in. */
    private fun exportedDeclarations(scope: PsiElement, import: Import, typesOnly: Boolean): List<NostosNamedElement> {
        val module = findModule(scope, import.module) ?: return emptyList()
        // The standard library does not mark everything it exports as public.
        return declarationsIn(module, typesOnly).filter { isPublic(it) || import.module.first() == STDLIB }
    }

    /** An extern declaration cannot be marked as public, and a variant is as public as its type. */
    private fun isPublic(declaration: PsiElement): Boolean {
        val owner = PsiTreeUtil.getParentOfType(declaration, NostosTypeDecl::class.java, false) ?: declaration
        return owner is NostosExternDecl || PsiTreeUtil.getChildOfType(owner, NostosVisibility::class.java) != null
    }

    private fun importsIn(module: PsiElement): List<Import> =
        module.children.filterIsInstance<NostosUseDecl>().flatMap(::parseImports)

    private fun parseImports(use: NostosUseDecl): List<Import> {
        val path = use.usePath?.node?.let(::nameLeaves)?.map { it.text }.orEmpty()
        if (path.isEmpty()) return emptyList()
        if (use.node.findChildByType(NostosTypes.STAR) != null) return listOf(Import(path, null, null))
        if (use.node.findChildByType(NostosTypes.LBRACE) != null) {
            return use.useImportList?.node?.let(::importedNames).orEmpty()
                .map { (name, alias) -> Import(path, name.text, alias?.text) }
        }
        if (path.size < 2) return emptyList()
        val alias = use.node.findChildByType(NAME_TOKENS)?.text
        return listOf(Import(path.dropLast(1), path.last(), alias))
    }

    /** The names in the braces of a `use` declaration, each with its alias if it has one. */
    fun importedNames(list: ASTNode): List<Pair<ASTNode, ASTNode?>> {
        val result = mutableListOf<Pair<ASTNode, ASTNode?>>()
        var afterAs = false
        for (child in list.getChildren(null)) {
            when {
                child.elementType == NostosTypes.AS -> afterAs = true
                !NAME_TOKENS.contains(child.elementType) -> {}
                afterAs -> {
                    result.removeLastOrNull()?.let { result.add(it.first to child) }
                    afterAs = false
                }
                else -> result.add(child to null)
            }
        }
        return result
    }

    fun nameLeaves(node: ASTNode): List<ASTNode> = node.getChildren(NAME_TOKENS).toList()

    const val STDLIB = "stdlib"

    private val NAME_TOKENS = TokenSet.create(
        NostosTypes.IDENTIFIER,
        NostosTypes.FUNCTION_NAME,
        NostosTypes.TYPE_NAME,
        NostosTypes.SELF,
        NostosTypes.SELF_TYPE,
        NostosTypes.TO,
        NostosTypes.FROM,
    )
}
