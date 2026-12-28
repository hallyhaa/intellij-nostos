package org.babelserver.intellijnostos

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiFileFactory
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.babelserver.intellijnostos.psi.NostosCallExpr
import org.babelserver.intellijnostos.psi.NostosFnDecl
import org.babelserver.intellijnostos.psi.NostosIndexExpr

/** Errors in calls and indexes, which are kept in the syntax tree while they are typed. */
class NostosUnclosedBracketTest : BasePlatformTestCase() {

    private fun parse(code: String): PsiFile =
        PsiFileFactory.getInstance(project).createFileFromText("test.nos", NostosLanguage, code)

    /** Checks the errors in the [body] of a function, as `line:column message`, both from 0. */
    private fun assertErrors(body: String, vararg expected: String): PsiFile {
        val file = parse("$body\n".prependIndent("    ").let { "f() = {\n${it.trimEnd()}\n}\n\nnext() = 1\n" })
        val found = PsiTreeUtil.findChildrenOfType(file, PsiErrorElement::class.java).map { error ->
            val before = file.text.take(error.textRange.startOffset)
            "${before.count { it == '\n' }}:${before.substringAfterLast('\n').length} ${error.errorDescription}"
        }
        assertEquals(body, expected.toList(), found)
        assertEquals(body, listOf("f", "next"), file.children.filterIsInstance<NostosFnDecl>().map { it.name })
        return file
    }

    private fun callsIn(file: PsiFile) = PsiTreeUtil.findChildrenOfType(file, NostosCallExpr::class.java).map { it.text }

    // ==================== Calls ====================

    fun testMissingParenthesisIsReportedAtEndOfLine() {
        assertErrors("g(1, (2, 3)", "1:15 ')' expected")
        assertErrors("g(", "1:6 ')' expected")
        assertErrors("P(1", "1:7 ')' expected")
        assertErrors("p.g(1", "1:9 ')' expected")
        assertErrors("g(h(k(1", "1:11 ')' expected")
    }

    fun testLinesAfterUnclosedCallAreKept() {
        val file = assertErrors("g(1, (2, 3)\nx = 4\nh(x)", "1:15 ')' expected")
        assertEquals(listOf("g(1, (2, 3)", "h(x)"), callsIn(file))
    }

    fun testUnclosedCallInBranch() {
        val file = assertErrors("if a {\n    g(x[0], (0.0,0.0)\n} else if b {\n    h(1)\n}", "2:25 ')' expected")
        assertEquals(listOf("g(x[0], (0.0,0.0)", "h(1)"), callsIn(file))
    }

    fun testUnclosedCallBeforeRestOfStatement() {
        assertErrors("if g(x[0] {\n    1\n} else {\n    2\n}\nh(4)", "1:13 ')' expected")
        assertErrors("if g(x then 1 else 2", "1:10 ')' expected")
    }

    fun testUnexpectedTextInCall() {
        assertErrors("g(1 2, 3)", "1:8 ',' or ')' expected, got '2'")
        assertErrors("g(+)", "1:6 Argument or ')' expected, got '+'")
        assertErrors("g(1, +)", "1:9 Argument expected, got '+'")
        assertErrors("g(1,, 2)\nh(4)", "1:8 Argument expected, got ','")
    }

    fun testTrailingComma() {
        assertErrors("P(1,)")
        assertErrors("g(1,)", "1:7 A trailing comma is not allowed here")
    }

    fun testCompleteCalls() {
        assertErrors("g()")
        assertErrors("g(\n    1,\n    2\n)")
        assertErrors("g(1)(2)")
        assertErrors("g(a: 1, b = 2)")
    }

    // ==================== Indexes ====================

    fun testMissingBracketIsReportedAtEndOfLine() {
        val file = assertErrors("y = x[0\nz = a[b[2]\nh(y)", "1:11 ']' expected", "2:14 ']' expected")
        assertEquals(
            listOf("x[0", "a[b[2]", "b[2]"),
            PsiTreeUtil.findChildrenOfType(file, NostosIndexExpr::class.java).map { it.text },
        )
        assertEquals(listOf("h(y)"), callsIn(file))
    }

    fun testListAfterConditionIsNotAnIndex() {
        assertErrors("if c [] else [1]")
        assertErrors("if c [1 | t] else [1, 2]")
        assertErrors("if c [1..5] else [1]")
    }
}
