package org.babelserver.intellijnostos.run

/**
 * A `[[bin]]` entry point declared in a project's nostos.toml.
 *
 * @param name the binary name, used with the `--bin` flag
 * @param entry the entry point as `module.function` (may be empty if omitted)
 * @param isDefault whether this is the project's default entry point
 */
data class NostosBin(
    val name: String,
    val entry: String,
    val isDefault: Boolean,
)

/**
 * A minimal, dependency-free reader for the `[[bin]]` tables of a nostos.toml.
 *
 * It deliberately understands only what the plugin needs — array-of-tables
 * named `bin`, also written as `bin = [{ ... }]`, with string `name`/`entry` and
 * boolean `default` keys — and ignores everything else. Parsing is pure so it
 * can be unit-tested.
 */
object NostosManifest {

    /** Parses every `bin` entry from the given nostos.toml content. */
    fun parseBins(tomlContent: String): List<NostosBin> {
        val tables = mutableListOf<Map<String, String>>()
        var current: MutableMap<String, String>? = null
        var isTopLevel = true

        val lines = tomlContent.lineSequence().map { stripComment(it).trim() }.filter { it.isNotEmpty() }.iterator()
        while (lines.hasNext()) {
            val line = lines.next()
            if (line.startsWith("[")) {
                isTopLevel = false
                val isArrayOfTables = line.startsWith("[[") && line.endsWith("]]")
                val tableName = line.trim('[', ']').trim()
                current = if (isArrayOfTables && tableName == "bin") {
                    mutableMapOf<String, String>().also { tables.add(it) }
                } else {
                    null
                }
                continue
            }

            val (key, value) = keyAndValue(line) ?: continue
            current?.set(key, value)
            if (isTopLevel && key == "bin") {
                var array = value
                while (!isClosed(array) && lines.hasNext()) array += " " + lines.next()
                tables += inlineTables(array)
            }
        }

        return tables.mapNotNull { table ->
            val name = unquote(table["name"]) ?: return@mapNotNull null
            if (name.isEmpty()) return@mapNotNull null
            NostosBin(
                name = name,
                entry = unquote(table["entry"]) ?: "",
                isDefault = table["default"]?.trim() == "true",
            )
        }
    }

    private fun keyAndValue(text: String): Pair<String, String>? {
        val separator = text.indexOf('=')
        val key = text.take(separator.coerceAtLeast(0)).trim()
        return if (key.isEmpty()) null else key to text.substring(separator + 1).trim()
    }

    /** The tables in an [array] such as `[{ name = "a" }, { name = "b" }]`. */
    private fun inlineTables(array: String): List<Map<String, String>> =
        elements(array, '[', ']').map { table -> elements(table, '{', '}').mapNotNull(::keyAndValue).toMap() }

    /** The parts between the commas in [text], which is enclosed by [open] and [close]. Empty if it is not. */
    private fun elements(text: String, open: Char, close: Char): List<String> {
        if (text.length < 2 || text.first() != open || text.last() != close) return emptyList()
        val content = text.substring(1, text.length - 1)
        val elements = mutableListOf<String>()
        var start = 0
        var depth = 0
        forEachUnquoted(content) { i, c ->
            depth += nesting(c)
            if (c == ',' && depth == 0) {
                elements += content.substring(start, i).trim()
                start = i + 1
            }
        }
        elements += content.substring(start).trim()
        return elements.filter { it.isNotEmpty() }
    }

    /** Whether every bracket in [text] is closed. */
    private fun isClosed(text: String): Boolean {
        var depth = 0
        forEachUnquoted(text) { _, c -> depth += nesting(c) }
        return depth <= 0
    }

    private fun nesting(c: Char): Int = when (c) {
        '[', '{' -> 1
        ']', '}' -> -1
        else -> 0
    }

    private val BIN_NAME = Regex("[A-Za-z0-9][A-Za-z0-9_-]*")

    /**
     * True when [name] is a safe value for the `--bin` flag: an identifier-like
     * token starting with an alphanumeric. Rejecting other shapes (notably a
     * leading `-`) stops a hand-edited or hostile nostos.toml from smuggling an
     * option-like token such as "--foo" onto the command line. Validation lives
     * here next to the parser but is applied at the launch boundary, where the
     * value actually becomes a process argument.
     */
    fun isValidBinName(name: String): Boolean = BIN_NAME.matches(name)

    /**
     * Drops a trailing `#` comment, leaving `#` characters inside strings intact.
     */
    private fun stripComment(line: String): String {
        forEachUnquoted(line) { i, c -> if (c == '#') return line.substring(0, i) }
        return line
    }

    /**
     * Calls [action] for each character outside strings. Tracks which quote
     * character opened the current string so that both single- and double-quoted
     * TOML values are handled consistently with [unquote]: a `'` inside a
     * double-quoted string does not end it, and vice versa. Backslash escaping inside basic strings is deliberately not
     * handled — bin names and entry points never contain escaped quotes.
     */
    private inline fun forEachUnquoted(text: String, action: (Int, Char) -> Unit) {
        var quote: Char? = null
        for ((i, c) in text.withIndex()) {
            when {
                c == '"' || c == '\'' -> if (quote == null) quote = c else if (quote == c) quote = null
                quote == null -> action(i, c)
            }
        }
    }

    /** Returns the content of a quoted TOML string, or null if [value] is not quoted. */
    private fun unquote(value: String?): String? {
        val trimmed = value?.trim() ?: return null
        if (trimmed.length < 2) return null
        val quote = trimmed.first()
        if ((quote == '"' || quote == '\'') && trimmed.last() == quote) {
            return trimmed.substring(1, trimmed.length - 1)
        }
        return null
    }
}
