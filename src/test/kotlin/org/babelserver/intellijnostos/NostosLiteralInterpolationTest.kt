package org.babelserver.intellijnostos

import com.intellij.lang.annotation.HighlightSeverity
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosLiteralInterpolationTest : BasePlatformTestCase() {

    fun testExpressions() = check("\"\${1 + 1} \${f(\"a\${b}c\")} \${x => x}\"")

    fun testIncompleteExpression() = check("\"sum \${1 + }\"", "\${1 + }")

    fun testErrorInsideCall() =
        check("\"\${s.replace(\"a\", \"\" + ).length()}\"", "\${s.replace(\"a\", \"\" + ).length()}")

    fun testShellSyntax() = check("\"\${HOME:-/tmp} \${name} \${}\"", "\${HOME:-/tmp}", "\${}")

    fun testOnlyTheInnermostIsMarked() = check("\"a\${\"b\${c + }d\"}e\"", "\${c + }")

    fun testLineBreakBeforeTheEnd() = check("\"\${x\n}\"", "\${x\n}")

    fun testEscapedDollar() = check("\"\\\${1 + }\"")

    /** Checks which parts of [string] get a warning, and that there are no errors. */
    private fun check(string: String, vararg marked: String) {
        myFixture.configureByText("test.nos", "main() = $string\n")
        val highlights = myFixture.doHighlighting()
        assertEmpty(highlights.filter { it.severity == HighlightSeverity.ERROR })
        assertEquals(
            marked.toList(),
            highlights.filter { it.description == NostosLiteralInterpolationAnnotator.MESSAGE }.map {
                assertEquals(HighlightSeverity.WARNING, it.severity)
                it.text
            },
        )
    }
}
