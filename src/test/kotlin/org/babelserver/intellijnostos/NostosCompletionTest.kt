package org.babelserver.intellijnostos

import com.intellij.codeInsight.completion.CompletionConfidenceEP
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import com.intellij.util.ThreeState

class NostosCompletionTest : BasePlatformTestCase() {

    override fun getTestDataPath(): String = "src/test/testData"

    fun testKeywordCompletion() {
        myFixture.configureByText("test.nos", "f<caret>")
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "for", "false", "finally", "from")
    }

    fun testKeywordCompletionMatch() {
        myFixture.configureByText("test.nos", "sp<caret>")
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "spawn", "spawn_link", "spawn_monitor")
        assertDoesntContain(texts, "if", "for")
    }

    fun testAllKeywordsPresent() {
        myFixture.configureByText("test.nos", "<caret>")
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        // Declarations
        assertContainsElements(texts, "type", "trait", "module", "var", "const")
        // Control flow
        assertContainsElements(texts, "if", "match", "for", "while", "return")
        // Error handling
        assertContainsElements(texts, "try", "catch", "finally")
        // Concurrency
        assertContainsElements(texts, "spawn", "receive")
        // Literals
        assertContainsElements(texts, "true", "false", "self")
    }

    fun testKeywordInsertsSuffix() {
        myFixture.configureByText("test.nos", "mva<caret>")
        myFixture.completeBasic()
        // After inserting "mvar", a space should follow
        myFixture.checkResult("mvar ")
    }

    // ==================== Comments and strings ====================

    private val inText = listOf(
        "# A position.<caret>",
        "# A position.<caret>\nx = 1",
        "x = 1 # A position f<caret>",
        "#* A position.<caret> *#",
        "#* A\nposition.<caret>\n*#",
        "x = \"Found it.<caret>\"",
        "x = 'Found it.<caret>'",
        "x = \"\nFound\nf<caret>\n\"",
        "x = \"\${y} f<caret>\"",
    )

    private val inCode = listOf(
        "x = y.<caret>",
        "x = f<caret>",
        "x = \"a\".<caret>",
        "x = \"\${y.<caret>}\"",
        "x = \"\${f<caret>} a\"",
        "# A position.\nf<caret>",
        "# A position.\n    <caret>\n",
        "#* A position *# f<caret>",
    )

    private fun skipsAutoPopup(text: String): Boolean {
        val file = myFixture.configureByText("test.nos", text)
        val offset = myFixture.caretOffset
        val element = file.findElementAt(maxOf(0, offset - 1))!!
        return CompletionConfidenceEP.forLanguage(NostosLanguage)
            .map { it.shouldSkipAutopopup(myFixture.editor, element, file, offset) }
            .firstOrNull { it != ThreeState.UNSURE } == ThreeState.YES
    }

    fun testListDoesNotOpenByItselfInCommentsAndStrings() {
        for (text in inText) assertTrue(text, skipsAutoPopup(text))
    }

    fun testListOpensByItselfInCode() {
        for (text in inCode) assertFalse(text, skipsAutoPopup(text))
    }

    fun testNoKeywordsInCommentsAndStrings() {
        for (text in listOf("# A <caret>", "#* A <caret> *#", "x = \"A <caret>\"", "x = \"\${y} <caret>\"")) {
            myFixture.configureByText("test.nos", text)
            myFixture.completeBasic()
            assertDoesntContain(myFixture.lookupElementStrings.orEmpty(), "for", "if", "match")
        }
    }

    fun testKeywordsInInterpolation() {
        myFixture.configureByText("test.nos", "x = \"A \${<caret>}\"")
        myFixture.completeBasic()
        assertContainsElements(myFixture.lookupElementStrings.orEmpty(), "if", "match")
    }

    // ==================== Symbol Completion ====================

    fun testFunctionCompletion() {
        myFixture.configureByText("test.nos", """
            helper(x: Int) -> Int = x + 1
            helpText() -> String = "hi"
            result = hel<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "helper", "helpText")
    }

    fun testBareFunctionCompletion() {
        myFixture.configureByText("test.nos", """
            double(n) = n * 2
            doubly(n) = n * 4
            result = dou<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "double", "doubly")
    }

    fun testVariableCompletion() {
        myFixture.configureByText("test.nos", """
            var counter = 0
            var countdown = 10
            result = cou<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "counter", "countdown")
    }

    fun testConstantCompletion() {
        myFixture.configureByText("test.nos", """
            const max_size = 100
            const max_value = 255
            result = max<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "max_size", "max_value")
    }

    fun testParameterCompletion() {
        myFixture.configureByText("test.nos", """
            compute(value: Int, valid: Bool) -> Int = val<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "value", "valid")
    }

    fun testTypeCompletion() {
        myFixture.configureByText("test.nos", """
            type Colour = Red | Green | Blue
            type Collection = Empty | Single
            paint(c: Col<caret>)
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "Colour", "Collection")
    }

    fun testTraitCompletion() {
        myFixture.configureByText("test.nos", """
            trait Printable
                show(self) -> String
            end
            trait Provable
                prove(self) -> Bool
            end
            display(p: Pr<caret>)
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "Printable", "Provable")
    }

    fun testCrossFileCompletion() {
        myFixture.configureByText("helpers.nos", """
            helper() -> Int = 42
            helpFormat() -> String = "fmt"
        """.trimIndent())
        myFixture.configureByText("main.nos", """
            use helpers.{helper, helpFormat}
            result = hel<caret>
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "helper", "helpFormat")
    }

    fun testCompletionLeavesOutPrivateNames() {
        myFixture.addFileToProject("helpers.nos", "pub helpOne() = 1\npub helpTwo() = 2\nhelpPrivate() = 3\n")
        myFixture.addFileToProject("others.nos", "pub helpOther() = 1\n")
        myFixture.configureByText("main.nos", "use helpers.*\nresult = help<caret>")
        val texts = myFixture.completeBasic().map { it.lookupString }
        assertContainsElements(texts, "helpOne", "helpTwo", "helpOther")
        assertDoesntContain(texts, "helpPrivate")
    }

    fun testCompletionUsesAliases() {
        myFixture.addFileToProject("helpers.nos", "pub helper() = 1\n")
        myFixture.configureByText("main.nos", "use helpers.{helper as assistOne}\nassistTwo() = 2\nresult = assist<caret>")
        val texts = myFixture.completeBasic().map { it.lookupString }
        assertContainsElements(texts, "assistOne", "assistTwo")
        assertDoesntContain(texts, "helper")
    }

    fun testTypeCompletionIncludesOnlyTypes() {
        myFixture.addFileToProject("types.nos", "pub type ShapeA = Int\npub type ShapeB = Int\npub type ShapeC = Int\npub shapeUp() = 1\n")
        myFixture.configureByText("main.nos", "use types.{ShapeA, ShapeB}\ndraw(s: Shape<caret>) = 0")
        val texts = myFixture.completeBasic().map { it.lookupString }
        assertSameElements(texts, "ShapeA", "ShapeB", "ShapeC")
    }

    fun testQualifiedTypeCompletion() {
        myFixture.addFileToProject("types.nos", "pub type ShapeA = Int\npub type ShapeB = Int\n")
        myFixture.configureByText("main.nos", "type ShapeOwn = Int\ndraw(s: types.Shape<caret>) = 0")
        val texts = myFixture.completeBasic().map { it.lookupString }
        assertContainsElements(texts, "ShapeA", "ShapeB")
        assertDoesntContain(texts, "ShapeOwn")
    }

    fun testFileLevelDeclarationsAlwaysVisible() {
        myFixture.configureByText("test.nos", """
            result = lat<caret>
            latitude() -> Int = 0
            lateral() -> Int = 1
        """.trimIndent())
        val lookups = myFixture.completeBasic()
        // File-level declarations are visible regardless of position
        assertNotNull("Expected completion results", lookups)
        val texts = lookups.map { it.lookupString }
        assertContainsElements(texts, "latitude", "lateral")
    }

    // ==================== Names that are not imported ====================

    fun testNameIsImportedAtTheTopOfTheFile() = assertCompletes(
        "main() = helpO<caret>",
        "use helpers.{helpOne}\n\nmain() = helpOne<caret>",
    )

    fun testNameIsImportedBelowOtherImports() = assertCompletes(
        "# Main\nuse stdlib.json.*\nuse stdlib.pool.*\n\nmain() = helpO<caret>",
        "# Main\nuse stdlib.json.*\nuse stdlib.pool.*\nuse helpers.{helpOne}\n\nmain() = helpOne<caret>",
    )

    fun testNameIsAddedToAnImportFromTheSameModule() = assertCompletes(
        "use helpers.{helpTwo as two}\nmain() = helpO<caret>",
        "use helpers.{helpTwo as two, helpOne}\nmain() = helpOne<caret>",
    )

    fun testNameIsAddedAfterATrailingComma() = assertCompletes(
        "use helpers.{\n    helpTwo,\n}\nmain() = helpO<caret>",
        "use helpers.{\n    helpTwo, helpOne\n}\nmain() = helpOne<caret>",
    )

    fun testNameIsImportedFromAFileInASubdirectory() {
        myFixture.addFileToProject("shapes/circle.nos", "pub circumference(r: Int) = r\n")
        assertCompletes(
            "main() = circum<caret>",
            "use shapes.circle.{circumference}\n\nmain() = circumference<caret>",
        )
    }

    fun testConstructorIsImported() = assertCompletes(
        "main() = HelpM<caret>",
        "use helpers.{HelpMade}\n\nmain() = HelpMade<caret>",
    )

    fun testNameThatIsVisibleIsNotOfferedFromAnotherModule() {
        myFixture.addFileToProject("helpers.nos", HELPERS)
        myFixture.configureByText("main.nos", "helpOne() = 0\nmain(helpTwo) = help<caret>")
        val texts = myFixture.completeBasic().map { it.lookupString }
        assertEquals(1, texts.count { it == "helpOne" })
        assertEquals(1, texts.count { it == "helpTwo" })
    }

    fun testNothingIsOfferedInAnImport() = assertCompletes("use other.{helpO<caret>}", "use other.{helpO<caret>}")

    fun testNothingIsOfferedForANewName() = assertCompletes("main(helpO<caret>) = 1", "main(helpO<caret>) = 1")

    fun testNothingIsImportedForAMember() =
        assertCompletes("main() = helpers.x(1).helpO<caret>", "main() = helpers.x(1).helpO<caret>")

    private fun assertCompletes(before: String, after: String) {
        myFixture.addFileToProject("helpers.nos", HELPERS)
        myFixture.configureByText("main.nos", before)
        myFixture.completeBasic()
        myFixture.checkResult(after)
    }

    private companion object {
        const val HELPERS = "pub helpOne() = 1\npub helpTwo() = 2\nhelpPrivate() = 3\npub type T = HelpMade | HelpOther\n"
    }
}
