package org.babelserver.intellijnostos

import com.intellij.extapi.psi.PsiFileBase
import com.intellij.openapi.fileTypes.FileType
import com.intellij.psi.FileViewProvider
import org.babelserver.intellijnostos.psi.NostosFnDecl

class NostosFile(viewProvider: FileViewProvider) : PsiFileBase(viewProvider, NostosLanguage) {

    override fun getFileType(): FileType = NostosFileType
    override fun toString(): String = "Nostos File"

    /** Whether the file can be run on its own: it has a top-level `main` without parameters. */
    fun hasMain(): Boolean =
        findChildrenByClass(NostosFnDecl::class.java).any {
            it.name == "main" && it.paramList == null
        }
}
