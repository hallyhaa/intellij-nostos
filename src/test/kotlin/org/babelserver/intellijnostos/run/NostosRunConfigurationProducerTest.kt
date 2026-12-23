package org.babelserver.intellijnostos.run

import com.intellij.execution.actions.ConfigurationContext
import com.intellij.psi.PsiFile
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosRunConfigurationProducerTest : BasePlatformTestCase() {

    private val producer = NostosRunConfigurationProducer()

    private fun serverIsDefaultBin() {
        myFixture.addFileToProject(
            "nostos.toml",
            """
            [[bin]]
            name = "cli"
            entry = "cli.main"

            [[bin]]
            name = "server"
            entry = "server.main"
            default = true
            """.trimIndent()
        )
    }

    private fun file(name: String, text: String = "main() = 1\n"): PsiFile =
        myFixture.addFileToProject(name, text)

    private fun configurationFor(file: PsiFile): NostosRunConfiguration? =
        producer.createConfigurationFromContext(ConfigurationContext(file))
            ?.configuration as NostosRunConfiguration?

    fun testFileHostingABinRunsThatBin() {
        serverIsDefaultBin()
        val configuration = configurationFor(file("cli.nos"))!!
        assertEquals("cli", configuration.binName)
        assertEquals("cli", configuration.name)
    }

    fun testFileWithMainRunsItselfInAProjectWithADefaultBin() {
        serverIsDefaultBin()
        val day01 = file("day01.nos")
        val configuration = configurationFor(day01)!!
        assertEquals("", configuration.binName)
        assertEquals("day01", configuration.name)
        assertEquals(day01.virtualFile.path, configuration.scriptPath)
    }

    fun testFileWithoutARunnableMainIsNotOffered() {
        serverIsDefaultBin()
        assertNull(configurationFor(file("util.nos", "pub hi() = 1\n")))
        assertNull(configurationFor(file("args.nos", "main(args) = 1\n")))
    }

    fun testConfigurationForAnotherBinIsNotReused() {
        serverIsDefaultBin()
        val day01 = file("day01.nos")
        val context = ConfigurationContext(day01)
        val configuration = configurationFor(day01)!!
        assertTrue(producer.isConfigurationFromContext(configuration, context))
        configuration.binName = "server"
        assertFalse(producer.isConfigurationFromContext(configuration, context))
    }

    fun testGutterIconIsOnlyShownForRunnableFiles() {
        serverIsDefaultBin()
        val contributor = NostosRunLineMarkerContributor()
        fun hasIcon(file: PsiFile) = contributor.getInfo(file.findElementAt(0)!!) != null
        assertTrue(hasIcon(file("cli.nos")))
        assertTrue(hasIcon(file("day01.nos", "pub main() = 1\n")))
        assertFalse(hasIcon(file("util.nos", "hi() = 1\n")))
    }
}
