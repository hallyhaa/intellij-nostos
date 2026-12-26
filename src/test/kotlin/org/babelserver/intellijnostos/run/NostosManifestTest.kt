package org.babelserver.intellijnostos.run

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NostosManifestTest {

    @Test
    fun acceptsIdentifierLikeBinNames() {
        assertTrue(NostosManifest.isValidBinName("server"))
        assertTrue(NostosManifest.isValidBinName("cli-tool"))
        assertTrue(NostosManifest.isValidBinName("worker_2"))
        assertTrue(NostosManifest.isValidBinName("A1"))
    }

    @Test
    fun rejectsOptionLikeOrUnsafeBinNames() {
        assertFalse(NostosManifest.isValidBinName(""))
        assertFalse(NostosManifest.isValidBinName("--foo"))
        assertFalse(NostosManifest.isValidBinName("-rf"))
        assertFalse(NostosManifest.isValidBinName("ta#g"))
        assertFalse(NostosManifest.isValidBinName("a b"))
        assertFalse(NostosManifest.isValidBinName("name;rm -rf"))
    }

    @Test
    fun parsesNoBinsFromAManifestWithoutThem() {
        val toml = """
            [project]
            name = "demo"
            version = "0.1.0"
        """.trimIndent()
        assertTrue(NostosManifest.parseBins(toml).isEmpty())
    }

    @Test
    fun parsesASingleBinWithAllFields() {
        val toml = """
            [[bin]]
            name = "server"
            entry = "server.main"
            default = true
        """.trimIndent()
        assertEquals(
            listOf(NostosBin("server", "server.main", isDefault = true)),
            NostosManifest.parseBins(toml),
        )
    }

    @Test
    fun parsesMultipleBinsAmongOtherTables() {
        val toml = """
            [project]
            name = "demo"

            [[bin]]
            name = "server"
            entry = "server.main"
            default = true

            [extensions]
            glam = { git = "https://example.com/glam" }

            [[bin]]
            name = "cli"
            entry = "cli.main"
        """.trimIndent()
        assertEquals(
            listOf(
                NostosBin("server", "server.main", isDefault = true),
                NostosBin("cli", "cli.main", isDefault = false),
            ),
            NostosManifest.parseBins(toml),
        )
    }

    @Test
    fun ignoresCommentsIncludingFullLineAndTrailing() {
        val toml = """
            # the project's entry points
            [[bin]]
            name = "server"  # the long-running one
            entry = "server.main"
        """.trimIndent()
        assertEquals(
            listOf(NostosBin("server", "server.main", isDefault = false)),
            NostosManifest.parseBins(toml),
        )
    }

    @Test
    fun keepsHashCharactersInsideQuotedValues() {
        val toml = """
            [[bin]]
            name = "ta#g"
            entry = "main.main"
        """.trimIndent()
        assertEquals("ta#g", NostosManifest.parseBins(toml).single().name)
    }

    @Test
    fun keepsHashCharactersInsideSingleQuotedValues() {
        // TOML literal (single-quoted) strings may contain `#`; comment
        // stripping must not truncate the value at it.
        val toml = """
            [[bin]]
            name = 'ta#g'
            entry = 'main.main'
        """.trimIndent()
        assertEquals(
            listOf(NostosBin("ta#g", "main.main", isDefault = false)),
            NostosManifest.parseBins(toml),
        )
    }

    @Test
    fun skipsBinTablesWithoutAName() {
        val toml = """
            [[bin]]
            entry = "orphan.main"

            [[bin]]
            name = "real"
            entry = "real.main"
        """.trimIndent()
        assertEquals(listOf(NostosBin("real", "real.main", isDefault = false)), NostosManifest.parseBins(toml))
    }

    @Test
    fun parsesAnInlineArrayOfBins() {
        val expected = listOf(
            NostosBin("server", "server.main", isDefault = true),
            NostosBin("a, }b", "cli.main", isDefault = false),
        )
        val server = "{ name = \"server\", entry = \"server.main\", default = true }"
        val cli = "{entry='cli.main',name='a, }b'}"
        assertEquals(expected, NostosManifest.parseBins("bin = [$server, $cli] # both\n[project]\nname = \"demo\""))
        assertEquals(expected, NostosManifest.parseBins("bin = [\n  $server, # ]\n  $cli,\n]\n[project]\nname = \"demo\""))
    }

    @Test
    fun ignoresABinKeyInAnotherTableAndMalformedArrays() {
        val array = "bin = [{ name = \"server\" }]"
        assertTrue(NostosManifest.parseBins("[project]\n$array").isEmpty())
        for (value in listOf("", "[]", "[", "[{", "\"server\"", "[1, 2]")) {
            assertTrue(NostosManifest.parseBins("bin = $value").isEmpty(), value)
        }
    }

    @Test
    fun toleratesWhitespaceInTableHeaders() {
        val toml = """
            [[ bin ]]
            name = "server"
        """.trimIndent()
        assertEquals("server", NostosManifest.parseBins(toml).single().name)
    }

    @Test
    fun treatsAbsentDefaultAsFalse() {
        val toml = """
            [[bin]]
            name = "server"
            entry = "server.main"
        """.trimIndent()
        assertEquals(false, NostosManifest.parseBins(toml).single().isDefault)
    }
}
