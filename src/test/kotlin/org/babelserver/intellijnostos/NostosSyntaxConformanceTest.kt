package org.babelserver.intellijnostos

import com.intellij.psi.PsiDocumentManager
import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.testFramework.LightVirtualFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.babelserver.intellijnostos.lsp.NOSTOS_REPL_FILE
import java.io.File

/** Compares the plugin's parser with the verdicts of Nostos' own parser. */
class NostosSyntaxConformanceTest : BasePlatformTestCase() {

    private class Example(val name: String, val valid: Boolean, val text: String)

    fun testValidFiles() = check(files("valid", valid = true))
    fun testInvalidFiles() = check(files("invalid", valid = false))
    fun testNostosParserTests() = check(snippets("parser_tests.txt"))
    fun testPluginExamples() = check(snippets("plugin_examples.txt"))

    fun testReplAcceptsExpressions() {
        val virtualFile = LightVirtualFile("repl.nos", NostosLanguage, "1 + 2")
        virtualFile.putUserData(NOSTOS_REPL_FILE, true)
        val file = psiManager.findFile(virtualFile)!!
        assertNull(firstError(file))

        val document = file.viewProvider.document!!
        WriteCommandAction.runWriteCommandAction(project) {
            document.setText("x = 5")
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
        assertEquals("x = 5", file.text)
        assertNull(firstError(file))

        WriteCommandAction.runWriteCommandAction(project) {
            document.setText("println(x")
            PsiDocumentManager.getInstance(project).commitDocument(document)
        }
        assertNotNull(firstError(file))
    }

    private fun check(examples: List<Example>) {
        assertFalse(examples.isEmpty())
        val mistakes = examples.mapNotNull { example ->
            val file = PsiFileFactory.getInstance(project).createFileFromText("test.nos", NostosLanguage, example.text)
            val error = firstError(file)
            when {
                example.valid && error != null -> {
                    val line = example.text.take(error.textRange.startOffset).count { it == '\n' } + 1
                    "${example.name}, line $line: ${error.errorDescription}"
                }
                !example.valid && error == null -> "${example.name}: accepted, but Nostos rejects it"
                else -> null
            }
        }
        assertEquals("", mistakes.joinToString("\n"))
    }

    private fun firstError(file: PsiFile): PsiErrorElement? =
        PsiTreeUtil.findChildOfType(file, PsiErrorElement::class.java)

    private fun files(directory: String, valid: Boolean): List<Example> =
        File("$TEST_DATA/$directory").listFiles().orEmpty().sorted().map { Example(it.name, valid, it.readText()) }

    /** Snippets separated by header lines, `### valid name` or `### invalid name`. */
    private fun snippets(fileName: String): List<Example> =
        ("\n" + File("$TEST_DATA/$fileName").readText()).split("\n### ").drop(1).map {
            val (verdict, name) = it.substringBefore('\n').split(' ', limit = 2)
            Example(name, verdict == "valid", it.substringAfter('\n'))
        }

    companion object {
        private const val TEST_DATA = "src/test/testData/nostos"
    }
}
