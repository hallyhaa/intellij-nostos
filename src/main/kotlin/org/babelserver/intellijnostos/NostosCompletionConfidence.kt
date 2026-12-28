package org.babelserver.intellijnostos

import com.intellij.codeInsight.completion.CompletionConfidence
import com.intellij.openapi.editor.Editor
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.util.ThreeState

/** Keeps the completion list from opening by itself in comments and strings, where a full stop is punctuation. */
class NostosCompletionConfidence : CompletionConfidence() {
    override fun shouldSkipAutopopup(
        editor: Editor, contextElement: PsiElement, psiFile: PsiFile, offset: Int,
    ): ThreeState =
        if (NostosQuotePlace.at(editor.document.charsSequence, offset).isInText) ThreeState.YES else ThreeState.UNSURE
}
