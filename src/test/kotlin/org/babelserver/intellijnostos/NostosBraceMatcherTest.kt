package org.babelserver.intellijnostos

import com.intellij.codeInsight.CodeInsightSettings
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosBraceMatcherTest : BasePlatformTestCase() {

    private fun doMatchBrace(before: String, after: String) {
        myFixture.configureByText("test.nos", before)
        myFixture.performEditorAction("EditorMatchBrace")
        myFixture.checkResult(after)
    }

    // ==================== Parentheses ====================

    fun testMatchParenForward() {
        doMatchBrace("foo<caret>(x, y)", "foo(x, y)<caret>")
    }

    fun testMatchParenBackward() {
        doMatchBrace("foo(x, y<caret>)", "foo<caret>(x, y)")
    }

    // ==================== Square brackets ====================

    fun testMatchBracketForward() {
        doMatchBrace("<caret>[1, 2, 3]", "[1, 2, 3]<caret>")
    }

    fun testMatchBracketBackward() {
        doMatchBrace("[1, 2, 3<caret>]", "<caret>[1, 2, 3]")
    }

    // ==================== Curly braces ====================

    fun testMatchBraceForward() {
        doMatchBrace("spawn <caret>{ worker() }", "spawn { worker() }<caret>")
    }

    fun testMatchBraceBackward() {
        doMatchBrace("spawn { worker() <caret>}", "spawn <caret>{ worker() }")
    }

    // ==================== Map and set braces ====================

    fun testMatchMapBraceForward() {
        doMatchBrace("m = <caret>%{\"a\": 1}", "m = %{\"a\": 1}<caret>")
    }

    fun testMatchMapBraceBackward() {
        doMatchBrace("m = %{\"a\": 1<caret>}", "m = <caret>%{\"a\": 1}")
    }

    fun testMatchSetBraceForward() {
        doMatchBrace("s = <caret>#{1, 2}", "s = #{1, 2}<caret>")
    }

    fun testMatchSetBraceBackward() {
        doMatchBrace("s = #{1, 2<caret>}", "s = <caret>#{1, 2}")
    }

    fun testMatchBlockAroundMapAndSet() {
        doMatchBrace("main() = <caret>{ f(%{1: 2}, #{3}) }", "main() = { f(%{1: 2}, #{3}) }<caret>")
        doMatchBrace("main() = { f(%{1: 2}, #{3}) <caret>}", "main() = <caret>{ f(%{1: 2}, #{3}) }")
    }

    fun testMatchMapAndSetInsideBlock() {
        doMatchBrace("main() = { f(%{1: 2<caret>}, #{3}) }", "main() = { f(<caret>%{1: 2}, #{3}) }")
        doMatchBrace("main() = { f(%{1: 2}, #{3<caret>}) }", "main() = { f(%{1: 2}, <caret>#{3}) }")
    }

    fun testMatchMapAroundSet() {
        doMatchBrace("m = <caret>%{1: #{2}, 3: #{4}}", "m = %{1: #{2}, 3: #{4}}<caret>")
    }

    // ==================== Nested ====================

    fun testMatchNestedParens() {
        doMatchBrace("foo<caret>(bar(x), y)", "foo(bar(x), y)<caret>")
    }

    fun testMatchInnerParen() {
        doMatchBrace("foo(<caret>(x), y)", "foo((x)<caret>, y)")
    }

    // ==================== Automatic closing braces ====================

    private fun doType(before: String, typed: String, after: String) {
        myFixture.configureByText("test.nos", before)
        myFixture.type(typed)
        myFixture.checkResult(after)
    }

    fun testNoClosingParenBeforeCall() {
        doType("main() = {\n    c = <caret>solve(b[1])\n}", "Some(", "main() = {\n    c = Some(<caret>solve(b[1])\n}")
    }

    fun testNoClosingParenBeforeOtherValues() {
        doType("main() = <caret>42", "f(", "main() = f(<caret>42")
        doType("main() = <caret>\"a\"", "f(", "main() = f(<caret>\"a\"")
        doType("main() = <caret>Point(1, 2)", "f(", "main() = f(<caret>Point(1, 2)")
        doType("main() = <caret>[1, 2]", "f(", "main() = f(<caret>[1, 2]")
        doType("main() = <caret>(1, 2)", "f(", "main() = f(<caret>(1, 2)")
    }

    fun testNoClosingBracketBeforeValue() {
        doType("main() = <caret>x", "[", "main() = [<caret>x")
    }

    fun testClosingParenAtEndOfLine() {
        doType("main() = {\n    c = <caret>\n}", "Some(", "main() = {\n    c = Some(<caret>)\n}")
    }

    fun testClosingParenAtEndOfFile() {
        doType("main() = <caret>", "f(", "main() = f(<caret>)")
    }

    fun testClosingParenBeforeSeparatorsAndClosers() {
        doType("main() = f(<caret>, 2)", "g(", "main() = f(g(<caret>), 2)")
        doType("main() = f(<caret>)", "g(", "main() = f(g(<caret>))")
        doType("main() = [<caret>]", "g(", "main() = [g(<caret>)]")
        doType("main() = \"\${<caret>}\"", "g(", "main() = \"\${g(<caret>)}\"")
    }

    fun testClosingBracketAtEndOfFile() {
        doType("main() = <caret>", "[", "main() = [<caret>]")
    }

    private val openingBraces = listOf("{", "%{", "#{")

    fun testClosingBraceInBlock() {
        for (brace in openingBraces) {
            doType("main() = {\n    m = <caret>\n}", brace, "main() = {\n    m = $brace<caret>}\n}")
        }
    }

    fun testClosingBraceAtEndOfFile() {
        for (brace in openingBraces) {
            doType("m = <caret>", brace, "m = $brace<caret>}")
        }
    }

    fun testClosingBraceInOtherBraces() {
        for (outer in openingBraces) {
            for (brace in openingBraces) {
                doType("m = $outer<caret>}", brace, "m = $outer$brace<caret>}}")
            }
        }
    }

    fun testClosingBraceInInterpolation() {
        for (brace in openingBraces) {
            doType("main() = \"\${<caret>}\"", brace, "main() = \"\${$brace<caret>}}\"")
        }
    }

    fun testOneClosingBraceAfterUnclosedDefinition() {
        for (brace in openingBraces) {
            doType("a() = {\n\nb() = <caret>", brace, "a() = {\n\nb() = $brace<caret>}")
        }
    }

    fun testNoClosingBraceBeforeValue() {
        for (brace in openingBraces) {
            doType("main() = {\n    m = <caret>x\n}", brace, "main() = {\n    m = $brace<caret>x\n}")
        }
    }

    fun testNoClosingBraceWhenOneIsAlreadyThere() {
        for (brace in openingBraces) {
            doType("main() = {\n    m = <caret>}\n}", brace, "main() = {\n    m = $brace<caret>}\n}")
        }
    }

    fun testNoClosingBraceInStringOrComment() {
        doType("main() = {\n    \"<caret>\"\n}", "%{", "main() = {\n    \"%{<caret>\"\n}")
        doType("main() = {\n    # a <caret>\n}", "%{", "main() = {\n    # a %{<caret>\n}")
    }

    fun testNoClosingBraceWhenTurnedOff() {
        val settings = CodeInsightSettings.getInstance()
        val before = settings.AUTOINSERT_PAIR_BRACKET
        settings.AUTOINSERT_PAIR_BRACKET = false
        try {
            for (brace in openingBraces) {
                doType("m = <caret>", brace, "m = $brace<caret>")
            }
        } finally {
            settings.AUTOINSERT_PAIR_BRACKET = before
        }
    }

    fun testTypedClosingBraceReplacesTheInsertedOne() {
        for (brace in openingBraces) {
            doType("main() = {\n    m = <caret>\n}", "$brace}", "main() = {\n    m = $brace}<caret>\n}")
        }
    }

    fun testBackspaceDeletesBothBraces() {
        for (brace in openingBraces) {
            val rest = brace.dropLast(1)
            doType("main() = {\n    m = $brace<caret>}\n}", "\b", "main() = {\n    m = $rest<caret>\n}")
        }
    }

    fun testBackspaceKeepsClosingBraceOfUnclosedBlock() {
        for (brace in openingBraces) {
            val rest = brace.dropLast(1)
            doType("main() = {\n    m = $brace<caret>}", "\b", "main() = {\n    m = $rest<caret>}")
        }
    }
}
