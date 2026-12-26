package org.babelserver.intellijnostos

import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.PsiPolyVariantReference
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.babelserver.intellijnostos.lsp.canReferTo
import org.babelserver.intellijnostos.psi.NostosBindingDecl
import org.babelserver.intellijnostos.psi.NostosFnDecl
import org.babelserver.intellijnostos.psi.NostosModuleDecl
import org.babelserver.intellijnostos.psi.NostosNamedElement

/** Two modules, `a` and `b`, both have a function `area`. */
class NostosModuleResolveTest : BasePlatformTestCase() {

    private lateinit var a: PsiFile
    private lateinit var b: PsiFile

    override fun setUp() {
        super.setUp()
        a = myFixture.addFileToProject("a.nos", "pub area(x: Int) = x\n")
        b = myFixture.addFileToProject("b.nos", "pub area(x: Int) = x * x\nsecret() = 1\npub type Box = Box(Int)\n")
    }

    // ==================== Imports ====================

    fun testNamedImport() = assertResolvesTo(b, "use b.{area}\nr = ar<caret>ea(2)")

    fun testSingleImport() = assertResolvesTo(b, "use b.area\nr = ar<caret>ea(2)")

    fun testWildcardImport() = assertResolvesTo(b, "use b.*\nr = ar<caret>ea(2)")

    fun testAliasInBraces() = assertResolvesTo(b, "use b.{area as size}\nr = si<caret>ze(2)")

    fun testAliasOfSingleImport() = assertResolvesTo(b, "use b.area as size\nr = si<caret>ze(2)")

    fun testAliasHidesTheOriginalName() = assertUnresolved("use b.{area as size}\nr = ar<caret>ea(2)")

    fun testNameThatIsNotImported() = assertUnresolved("r = ar<caret>ea(2)")

    fun testNameWithOneDeclarationElsewhereIsStillNotImported() = assertUnresolved("r = sec<caret>ret()")

    fun testWildcardLeavesOutPrivateNames() = assertUnresolved("use b.*\nr = sec<caret>ret()")

    fun testWildcardIncludesVariantsOfPublicTypes() = assertResolvesTo(b, "use b.*\nr = Bo<caret>x(2)")

    fun testImportFromTwoModulesGivesBoth() {
        val targets = targetsAtCaret("use a.{area}\nuse b.{area}\nr = ar<caret>ea(2)")
        assertEquals(setOf(a, b), targets.map { it.containingFile }.toSet())
    }

    fun testImportedNamesAreReferences() {
        assertResolvesTo(b, "use b.{ar<caret>ea}")
        assertResolvesTo(b, "use b.ar<caret>ea")
        assertEquals(listOf(b), targetsAtCaret("use <caret>b.{area}"))
    }

    // ==================== Own module ====================

    fun testOwnDeclarationWinsOverImport() {
        val target = targetsAtCaret("use b.*\narea(x: Int) = 0\nr = ar<caret>ea(2)").single()
        assertEquals(myFixture.file, target.containingFile)
    }

    fun testImportedOverloadIsNotHiddenByTheOwnModule() {
        val targets = targetsAtCaret("use b.*\narea(s: String) = 0\nr = ar<caret>ea(2)")
        assertEquals(setOf(myFixture.file, b), targets.map { it.containingFile }.toSet())
    }

    fun testFunctionInAModuleBlockHidesAnyImport() {
        val target = targetsAtCaret("use b.{area}\nmodule M\n  area(s: String) = 0\n  r() = ar<caret>ea(2)\nend").single()
        assertEquals(myFixture.file, target.containingFile)
    }

    fun testOwnModuleBlockWinsOverFile() {
        val target = targetsAtCaret("area(x) = 0\nmodule M\n  area(x) = 1\n  r() = ar<caret>ea(2)\nend").single()
        assertNotNull(PsiTreeUtil.getParentOfType(target, NostosModuleDecl::class.java))
    }

    fun testModuleBlockSeesTheFileAroundIt() {
        val target = targetsAtCaret("helper(x) = 0\nmodule M\n  r() = hel<caret>per(2)\nend").single()
        assertEquals("helper", (target as NostosNamedElement).name)
    }

    fun testNameInModuleBlockIsNotVisibleOutside() =
        assertUnresolved("module M\n  pub inner(x) = 1\nend\nr = inn<caret>er(2)")

    // ==================== Overloads ====================

    fun testOverloadsInOneModuleAreAllTargets() {
        val overloads = "size(x: Int) = x\nsize(s: String) = 1\nsize(x: Int, y: Int) = x\n"
        assertSize(3, targetsAtCaret(overloads + "r = si<caret>ze(2)"))
        myFixture.addFileToProject("sizes.nos", overloads)
        assertSize(3, targetsAtCaret("use sizes.{size}\nr = si<caret>ze(2)"))
        assertSize(3, targetsAtCaret("r = sizes.si<caret>ze(2)"))
    }

    fun testClausesOfOneFunctionAreOneTarget() {
        assertSize(1, targetsAtCaret("fib(0) = 0\nfib(n) = n\nr = fi<caret>b(2)"))
        assertSize(1, targetsAtCaret("fib(0) = 0\nfib(n: Int) = n\nr = fi<caret>b(2)"))
    }

    fun testFindUsagesOfALaterOverloadOrClause() {
        val file = myFixture.addFileToProject(
            "later.nos", "size(x: Int) = x\nsize(s: String) = 1\nfib(0) = 0\nfib(n) = n\nr = size(1) + fib(1)\n"
        )
        val functions = PsiTreeUtil.findChildrenOfType(file, NostosFnDecl::class.java).toList()
        for (function in functions) assertSize(1, myFixture.findUsages(function))
    }

    // ==================== Local names ====================

    fun testBindingInABlockHidesTheModule() =
        assertEquals(0, lineOfTarget("main() = { x = 1; <caret>x }\nx = 2"))

    fun testBindingInADoBlockHidesTheModule() =
        assertEquals(2, lineOfTarget("x = 2\nmain() = do\n  x = 1\n  g(<caret>x)\nend"))

    fun testDestructuredBindingInABlock() =
        assertEquals(2, lineOfTarget("b = 2\nmain() = {\n  (a, b) = (1, 2)\n  a + <caret>b\n}"))

    fun testValueOfABindingSeesTheModule() =
        assertEquals(0, lineOfTarget("x = 2\nmain() = {\n  x = <caret>x + 1\n  x\n}"))

    fun testLambdaCanCallItself() =
        assertEquals(1, lineOfTarget("main() = {\n  loop = n => lo<caret>op(n)\n  loop(1)\n}"))

    fun testAssignmentInAnInnerBlockRefersToTheOuterVariable() =
        assertEquals(1, lineOfTarget("main() = {\n  var x = 1\n  if true then {\n    x = 2\n    <caret>x\n  } else 0\n}"))

    fun testAssignmentToAnMvarIsNotLocal() =
        assertEquals(0, lineOfTarget("mvar x: Int = 1\nmain() = {\n  x = 2\n  <caret>x\n}"))

    fun testMemberOfABindingIsNotLookedUpInAModule() =
        assertUnresolved("main() = {\n  b = 1\n  b.ar<caret>ea()\n}")

    fun testValueOfABindingInADoBlockSeesTheModule() =
        assertEquals(0, lineOfTarget("const k = 2\nmain() = do\n  k = <caret>k + 1\n  k\nend"))

    fun testAssignmentInADoBlockRefersToTheOuterVariable() =
        assertEquals(1, lineOfTarget("main() = {\n  var n = 0\n  while n < 3 do\n    n = n + 1\n    g(<caret>n)\n  end\n}"))

    fun testAssignmentToAnMvarInADoBlockIsNotLocal() =
        assertEquals(0, lineOfTarget("mvar x: Int = 1\nmain() = do\n  x = 2\n  g(<caret>x)\nend"))

    fun testTypedAssignmentToAnMvarIsNotLocal() =
        assertEquals(0, lineOfTarget("mvar x: Int = 1\nmain() = {\n  x: Int = 2\n  <caret>x\n}"))

    fun testTypedBindingInABlockHidesTheModule() =
        assertEquals(2, lineOfTarget("x = 1\nmain() = {\n  x: Int = 2\n  <caret>x\n}"))

    fun testDestructuringDoesNotAssignToAnMvar() =
        assertEquals(2, lineOfTarget("mvar x: Int = 1\nmain() = {\n  (x, y) = (5, 6)\n  <caret>x\n}"))

    fun testAssignmentInAFunctionIsLocalUnlessTheOuterNameIsAVariable() {
        for (function in listOf("f = () =>", "f() =")) {
            val text = "main() = {\n  KEYWORD\n  $function {\n    x = 2\n    <caret>x\n  }\n  f()\n}"
            assertEquals(3, lineOfTarget(text.replace("KEYWORD", "x = 1")))
            assertEquals(1, lineOfTarget(text.replace("KEYWORD", "var x = 1")))
        }
    }

    fun testVarHidesAnEarlierBindingInTheSameBlock() {
        for (first in listOf("x = 1", "var x = 1", "(x, y) = p")) {
            for (second in listOf("var x = 2", "var (x, z) = q")) {
                assertEquals("$first, $second", 2, lineOfTarget("main() = {\n  $first\n  $second\n  <caret>x\n}"))
                assertEquals("$first, $second", 2, lineOfTarget("main() = {\n  $first\n  $second\n  x = 3\n  <caret>x\n}"))
            }
        }
        assertEquals(1, lineOfTarget("main() = {\n  x = 1\n  f = () => <caret>x\n  var x = 2\n  f()\n}"))
        assertEquals(1, lineOfTarget("main() = {\n  x = 1\n  var x = <caret>x + 1\n  x\n}"))
    }

    fun testLambdaInsideTheValueOfABindingSeesTheModule() =
        assertEquals(0, lineOfTarget("const k = 2\nmain() = {\n  k = [1].map(n => n + <caret>k)\n  k\n}"))

    fun testLambdasCanCallEachOther() =
        assertEquals(3, lineOfTarget("odd(n) = 0\nmain() = {\n  even = n => o<caret>dd(n - 1)\n  odd = n => even(n - 1)\n  even(1)\n}"))

    fun testParenthesisedLambdaCanCallItself() =
        assertEquals(2, lineOfTarget("f(n) = 0\nmain() = {\n  f = (n => <caret>f(n - 1))\n  f(1)\n}"))

    fun testLocalFunctionsCanCallLaterOnes() =
        assertEquals(3, lineOfTarget("g() = 0\nmain() = {\n  f() = <caret>g()\n  g() = 1\n  f()\n}"))

    fun testTypedDestructuringBindsEveryName() {
        val text = "mvar a: Int = 1\nb = 1\nmain() = {\n  (a, b): (Int, Int) = p\n  "
        assertEquals(3, lineOfTarget("$text<caret>a\n}"))
        assertEquals(3, lineOfTarget("$text<caret>b\n}"))
    }

    fun testDestructuringInADoBlock() {
        for (pattern in listOf("(x, y)", "{x, y}", "%{\"a\": y}", "[x | y]")) {
            assertEquals(pattern, 2, lineOfTarget("y = 1\nmain() = do\n  $pattern = p\n  g(<caret>y)\nend"))
        }
    }

    fun testDestructuringInALambdaDoesNotAssignToTheOuterVariable() =
        assertEquals(3, lineOfTarget("main() = {\n  var x = 1\n  f = () => {\n    (x, z) = (3, 4)\n    <caret>x\n  }\n  f()\n}"))

    fun testCompletionFollowsTheScopeRules() {
        fun namesAt(text: String): List<String> {
            myFixture.configureByText("main.nos", text)
            val reference = myFixture.file.findReferenceAt(myFixture.caretOffset - 1)!!
            return reference.variants.filterIsInstance<LookupElement>().map { it.lookupString }
        }
        assertContainsElements(namesAt("main() = {\n  even = n => od<caret>\n  odd = n => 1\n  g() = 2\n}"), "even", "odd", "g")
        assertContainsElements(namesAt("main() = {\n  (one, two): (Int, Int) = p\n  tw<caret>\n}"), "one", "two")
        assertDoesntContain(namesAt("main() = {\n  own = ow<caret>\n  later = n => 1\n}"), "own", "later")
    }

    fun testFindUsagesOfABindingInADoBlock() {
        val file = myFixture.addFileToProject("do.nos", "main() = do\n  x = 1\n  g(x) + x\nend\n")
        val binding = PsiTreeUtil.findChildOfType(file, NostosBindingDecl::class.java)!!
        assertSize(2, myFixture.findUsages(binding))
    }

    fun testNamedFieldsAreBound() =
        assertEquals(2, lineOfTarget("q = 1\nmain() = {\n  P(a: q, b: r) = p\n  <caret>q + r\n}"))

    private fun lineOfTarget(text: String): Int {
        val target = targetsAtCaret(text).single()
        return myFixture.editor.document.getLineNumber(target.textOffset)
    }

    // ==================== Qualified names ====================

    fun testQualifiedCall() {
        assertResolvesTo(a, "r = a.ar<caret>ea(2)")
        assertResolvesTo(b, "r = b.ar<caret>ea(2)")
    }

    fun testQualifierIsAReferenceToTheModule() = assertEquals(listOf(b), targetsAtCaret("r = <caret>b.area(2)"))

    fun testQualifiedCallIntoModuleBlock() {
        val target = targetsAtCaret("module M\n  pub inner(x) = 1\nend\nr = M.inn<caret>er(2)").single()
        assertEquals("inner", (target as NostosNamedElement).name)
    }

    fun testQualifiedType() = assertResolvesTo(b, "f(x: b.Bo<caret>x) = 0")

    fun testFileInSubdirectory() {
        val circle = myFixture.addFileToProject("shapes/circle.nos", "pub area(r: Int) = r\n")
        assertResolvesTo(circle, "use shapes.circle.{area}\nr = ar<caret>ea(2)")
        assertResolvesTo(circle, "r = shapes.circle.ar<caret>ea(2)")
        assertResolvesTo(circle, "use shapes.{circle}\nr = circle.ar<caret>ea(2)")
    }

    fun testModulePathStartsAtTheManifest() {
        myFixture.addFileToProject("app/nostos.toml", "")
        val util = myFixture.addFileToProject("app/util.nos", "pub area(r: Int) = r\n")
        val main = myFixture.addFileToProject("app/main.nos", "use util.{area}\nr = area(2)\n")
        myFixture.configureFromExistingVirtualFile(main.virtualFile)
        myFixture.editor.caretModel.moveToOffset(main.text.lastIndexOf("area"))
        assertEquals(util, targetsAtCaret().single().containingFile)
    }

    fun testMemberOfALocalValueIsNotLookedUpInAModule() = assertUnresolved("f(b) = b.ar<caret>ea(2)")

    // ==================== Find Usages ====================

    fun testFindUsagesKeepsModulesApart() {
        myFixture.addFileToProject("useA.nos", "use a.{area}\nr = area(1)\n")
        myFixture.addFileToProject("useB.nos", "use b.*\nr = area(1) + b.area(2)\n")
        myFixture.addFileToProject("neither.nos", "r = area(1)\n")

        assertEquals(listOf("useA.nos", "useA.nos"), filesWithUsagesOf(a))
        assertEquals(listOf("useB.nos", "useB.nos"), filesWithUsagesOf(b))
    }

    fun testFindUsagesIncludesAliases() {
        myFixture.addFileToProject("aliasB.nos", "use b.{area as size}\nr = size(1) + size(2)\n")
        myFixture.addFileToProject("aliasA.nos", "use a.area as size\nr = size(1)\n")

        assertEquals(listOf("aliasA.nos", "aliasA.nos"), filesWithUsagesOf(a))
        assertEquals(listOf("aliasB.nos", "aliasB.nos", "aliasB.nos"), filesWithUsagesOf(b))
    }

    fun testFindUsagesOfModuleIncludesAliases() {
        myFixture.addFileToProject("shapes/circle.nos", "pub area(r: Int) = r\n")
        val main = myFixture.addFileToProject("main.nos", "use shapes.{circle as c}\nr = c.area(1)\n")
        val circle = (main.findReferenceAt(main.text.indexOf("circle")) as PsiPolyVariantReference).resolve()!!
        assertEquals(2, myFixture.findUsages(circle).size)
    }

    fun testRenameKeepsAliases() {
        val user = myFixture.addFileToProject("alias.nos", "use b.{area as size}\nr = size(1) + b.area(2)\n")
        myFixture.renameElement(areaIn(b), "surface")
        assertEquals("use b.{surface as size}\nr = size(1) + b.surface(2)\n", user.text)
    }

    private fun filesWithUsagesOf(file: PsiFile): List<String> =
        myFixture.findUsages(areaIn(file)).map { it.element!!.containingFile.name }.sorted()

    // ==================== Answers from the language server ====================

    fun testServerAnswerInAModuleThatIsNotImportedIsRejected() {
        assertFalse(canReferToAreaInB("r = ar<caret>ea(2)"))
        assertFalse(canReferToAreaInB("use b.{Box}\nr = ar<caret>ea(2)"))
    }

    fun testServerAnswerForAMethodCallIsAccepted() = assertTrue(canReferToAreaInB("f(p) = p.ar<caret>ea()"))

    fun testServerAnswerInAnotherProjectIsAccepted() {
        myFixture.addFileToProject("lib/nostos.toml", "")
        val lib = myFixture.addFileToProject("lib/lib.nos", "pub area(x: Int) = x\n")
        assertTrue(canReferTo("r = ar<caret>ea(2)", areaIn(lib)))
    }

    private fun canReferToAreaInB(text: String) = canReferTo(text, areaIn(b))

    private fun canReferTo(text: String, target: PsiElement): Boolean {
        myFixture.configureByText("main.nos", text)
        val offset = myFixture.caretOffset
        val reference = myFixture.file.findReferenceAt(offset) as? NostosNameReference
        return canReferTo(myFixture.file.findElementAt(offset)!!, reference, target)
    }

    // ==================== Helpers ====================

    private fun areaIn(file: PsiFile): NostosFnDecl =
        PsiTreeUtil.findChildrenOfType(file, NostosFnDecl::class.java).first { (it as NostosNamedElement).name == "area" }

    private fun assertResolvesTo(file: PsiFile, text: String) =
        assertEquals(file, targetsAtCaret(text).single().containingFile)

    private fun assertUnresolved(text: String) = assertEmpty(targetsAtCaret(text))

    private fun targetsAtCaret(text: String): List<PsiElement> {
        myFixture.configureByText("main.nos", text)
        return targetsAtCaret()
    }

    private fun targetsAtCaret(): List<PsiElement> {
        val reference = myFixture.file.findReferenceAt(myFixture.caretOffset)
        assertNotNull("Expected a reference at the caret", reference)
        return (reference as PsiPolyVariantReference).multiResolve(false).mapNotNull { it.element }
    }
}
