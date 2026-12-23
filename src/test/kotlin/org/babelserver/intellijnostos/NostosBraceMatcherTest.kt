package org.babelserver.intellijnostos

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
}
