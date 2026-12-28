package org.babelserver.intellijnostos

import com.intellij.util.PlatformIcons
import org.babelserver.intellijnostos.psi.*
import javax.swing.Icon

/** The icon for [declaration] in the completion list. */
internal fun declarationIcon(declaration: NostosNamedElement): Icon? = when (declaration) {
    is NostosFnDecl, is NostosTemplateDecl, is NostosExternDecl -> PlatformIcons.FUNCTION_ICON
    is NostosVarDecl, is NostosMvarDecl, is NostosBindingDecl, is NostosParam -> PlatformIcons.VARIABLE_ICON
    is NostosConstDecl -> PlatformIcons.FIELD_ICON
    is NostosModuleDecl -> PlatformIcons.PACKAGE_ICON
    is NostosTypeVariant -> PlatformIcons.ENUM_ICON
    is NostosTraitDecl -> PlatformIcons.INTERFACE_ICON
    is NostosTypeDecl, is NostosReactiveDecl -> PlatformIcons.CLASS_ICON
    else -> null
}
