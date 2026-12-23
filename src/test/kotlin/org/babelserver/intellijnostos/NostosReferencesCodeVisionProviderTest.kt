package org.babelserver.intellijnostos

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosReferencesCodeVisionProviderTest : BasePlatformTestCase() {

    fun testCountsLikeFindUsages() {
        myFixture.addFileToProject("a.nos", "pub area(x: Int) = x\n")
        myFixture.addFileToProject("useA.nos", "use a.{area}\nr = area(1)\n")
        myFixture.addFileToProject("useB.nos", "use b.{area as size}\nr = size(1) + size(2)\n")

        assertEquals(
            listOf(0 to "3 references", 1 to "1 reference", 2 to "0 references"),
            hints("b.nos", "pub area(x: Int) = x * x\ntype Box = { width: Int }\nf(b: Box) = 0\n"),
        )
    }

    fun testClausesShareOneHint() =
        assertEquals(listOf(0 to "1 reference"), hints("fib.nos", "fib(0) = 0\nfib(n) = fib(n - 1)\n"))

    fun testMethodsHaveNoHint() =
        assertEquals(listOf(0 to "0 references"), hints("t.nos", "trait Printable\n  show(self) -> String\nend\n"))

    fun testFunctionsInModuleBlocks() =
        assertEquals(listOf(1 to "1 reference"), hints("m.nos", "module M\n  pub one() = 1\nend\nr = M.one()\n"))

    fun testNoHintsInOtherFiles() = assertEmpty(hints("a.txt", "hello"))

    /** The line and the text of each hint. */
    private fun hints(name: String, text: String): List<Pair<Int, String>> {
        val file = myFixture.configureByText(name, text)
        return NostosReferencesCodeVisionProvider().computeForEditor(myFixture.editor, file)
            .map { (range, entry) -> myFixture.editor.document.getLineNumber(range.startOffset) to entry.text }
    }
}
