package org.babelserver.intellijnostos.run

import com.intellij.execution.executors.DefaultRunExecutor
import com.intellij.execution.runners.ExecutionEnvironmentBuilder
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VfsUtil
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.testFramework.HeavyPlatformTestCase
import com.intellij.testFramework.PsiTestUtil

/** What nostos is told to run. The files are on disk, since nostos is given their paths. */
class NostosRunTargetTest : HeavyPlatformTestCase() {

    private lateinit var rootDir: VirtualFile
    private val root get() = rootDir.path

    override fun setUp() {
        super.setUp()
        rootDir = createTempDir("nostos").let { VfsUtil.findFileByIoFile(it, true)!! }
        PsiTestUtil.addContentRoot(module, rootDir)
        addFile("nostos.toml", "[[bin]]\nname = \"server\"\nentry = \"server.main\"\n")
        addFile("util.nos", "pub v() = 41\n")
    }

    fun testFileOnItsOwnIsRunAsAFile() =
        assertEquals(listOf("$root/day01.nos"), run("day01.nos", "use stdlib.json.{jsonParse}\nmain() = 1\n"))

    fun testFileThatImportsAnotherIsRunInItsProject() =
        assertEquals(listOf("--entry", "day01.main", root), run("day01.nos", "use util.{v}\nmain() = v()\n"))

    fun testFileThatNamesAnotherWithoutImportingItIsRunInItsProject() =
        assertEquals(listOf("--entry", "day01.main", root), run("day01.nos", "main() = util.v()\n"))

    fun testFileInASubdirectoryIsNamedByItsPath() =
        assertEquals(listOf("--entry", "aoc.day01.main", root), run("aoc/day01.nos", "use util.*\nmain() = v()\n"))

    fun testMainIsRunInItsProjectWhenTheManifestDeclaresOtherBins() =
        assertEquals(listOf("--entry", "main.main", root), run("main.nos", "use util.{v}\nmain() = v()\n"))

    fun testMemberOfAValueNamedLikeAFileIsNotAnotherFile() =
        assertEquals(listOf("$root/day01.nos"), run("day01.nos", "main() = {\n    util = [1]\n    util.length()\n}\n"))

    private fun run(path: String, text: String): List<String> {
        val file = addFile(path, text)
        val factory = NostosConfigurationType.getInstance().configurationFactories[0]
        val configuration = NostosRunConfiguration(project, factory, "test").apply { scriptPath = file.path }
        val environment = ExecutionEnvironmentBuilder
            .create(DefaultRunExecutor.getRunExecutorInstance(), configuration).build()
        return NostosRunProfileState(configuration, environment).scriptArguments()
    }

    private fun addFile(path: String, text: String): VirtualFile = WriteAction.computeAndWait<VirtualFile, Exception> {
        val directory = VfsUtil.createDirectoryIfMissing(rootDir, path.substringBeforeLast('/', ""))
        directory.createChildData(this, path.substringAfterLast('/')).also { VfsUtil.saveText(it, text) }
    }
}
