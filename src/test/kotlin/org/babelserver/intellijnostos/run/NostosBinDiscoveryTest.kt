package org.babelserver.intellijnostos.run

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class NostosBinDiscoveryTest {

    @TempDir
    lateinit var projectDir: File

    private fun manifest(content: String) {
        File(projectDir, "nostos.toml").writeText(content)
    }

    private fun touch(relativePath: String): File {
        val file = File(projectDir, relativePath)
        file.parentFile.mkdirs()
        file.writeText("")
        return file
    }

    @Test
    fun findsTheProjectRootFromANestedFile() {
        manifest("[project]\nname = \"demo\"\n")
        val file = touch("sub/app.nos")
        assertEquals(projectDir.canonicalFile, NostosBinDiscovery.projectRoot(file)?.canonicalFile)
    }

    @Test
    fun returnsNullWhenNoManifestExistsAbove() {
        val file = touch("loose.nos")
        assertNull(NostosBinDiscovery.projectRoot(file))
    }

    @Test
    fun readsBinsForAFileInTheProject() {
        manifest(
            """
            [[bin]]
            name = "server"
            entry = "server.main"
            default = true
            """.trimIndent()
        )
        val bins = NostosBinDiscovery.binsFor(touch("main.nos"))
        assertEquals(listOf(NostosBin("server", "server.main", isDefault = true)), bins)
    }

    @Test
    fun preferredBinIsTheDefaultOneThenTheFirst() {
        val a = NostosBin("a", "a.main", false)
        val b = NostosBin("b", "a.other", false)
        assertEquals("b", NostosBinDiscovery.preferredBin(listOf(a, b.copy(isDefault = true)))?.name)
        assertEquals("a", NostosBinDiscovery.preferredBin(listOf(a, b))?.name)
        assertNull(NostosBinDiscovery.preferredBin(emptyList()))
    }

    @Test
    fun mainIsRunThroughItsDirectoryWhenThereAreNoBins() {
        manifest("bin = []\n\n[project]\nname = \"demo\"\n")
        assertEquals(projectDir, NostosBinDiscovery.scriptTarget(touch("main.nos")))
        val other = touch("day01.nos")
        assertEquals(other, NostosBinDiscovery.scriptTarget(other))
    }

    @Test
    fun mainIsRunAsAFileWhenTheManifestAboveDeclaresBins() {
        manifest("[[bin]]\nname = \"server\"\nentry = \"server.main\"\n")
        val main = touch("main.nos")
        assertEquals(main, NostosBinDiscovery.scriptTarget(main))
        val nested = touch("sub/main.nos")
        assertEquals(nested, NostosBinDiscovery.scriptTarget(nested))
    }

    @Test
    fun mainIsRunThroughItsDirectoryWhenTheDefaultBinIsMain() {
        manifest("[[bin]]\nname = \"app\"\nentry = \"main.main\"\ndefault = true\n")
        assertEquals(projectDir, NostosBinDiscovery.scriptTarget(touch("main.nos")))
        val nested = touch("tools/main.nos")
        assertEquals(nested.parentFile, NostosBinDiscovery.scriptTarget(nested))
    }

    @Test
    fun derivesModuleNameFromPathUnderTheProjectRoot() {
        manifest("[project]\n")
        assertEquals("server", NostosBinDiscovery.moduleOf(touch("server.nos")))
        assertEquals("utils.math", NostosBinDiscovery.moduleOf(touch("utils/math.nos")))
    }

    @Test
    fun binsInModuleMatchesOnlyEntriesHostedInTheGivenFile() {
        manifest(
            """
            [[bin]]
            name = "server"
            entry = "server.main"

            [[bin]]
            name = "cli"
            entry = "cli.main"
            """.trimIndent()
        )
        assertEquals(listOf("server"), NostosBinDiscovery.binsInModule(touch("server.nos")).map { it.name })
    }
}
