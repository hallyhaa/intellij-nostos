package org.babelserver.intellijnostos

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosQuoteTypingTest : BasePlatformTestCase() {

    private val quotes = listOf("\"", "'")

    private fun doType(before: String, typed: String, after: String) {
        myFixture.configureByText("test.nos", before)
        myFixture.type(typed)
        myFixture.checkResult(after)
    }

    // ==================== Inserted ====================

    fun testClosingQuoteInEmptyParentheses() {
        for (q in quotes) {
            doType("main() = {\n    throw(<caret>)\n}", q, "main() = {\n    throw($q<caret>$q)\n}")
        }
        doType("main() = {\n    <caret>\n}", "throw(\"", "main() = {\n    throw(\"<caret>\")\n}")
    }

    fun testClosingQuoteWhenNothingFollows() {
        for (q in quotes) {
            doType("x = <caret>", q, "x = $q<caret>$q")
            doType("x = <caret>\ny = 1", q, "x = $q<caret>$q\ny = 1")
            doType("x = [<caret>]", q, "x = [$q<caret>$q]")
            doType("x = f(<caret>, 1)", q, "x = f($q<caret>$q, 1)")
            doType("x = %{<caret>: 1}", q, "x = %{$q<caret>$q: 1}")
            doType("x = <caret> # comment", q, "x = $q<caret>$q # comment")
        }
    }

    fun testClosingQuoteWhenAnotherStringFollowsFurtherDown() {
        for (q in quotes) {
            doType("x = f(<caret>)\ny = \"a\"\nz = 'b'", q, "x = f($q<caret>$q)\ny = \"a\"\nz = 'b'")
        }
        doType("x = f(<caret>)\ny = \"\na\nb\"", "\"", "x = f(\"<caret>\")\ny = \"\na\nb\"")
    }

    fun testClosingQuoteAfterStringOnTheSameLine() {
        doType("x = f(\"a\", <caret>)", "\"", "x = f(\"a\", \"<caret>\")")
        doType("x = \"a\" ++ <caret>", "\"", "x = \"a\" ++ \"<caret>\"")
    }

    fun testClosingQuoteInInterpolation() {
        for (q in quotes) {
            doType("x = \"a \${f(<caret>)} b\"", q, "x = \"a \${f($q<caret>$q)} b\"")
            doType("x = \"a \${<caret>} b\"", q, "x = \"a \${$q<caret>$q} b\"")
        }
    }

    fun testClosingQuoteOnIndentedLineAfterComment() {
        for (q in quotes) {
            doType("# a\n    <caret>\n", q, "# a\n    $q<caret>$q\n")
            doType("#* a *#\n    <caret>\n", q, "#* a *#\n    $q<caret>$q\n")
        }
    }

    // ==================== Not inserted ====================

    fun testNoClosingQuoteBeforeValue() {
        for (q in quotes) {
            doType("x = <caret>abc", q, "x = $q<caret>abc")
            doType("x = <caret>(1)", q, "x = $q<caret>(1)")
        }
    }

    fun testNoClosingQuoteInString() {
        doType("x = \"a <caret> b\"", "'", "x = \"a '<caret> b\"")
        doType("x = \"\na <caret>\nb\"", "'", "x = \"\na '<caret>\nb\"")
        doType("x = \"\${y} <caret> b\"", "'", "x = \"\${y} '<caret> b\"")
        doType("x = 'a <caret> b'", "\"", "x = 'a \"<caret> b'")
    }

    fun testNoClosingQuoteInComment() {
        for (q in quotes) {
            doType("# a <caret>", q, "# a $q<caret>")
            doType("# a <caret>\nx = 1", q, "# a $q<caret>\nx = 1")
            doType("#* a <caret> *#", q, "#* a $q<caret> *#")
        }
    }

    fun testNoClosingApostropheAfterName() {
        doType("x = y<caret>", "'", "x = y'<caret>")
    }

    fun testQuoteEndsUnclosedString() {
        doType("x = \"abc<caret>", "\"", "x = \"abc\"<caret>")
    }

    fun testNoClosingQuoteWhenTurnedOff() {
        val settings = CodeInsightSettings.getInstance()
        val before = settings.AUTOINSERT_PAIR_QUOTE
        settings.AUTOINSERT_PAIR_QUOTE = false
        try {
            doType("x = f(<caret>)", "\"", "x = f(\"<caret>)")
        } finally {
            settings.AUTOINSERT_PAIR_QUOTE = before
        }
    }

    // ==================== The closing quote ====================

    fun testTypedClosingQuoteReplacesTheInsertedOne() {
        for (q in quotes) {
            doType("x = f(<caret>)", "${q}ab$q", "x = f(${q}ab$q<caret>)")
            doType("x = f(<caret>)", "$q$q", "x = f($q$q<caret>)")
        }
        doType("x = \"\${y}<caret>\"", "\"", "x = \"\${y}\"<caret>")
    }

    fun testEscapedQuoteIsInserted() {
        doType("x = f(<caret>)", "\"\\\"", "x = f(\"\\\"<caret>\")")
        doType("x = f(<caret>)", "\"\\\"\"", "x = f(\"\\\"\"<caret>)")
    }

    // ==================== Backspace ====================

    fun testBackspaceDeletesBothQuotes() {
        for (q in quotes) {
            doType("x = f($q<caret>$q)", "\b", "x = f(<caret>)")
        }
    }

    fun testBackspaceKeepsOtherQuotes() {
        doType("x = \"a<caret>\"", "\b", "x = \"<caret>\"")
        doType("x = \"\"<caret>", "\b", "x = \"<caret>")
        doType("x = \"'<caret>'\"", "\b", "x = \"<caret>'\"")
        doType("x = \"a\"<caret>\"b\"", "\b", "x = \"a<caret>\"b\"")
    }
}
