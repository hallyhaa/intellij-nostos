package org.babelserver.intellijnostos

import com.intellij.lang.annotation.AnnotationHolder
import com.intellij.lang.annotation.Annotator
import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.openapi.project.DumbAware
import com.intellij.psi.PsiElement
import org.babelserver.intellijnostos.psi.NostosLiteralInterpolation

/** Warns about `${...}` that Nostos keeps as text, since it does not hold an expression. */
class NostosLiteralInterpolationAnnotator : Annotator, DumbAware {
    override fun annotate(element: PsiElement, holder: AnnotationHolder) {
        if (element !is NostosLiteralInterpolation) return
        holder.newAnnotation(HighlightSeverity.WARNING, MESSAGE).range(element).create()
    }

    companion object {
        const val MESSAGE =
            "Not a valid expression, so Nostos keeps this as plain text. Write \\\${ if that is what you want."
    }
}
