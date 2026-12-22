package org.babelserver.intellijnostos

import com.intellij.openapi.actionSystem.IdeActions
import com.intellij.openapi.command.WriteCommandAction
import com.intellij.psi.codeStyle.CodeStyleManager
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosFormattingTest : BasePlatformTestCase() {

    override fun getTestDataPath(): String = "src/test/testData"

    private fun doFormattingTest(before: String, after: String) {
        myFixture.configureByText("test.nos", before)
        WriteCommandAction.runWriteCommandAction(project) {
            CodeStyleManager.getInstance(project).reformat(myFixture.file)
        }
        myFixture.checkResult(after)
    }

    // ===== Spacing around operators =====

    fun testSpacingAroundBinaryOperators() {
        doFormattingTest(
            "x=1+2*3",
            "x = 1 + 2 * 3"
        )
    }

    fun testSpacingAroundComparisonOperators() {
        doFormattingTest(
            "result=x>=10&&y!=0",
            "result = x >= 10 && y != 0"
        )
    }

    fun testSpacingAroundArrows() {
        doFormattingTest(
            "add(x: Int, y: Int)->Int = x + y",
            "add(x: Int, y: Int) -> Int = x + y"
        )
    }

    fun testSpacingAroundFatArrow() {
        doFormattingTest(
            "mapper = x=>x * 2",
            "mapper = x => x * 2"
        )
    }

    fun testSpacingAroundPipeOperator() {
        doFormattingTest(
            "result = x|>double|>toString",
            "result = x |> double |> toString"
        )
    }

    // ===== No space around dot =====

    fun testNoSpaceAroundDot() {
        doFormattingTest(
            "x . y . z",
            "x.y.z"
        )
    }

    // ===== Comma spacing =====

    fun testCommaSpacing() {
        doFormattingTest(
            "add(x:Int,y:Int) = x + y",
            "add(x: Int, y: Int) = x + y"
        )
    }

    // ===== Colon spacing =====

    fun testColonSpacing() {
        doFormattingTest(
            "var x  :  Int = 42",
            "var x: Int = 42"
        )
    }

    // ===== Unary operators =====

    fun testUnaryMinusNoSpace() {
        doFormattingTest(
            "x = -42",
            "x = -42"
        )
    }

    fun testUnaryBangNoSpace() {
        doFormattingTest(
            "x = !true",
            "x = !true"
        )
    }

    fun testBinaryMinusHasSpaces() {
        doFormattingTest(
            "x = a-b",
            "x = a - b"
        )
    }

    // ===== Keyword spacing =====

    fun testKeywordSpacingAfterKeyword() {
        // Tests that keyword is followed by exactly one space
        doFormattingTest(
            "var  x: Int = 42",
            "var x: Int = 42"
        )
    }

    fun testMatchKeywordSpacing() {
        doFormattingTest(
            "match  x {\n0 -> y,\n}",
            "match x {\n    0 -> y,\n}"
        )
    }

    // ===== Indentation =====

    fun testBlockIndentation() {
        doFormattingTest(
            """{
            |x = 1
            |y = 2
            |}""".trimMargin(),
            """{
            |    x = 1
            |    y = 2
            |}""".trimMargin()
        )
    }

    fun testMatchArmIndentation() {
        doFormattingTest(
            """match x {
            |0 -> "zero",
            |n -> "other",
            |}""".trimMargin(),
            """match x {
            |    0 -> "zero",
            |    n -> "other",
            |}""".trimMargin()
        )
    }

    fun testDeclBodyIndentation() {
        doFormattingTest(
            """add(x, y) =
            |x + y""".trimMargin(),
            """add(x, y) =
            |    x + y""".trimMargin()
        )
    }

    fun testFnDeclBodyIndentation() {
        doFormattingTest(
            """add(x: Int, y: Int) -> Int =
            |x + y""".trimMargin(),
            """add(x: Int, y: Int) -> Int =
            |    x + y""".trimMargin()
        )
    }

    fun testLambdaBodyIndentation() {
        doFormattingTest(
            """x =>
            |x + 1""".trimMargin(),
            """x =>
            |    x + 1""".trimMargin()
        )
    }

    fun testMultilineFnWithCallChain() {
        doFormattingTest(
            """process(items) =
            |items.filter(x =>
            |x > 0
            |)""".trimMargin(),
            """process(items) =
            |    items.filter(x =>
            |        x > 0
            |    )""".trimMargin()
        )
    }

    fun testIfBranchIndentation() {
        doFormattingTest(
            """f(x) = {
            |if x > 0 then
            |x
            |else if x < 0 then
            |-x
            |else {
            |0
            |}
            |}""".trimMargin(),
            """f(x) = {
            |    if x > 0 then
            |        x
            |    else if x < 0 then
            |        -x
            |    else {
            |        0
            |    }
            |}""".trimMargin()
        )
    }

    // ===== Indentation while typing and pasting =====

    /** A function with a mutable local variable, followed by nested blocks. */
    private val nestedBlocks = """
        |first() = {
        |    var pos = (-1, -1)
        |    pos
        |}
        |
        |second(target) = {
        |    input.each(line => {
        |        words = line.split(" ")
        |        if words.last() == target {
        |            match words[2] {
        |                "at" -> println("AT " ++ target) # a comment
        |                "between" -> {<caret>
        |                    println("BETWEEN " ++ target)
        |                    # another comment
        |                }
        |                _ -> println("other")
        |            }
        |        }
        |    })
        |}
    """.trimMargin()

    fun testEnterIndentsInNestedBlock() {
        myFixture.configureByText("test.nos", nestedBlocks)
        myFixture.type('\n')
        assertEquals(20, myFixture.editor.caretModel.visualPosition.column)
    }

    fun testEnterIndentsAfterStatement() {
        myFixture.configureByText("test.nos", "main() = {\n    var x = 1<caret>\n    x\n}")
        myFixture.type("\nfoo")
        myFixture.checkResult("main() = {\n    var x = 1\n    foo\n    x\n}")
    }

    fun testEnterIndentsBelowSyntaxError() {
        myFixture.configureByText("test.nos", "main() = {\n    x = = 1\n    each(y => {<caret>\n        y\n    })\n}")
        myFixture.type("\nfoo")
        myFixture.checkResult("main() = {\n    x = = 1\n    each(y => {\n        foo\n        y\n    })\n}")
    }

    fun testPasteKeepsIndentInNestedBlock() {
        myFixture.configureByText("clip.nos", "<selection>println(\"BETWEEN \" ++ target)</selection>")
        myFixture.performEditorAction(IdeActions.ACTION_COPY)
        myFixture.configureByText("test.nos", nestedBlocks)
        myFixture.type('\n')
        myFixture.performEditorAction(IdeActions.ACTION_PASTE)
        myFixture.checkResult(
            nestedBlocks.replace("<caret>", "\n                    println(\"BETWEEN \" ++ target)")
        )
    }
}
