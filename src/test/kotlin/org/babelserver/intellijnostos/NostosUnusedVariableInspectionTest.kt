package org.babelserver.intellijnostos

import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosUnusedVariableInspectionTest : BasePlatformTestCase() {

    override fun setUp() {
        super.setUp()
        myFixture.enableInspections(NostosUnusedVariableInspection())
    }

    /** Checks which variables are reported in [code], as `line:name` with the first line as 0. */
    private fun assertUnused(code: String, vararg expected: String) {
        val file = myFixture.configureByText("test.nos", code)
        val document = myFixture.getDocument(file)
        val found = myFixture.doHighlighting()
            .filter { it.description?.endsWith("is never used") == true }
            .sortedBy { it.startOffset }
            .map { "${document.getLineNumber(it.startOffset)}:${it.text}" }
        assertEquals(code, expected.toList(), found)
    }

    private fun assertUnusedInMain(body: String, vararg expected: String) =
        assertUnused("main() = {\n$body\n}", *expected)

    // ==================== Unused ====================

    fun testUnusedVariables() {
        assertUnusedInMain("  x = 1\n  2", "1:x")
        assertUnusedInMain("  x: Int = 1\n  2", "1:x")
        assertUnusedInMain("  var x = 1\n  2", "1:x")
        assertUnusedInMain("  f = () => 1\n  2", "1:f")
        assertUnused("main() = do\n  x = 1\n  2\nend", "1:x")
    }

    fun testUnusedVariableInDestructuring() {
        assertUnusedInMain("  (a, b) = (1, 2)\n  a", "1:b")
        assertUnusedInMain("  (a, b) = (1, 2)\n  b", "1:a")
        assertUnusedInMain("  var (a, b) = (1, 2)\n  a", "1:b")
        assertUnusedInMain("  var (a, b) = (1, 2)\n  b", "1:a")
    }

    fun testAssignmentIsNotUse() {
        assertUnusedInMain("  var x = 1\n  x = 2\n  3", "1:x")
        assertUnusedInMain("  var x = 1\n  if true then x = 2\n  3", "1:x")
    }

    fun testUnusedVariableInNestedBlock() {
        assertUnusedInMain("  g(line => {\n    if a {\n      x = 1\n      y = 2\n      y\n    } else {\n      x = 1\n      x\n    }\n  })", "3:x")
    }

    fun testVariableHiddenByAnotherOne() {
        assertUnusedInMain("  x = 1\n  var x = 2\n  x", "1:x")
        assertUnusedInMain("  x = 1\n  g(x => x)", "1:x")
    }

    fun testFieldWithTheSameNameIsNotUse() {
        assertUnusedInMain("  x = 1\n  p.x", "1:x")
    }

    fun testUnusedVariableInModule() {
        assertUnused("module M\n  f() = {\n    x = 1\n    2\n  }\nend", "2:x")
    }

    // ==================== Used ====================

    fun testUsedVariables() {
        assertUnusedInMain("  x = 1\n  x")
        assertUnusedInMain("  x: Int = 1\n  x")
        assertUnusedInMain("  var x = 1\n  x")
        assertUnusedInMain("  x = 1\n  () => x")
        assertUnusedInMain("  x = p\n  x.name")
        assertUnusedInMain("  var x = 1\n  x = x + 1")
        assertUnusedInMain("  x = [1]\n  x[0] = 2")
        assertUnused("main() = do\n  x = 1\n  x\nend")
    }

    fun testUseInInterpolation() {
        assertUnusedInMain("  x = 1\n  \"a \${x}\"")
    }

    fun testUseAsMethod() {
        assertUnusedInMain("  bump = n => n + 1\n  5.bump()")
    }

    fun testUseInPinPattern() {
        assertUnusedInMain("  x = 1\n  match y {\n    ^x -> 1\n    _ -> 2\n  }")
    }

    fun testFunctionUsedBeforeItIsBound() {
        assertUnusedInMain("  f = () => g()\n  g = () => 1\n  f()")
    }

    // ==================== Never reported ====================

    fun testMvarIsNotReported() {
        assertUnused("mvar count: Int = 0\n\nmain() = {\n  count = 1\n}")
    }

    fun testParametersAndTopLevelNamesAreNotReported() {
        assertUnused("size = 1\n\nmain(x) = {\n  g(y => 1)\n}")
    }

    fun testNameWithUnderscoreIsNotReported() {
        assertUnusedInMain("  _x = 1\n  _ = 2\n  3")
    }

    fun testNothingIsReportedInDefinitionWithSyntaxError() {
        assertUnusedInMain("  x = 1\n  g(x +")
    }
}
