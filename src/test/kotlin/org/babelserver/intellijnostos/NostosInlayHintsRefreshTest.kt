package org.babelserver.intellijnostos

import com.intellij.codeInsight.hints.declarative.impl.DeclarativeInlayHintsPassFactory
import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.runReadActionBlocking
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.babelserver.intellijnostos.lsp.refreshAfterDiagnostics

/** The platform skips the hints for a file as long as no PSI has changed since they were last computed. */
class NostosInlayHintsRefreshTest : BasePlatformTestCase() {

    fun testHintsAreComputedAgainWithoutAnEdit() {
        myFixture.configureByText("a.nos", "main() = 1")
        markHintsAsComputed()
        assertFalse(willComputeHints())

        refreshAfterDiagnostics(project)
        assertTrue(willComputeHints())
    }

    fun testHintsInOtherLanguagesAreLeftAlone() {
        myFixture.configureByText("a.txt", "text")
        markHintsAsComputed()

        refreshAfterDiagnostics(project)
        assertFalse(willComputeHints())
    }

    private fun markHintsAsComputed() =
        DeclarativeInlayHintsPassFactory.updateModificationStamp(myFixture.editor, myFixture.file)

    private fun willComputeHints(): Boolean {
        val file = myFixture.file
        val editor = myFixture.editor
        return ApplicationManager.getApplication().executeOnPooledThread<Boolean> {
            runReadActionBlocking { DeclarativeInlayHintsPassFactory().createHighlightingPass(file, editor) != null }
        }.get()
    }
}
