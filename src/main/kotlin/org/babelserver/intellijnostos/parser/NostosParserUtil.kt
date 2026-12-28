package org.babelserver.intellijnostos.parser

import com.intellij.lang.PsiBuilder
import com.intellij.lang.impl.PsiBuilderAdapter
import com.intellij.lang.impl.PsiBuilderImpl
import com.intellij.lang.parser.GeneratedParserUtilBase
import com.intellij.openapi.util.Key
import com.intellij.psi.TokenType
import com.intellij.psi.impl.source.resolve.FileContextUtil
import com.intellij.psi.tree.IElementType
import com.intellij.testFramework.LightVirtualFile
import org.babelserver.intellijnostos.lsp.isNostosReplFile
import org.babelserver.intellijnostos.psi.NostosTypes

/** Hand-written parser rules, called from the grammar as `<<name>>`. */
@Suppress("unused")
class NostosParserUtil : GeneratedParserUtilBase() {
    companion object {
        /** Parses a guard. */
        @JvmStatic
        fun parseGuardExpr(builder: PsiBuilder, level: Int): Boolean = NostosParser.expr(builder, level, -1)

        /** Succeeds if there is no line break between the previous token and this one. */
        @JvmStatic
        fun sameLine(builder: PsiBuilder, level: Int): Boolean = !isFirstOnLine(builder)

        /** Reports a line break between the previous token and this one. Always succeeds. */
        @JvmStatic
        fun noBreak(builder: PsiBuilder, level: Int): Boolean {
            if (!builder.eof() && isFirstOnLine(builder)) builder.error(LINE_BREAK)
            return true
        }

        /** Parses [rule], and reports line breaks in it. */
        @JvmStatic
        fun oneLine(builder: PsiBuilder, level: Int, rule: Parser): Boolean {
            builder.tokenType // moves past whitespace, so that the start is that of the rule
            val start = builder.rawTokenIndex()
            if (!rule.parse(builder, level)) return false
            if (hasLineBreakSince(builder, start)) builder.error(LINE_BREAK)
            return true
        }

        @JvmStatic
        fun oneLinePattern(builder: PsiBuilder, level: Int): Boolean =
            oneLine(builder, level, NostosParser::pattern)

        /** Parses a type, and reports line breaks in it or just before it. */
        @JvmStatic
        fun oneLineType(builder: PsiBuilder, level: Int): Boolean =
            noBreak(builder, level) && oneLine(builder, level, NostosParser::type_ref)

        /**
         * Parses `= value`. A missing `=` is reported here, since the generated
         * parser stays silent if a longer alternative failed further on.
         */
        @JvmStatic
        fun assignedValue(builder: PsiBuilder, level: Int, value: Parser): Boolean {
            if (builder.tokenType == NostosTypes.EQ) {
                builder.advanceLexer()
                return value.parse(builder, level)
            }
            builder.error("'=' expected" + if (builder.eof()) "" else ", got '${builder.tokenText}'")
            return true
        }

        /** Consumes and reports a comma before a closing delimiter. Always succeeds. */
        @JvmStatic
        fun extraComma(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType == NostosTypes.COMMA && builder.lookAhead(1) in LIST_CLOSERS) {
                builder.error("A trailing comma is not allowed here")
                builder.advanceLexer()
            }
            return true
        }

        /**
         * Parses a statement at the top level. The REPL evaluates statements, but
         * a source file holds only declarations.
         */
        @JvmStatic
        fun topLevelStatement(builder: PsiBuilder, level: Int, statement: Parser): Boolean {
            if (!statement.parse(builder, level)) return false
            if (!isRepl(builder)) builder.error("Only declarations are allowed at the top level")
            return true
        }

        private fun isRepl(builder: PsiBuilder): Boolean {
            val file = builder.getUserData(FileContextUtil.CONTAINING_FILE_KEY)
            // While an edit is parsed, the text is in a light copy of the file.
            return generateSequence(file?.originalFile?.viewProvider?.virtualFile) {
                (it as? LightVirtualFile)?.originalFile
            }.any { isNostosReplFile(it) }
        }

        /** Reports a `use` of a bare name, which must say what to import. Always succeeds. */
        @JvmStatic
        fun qualifiedPath(builder: PsiBuilder, level: Int): Boolean {
            if (builder.lookAhead(1) != NostosTypes.DOT) builder.error("Use 'module.*' or 'module.{name}' to import from a module")
            return true
        }

        /** Reports a match without arms. Always succeeds. */
        @JvmStatic
        fun notEmpty(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType == NostosTypes.RBRACE) builder.error("At least one match arm expected")
            return true
        }

        /** Reports `a <- b <- c`. Always succeeds. */
        @JvmStatic
        fun unchainedSend(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType == NostosTypes.SEND_OP && builder.latestDoneMarker?.tokenType == NostosTypes.SEND_EXPR) {
                builder.error("'<-' cannot be chained")
            }
            return true
        }

        // ----- Calls and indexes -----

        /** Succeeds if the parenthesis here belongs to an uppercase name. */
        @JvmStatic
        fun constructorCall(builder: PsiBuilder, level: Int): Boolean =
            previousToken(builder, 1).let { it == NostosTypes.TYPE_NAME || it == NostosTypes.SELF_TYPE }

        /** Parses the end of a call to a constructor. Always succeeds. */
        @JvmStatic
        fun constructorEnd(builder: PsiBuilder, level: Int): Boolean {
            if (previousToken(builder, 1) != NostosTypes.LPAREN && builder.lookAhead(1) == NostosTypes.RPAREN) {
                consumeToken(builder, NostosTypes.COMMA)
            }
            return closeCall(builder)
        }

        /** Parses the end of a call. Always succeeds. */
        @JvmStatic
        fun callEnd(builder: PsiBuilder, level: Int): Boolean {
            if (previousToken(builder, 1) != NostosTypes.LPAREN) extraComma(builder, level)
            return closeCall(builder)
        }

        /** Parses the `)` of a call, and reports what is before it, or that it is missing. */
        private fun closeCall(builder: PsiBuilder): Boolean {
            val expected = when {
                consumeToken(builder, NostosTypes.COMMA) -> "Argument expected"
                previousToken(builder, 1) == NostosTypes.LPAREN -> "Argument or ')' expected"
                else -> "',' or ')' expected"
            }
            if (!isAtEndOfUnclosed(builder)) skipArguments(builder, expected)
            if (!consumeToken(builder, NostosTypes.RPAREN)) builder.error("')' expected")
            return true
        }

        /** Wraps what cannot be parsed in an error element, up to the end of the call or of the line. */
        private fun skipArguments(builder: PsiBuilder, message: String) {
            val unexpected = builder.tokenText
            val marker = builder.mark()
            var parentheses = 0
            var braces = 0
            do {
                when (builder.tokenType) {
                    NostosTypes.LPAREN, NostosTypes.LBRACKET -> parentheses++
                    NostosTypes.RPAREN, NostosTypes.RBRACKET -> parentheses--
                    NostosTypes.LBRACE, NostosTypes.PERCENT_LBRACE, NostosTypes.HASH_LBRACE,
                    NostosTypes.INTERPOLATION_START -> braces++
                    NostosTypes.RBRACE, NostosTypes.INTERPOLATION_END -> braces--
                }
                builder.advanceLexer()
                val isDone = builder.eof() || braces == 0 && (
                    isFirstOnLine(builder) ||
                        builder.tokenType == NostosTypes.RBRACE || builder.tokenType == NostosTypes.INTERPOLATION_END ||
                        parentheses <= 0 && (builder.tokenType == NostosTypes.RPAREN || isAtEndOfUnclosed(builder))
                    )
            } while (!isDone)
            marker.error("$message, got '$unexpected'")
        }

        /**
         * Parses the [indexes] after a `[` whose `]` is missing, and reports it.
         * Fails if something else is wrong.
         */
        @JvmStatic
        fun unclosedIndex(builder: PsiBuilder, level: Int, indexes: Parser): Boolean {
            if (!indexes.parse(builder, level)) return false
            if (builder.tokenType == NostosTypes.RBRACKET || builder.tokenType == NostosTypes.PIPE) return false
            if (!isAtEndOfUnclosed(builder)) return false
            builder.error("']' expected")
            return true
        }

        /** Whether what is missing before this token is a closing bracket: the line ends here, or the code around goes on. */
        private fun isAtEndOfUnclosed(builder: PsiBuilder): Boolean =
            builder.eof() || isFirstOnLine(builder) || builder.tokenType in AFTER_UNCLOSED

        // ----- Assignments as branches of an if -----

        /** Remembers that a statement starts here. Always succeeds. */
        @JvmStatic
        fun statementStart(builder: PsiBuilder, level: Int): Boolean {
            statementStarts(builder).add(builder.currentOffset)
            return true
        }

        /** Parses an if, and keeps track of whether it is a statement. */
        @JvmStatic
        fun ifExpression(builder: PsiBuilder, level: Int, parts: Parser): Boolean {
            if (builder.tokenType != NostosTypes.IF) return false
            val outer = builder.getUserData(IF_IS_STATEMENT)
            builder.putUserData(IF_IS_STATEMENT, builder.currentOffset in statementStarts(builder))
            try {
                return parts.parse(builder, level)
            } finally {
                builder.putUserData(IF_IS_STATEMENT, outer)
            }
        }

        /** A branch of an if that is a statement is itself a statement. Always succeeds. */
        @JvmStatic
        fun branchStart(builder: PsiBuilder, level: Int): Boolean {
            if (builder.getUserData(IF_IS_STATEMENT) == true) statementStart(builder, level)
            return true
        }

        /** Parses the guard of a function, which is followed by the `=` of the function. */
        @JvmStatic
        fun functionGuard(builder: PsiBuilder, level: Int, guard: Parser): Boolean {
            val outer = builder.getUserData(IN_FUNCTION_GUARD)
            builder.putUserData(IN_FUNCTION_GUARD, true)
            try {
                return guard.parse(builder, level)
            } finally {
                builder.putUserData(IN_FUNCTION_GUARD, outer)
            }
        }

        /** Reports an assignment in an if that is used as a value. */
        @JvmStatic
        fun assignmentInBranch(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.EQ || isFirstOnLine(builder)) return false
            if (builder.getUserData(IF_IS_STATEMENT) == true) return true
            if (builder.getUserData(IN_FUNCTION_GUARD) == true) return false
            builder.error("An assignment is not an expression")
            return true
        }

        private fun statementStarts(builder: PsiBuilder): MutableSet<Int> =
            builder.getUserData(STATEMENT_STARTS)
                ?: mutableSetOf<Int>().also { builder.putUserData(STATEMENT_STARTS, it) }

        // ----- Numbers -----

        /** Any number. One that is out of range for its type is reported. */
        @JvmStatic
        fun number(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.NUMBER) return false
            val negated = !isFirstOnLine(builder) &&
                previousToken(builder, 1) == NostosTypes.MINUS && isPrefixMinus(builder)
            NostosNumbers.rangeError(builder.tokenText.orEmpty(), negated)?.let { builder.error(it) }
            builder.advanceLexer()
            return true
        }

        /**
         * Succeeds at the minus of a number like `-128i8`, which is one number
         * since `128i8` is out of range. Such a minus never subtracts.
         */
        @JvmStatic
        fun negativeLimit(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.MINUS || previousToken(builder, 1) in EXPRESSION_ENDS) return false
            var steps = 1
            while (builder.rawLookup(steps).let { it == TokenType.WHITE_SPACE || isComment(it) }) {
                if (isLineBreak(builder, steps)) return false
                steps++
            }
            if (builder.rawLookup(steps) != NostosTypes.NUMBER) return false
            val text = builder.originalText
                .subSequence(builder.rawTokenTypeStart(steps), builder.rawTokenTypeStart(steps + 1))
                .toString()
            return NostosNumbers.rangeError(text, negated = false) != null &&
                NostosNumbers.rangeError(text, negated = true) == null
        }

        /** Reports `name: value = default` where the value is not a type. */
        @JvmStatic
        fun typeExpected(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.EQ) return false
            builder.error("A type is expected before '='")
            return true
        }

        /** A number that may follow a minus in a pattern. */
        @JvmStatic
        fun negatableNumber(builder: PsiBuilder, level: Int): Boolean =
            numberMatching(builder, level, NostosNumbers.NEGATABLE)

        /** A bound of a range pattern. */
        @JvmStatic
        fun rangeNumber(builder: PsiBuilder, level: Int): Boolean =
            numberMatching(builder, level, NostosNumbers.UNTYPED_INTEGER)

        /** An integer key in a map pattern. */
        @JvmStatic
        fun plainInteger(builder: PsiBuilder, level: Int): Boolean =
            numberMatching(builder, level, NostosNumbers.DECIMAL_INTEGER)

        /** `.0`, or `.0.1`, whose index the lexer reads as one number. */
        @JvmStatic
        fun tupleIndex(builder: PsiBuilder, level: Int): Boolean =
            numberMatching(builder, level, NostosNumbers.TUPLE_INDEX)

        private fun numberMatching(builder: PsiBuilder, level: Int, form: Regex): Boolean =
            builder.tokenType == NostosTypes.NUMBER &&
                form.matches(builder.tokenText.orEmpty()) &&
                number(builder, level)

        /** Whether the minus before this token negates it, rather than subtracts it. */
        private fun isPrefixMinus(builder: PsiBuilder): Boolean =
            isFirstOnLine(builder, skippedTokens = 1) || previousToken(builder, 2) !in EXPRESSION_ENDS

        // ----- Strings -----

        /**
         * The text of a string, up to an interpolation. The lexer joins adjacent
         * strings into one token, and accepts empty single quotes. Both are reported.
         */
        @JvmStatic
        fun string(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.STRING) return false
            val text = builder.tokenText.orEmpty()
            val continued = builder.rawLookup(-1) == NostosTypes.INTERPOLATION_END
            when {
                !continued && text == "''" -> builder.error("A single-quoted string cannot be empty")
                !(if (continued) STRING_END else SINGLE_STRING).matches(text) -> builder.error("Two strings side by side")
            }
            builder.advanceLexer()
            return true
        }

        /**
         * Parses `${value}`. Fails without reporting anything if the text is not
         * a complete and correct [value], since Nostos then takes it literally.
         */
        @JvmStatic
        fun interpolation(builder: PsiBuilder, level: Int, value: Parser): Boolean {
            if (builder.tokenType != NostosTypes.INTERPOLATION_START) return false
            val frame = ErrorState.get(builder).currentFrame
            val errorReportedAt = frame?.errorReportedAt
            val lastVariantAt = frame?.lastVariantAt
            val start = builder.mark()
            builder.advanceLexer()
            val isExpression = separately(builder) { value.parse(builder, level) } &&
                builder.tokenType == NostosTypes.INTERPOLATION_END &&
                !isFirstOnLine(builder) &&
                !hasErrorsAfter(builder, start)
            if (isExpression) {
                builder.advanceLexer()
                start.drop()
            } else {
                start.rollbackTo()
                // The frame must forget the errors along with the builder.
                if (frame != null) {
                    frame.errorReportedAt = errorReportedAt!!
                    frame.lastVariantAt = lastVariantAt!!
                }
            }
            return isExpression
        }

        /** The rest of an interpolation that does not hold an expression. */
        @JvmStatic
        fun literalText(builder: PsiBuilder, level: Int): Boolean {
            var open = 1
            while (!builder.eof() && open > 0) {
                when (builder.tokenType) {
                    NostosTypes.INTERPOLATION_START -> open++
                    NostosTypes.INTERPOLATION_END -> open--
                }
                builder.advanceLexer()
            }
            if (open > 0) builder.error("'}' expected")
            return true
        }

        /** Runs [parse] without regard to what surrounds the code. */
        private fun separately(builder: PsiBuilder, parse: () -> Boolean): Boolean {
            val outer = listOf(IF_IS_STATEMENT, IN_FUNCTION_GUARD).map { it to builder.getUserData(it) }
            outer.forEach { (key, _) -> builder.putUserData(key, null) }
            try {
                return parse()
            } finally {
                outer.forEach { (key, value) -> builder.putUserData(key, value) }
            }
        }

        private fun hasErrorsAfter(builder: PsiBuilder, marker: PsiBuilder.Marker): Boolean {
            var inner = builder
            while (inner is PsiBuilderAdapter) inner = inner.delegate
            return (inner as PsiBuilderImpl).hasErrorsAfter(marker)
        }

        // ----- Lines -----

        /** Succeeds if this token is the first on its line. */
        @JvmStatic
        fun lineStart(builder: PsiBuilder, level: Int): Boolean = isFirstOnLine(builder)

        /** Succeeds if this token follows directly upon the previous one. */
        @JvmStatic
        fun adjacent(builder: PsiBuilder, level: Int): Boolean {
            builder.tokenType // moves past whitespace, which rawLookup counts from
            return builder.rawLookup(-1).let { it != TokenType.WHITE_SPACE && !isComment(it) }
        }

        /** `as` is an ordinary identifier outside use declarations. */
        @JvmStatic
        fun asKeyword(builder: PsiBuilder, level: Int): Boolean {
            if (builder.tokenType != NostosTypes.IDENTIFIER || builder.tokenText != "as") return false
            builder.remapCurrentToken(NostosTypes.AS)
            builder.advanceLexer()
            return true
        }

        /** Looks ahead for a constructor with fields, like `Wrap(Int)`. */
        @JvmStatic
        fun variantWithFields(builder: PsiBuilder, level: Int): Boolean =
            builder.tokenType == NostosTypes.TYPE_NAME &&
                builder.lookAhead(1).let { it == NostosTypes.LPAREN || it == NostosTypes.LBRACE }

        /**
         * Consumes the separators after a statement. A missing separator is
         * reported, but the statement is kept.
         */
        @JvmStatic
        fun statementEnd(builder: PsiBuilder, level: Int): Boolean {
            var separated = false
            while (builder.tokenType in STATEMENT_SEPARATORS) {
                builder.advanceLexer()
                separated = true
            }
            if (!separated && !builder.eof() && !isFirstOnLine(builder) && builder.tokenType !in STATEMENT_CLOSERS) {
                builder.error("Line break or ';' expected")
            }
            return true
        }

        /** Skips a line that could not be parsed inside a block or a list of match arms. */
        @JvmStatic
        fun recoverLine(builder: PsiBuilder, level: Int): Boolean =
            builder.tokenType != NostosTypes.RBRACE && builder.tokenType != NostosTypes.AFTER && skipLine(builder)

        /** Skips a line that could not be parsed inside a module. */
        @JvmStatic
        fun recoverModuleLine(builder: PsiBuilder, level: Int): Boolean =
            builder.tokenType != NostosTypes.END && skipLine(builder)

        /** Skips a line that could not be parsed at the top level. */
        @JvmStatic
        fun recoverTopLevel(builder: PsiBuilder, level: Int): Boolean = skipLine(builder)

        /**
         * Wraps the rest of the line in an error element. Braces opened on the
         * line are skipped together with their contents, so that the braces
         * around the line still pair up.
         */
        private fun skipLine(builder: PsiBuilder): Boolean {
            if (builder.eof()) return false
            val unexpected = builder.tokenText
            val marker = builder.mark()
            var depth = 0
            do {
                when (builder.tokenType) {
                    NostosTypes.LBRACE, NostosTypes.PERCENT_LBRACE, NostosTypes.HASH_LBRACE -> depth++
                    NostosTypes.RBRACE -> depth--
                }
                builder.advanceLexer()
            } while (!builder.eof() &&
                (depth > 0 || (builder.tokenType != NostosTypes.RBRACE && !isFirstOnLine(builder)))
            )
            marker.error("Unexpected '$unexpected'")
            return true
        }

        /** Whether a line break precedes this token, or the one [skippedTokens] before it. */
        private fun isFirstOnLine(builder: PsiBuilder, skippedTokens: Int = 0): Boolean {
            builder.tokenType // moves past whitespace, which rawLookup counts from
            var remaining = skippedTokens
            var steps = -1
            while (true) {
                val type = builder.rawLookup(steps) ?: return true
                if (type == TokenType.WHITE_SPACE) {
                    if (remaining == 0 && isLineBreak(builder, steps)) return true
                } else if (!isComment(type)) {
                    if (remaining == 0) return false
                    remaining--
                }
                steps--
            }
        }

        /** The token [count] tokens back, not counting whitespace and comments. */
        private fun previousToken(builder: PsiBuilder, count: Int): IElementType? {
            builder.tokenType // moves past whitespace, which rawLookup counts from
            var remaining = count
            var steps = -1
            while (true) {
                val type = builder.rawLookup(steps) ?: return null
                if (type != TokenType.WHITE_SPACE && !isComment(type) && --remaining == 0) return type
                steps--
            }
        }

        private fun hasLineBreakSince(builder: PsiBuilder, startIndex: Int): Boolean {
            // Whitespace after the last token that was parsed does not count.
            builder.tokenType
            var steps = -1
            while (builder.rawLookup(steps).let { it == TokenType.WHITE_SPACE || isComment(it) }) steps--
            val first = startIndex - builder.rawTokenIndex()
            return (first..steps).any { builder.rawLookup(it) == TokenType.WHITE_SPACE && isLineBreak(builder, it) }
        }

        private fun isLineBreak(builder: PsiBuilder, steps: Int): Boolean =
            builder.originalText
                .subSequence(builder.rawTokenTypeStart(steps), builder.rawTokenTypeStart(steps + 1))
                .contains('\n')

        private fun isComment(type: IElementType?): Boolean =
            type == NostosTypes.COMMENT || type == NostosTypes.BLOCK_COMMENT

        private const val LINE_BREAK = "A line break is not allowed here"

        private val IF_IS_STATEMENT = Key.create<Boolean>("nostos.parser.if.is.statement")
        private val IN_FUNCTION_GUARD = Key.create<Boolean>("nostos.parser.in.function.guard")
        private val STATEMENT_STARTS = Key.create<MutableSet<Int>>("nostos.parser.statement.starts")

        private val SINGLE_STRING = Regex(""""(?:[^"\\]++|\\.)*+"?|'(?:[^'\\]++|\\.)*+'?""", RegexOption.DOT_MATCHES_ALL)
        private val STRING_END = Regex("""(?:[^"\\]++|\\.)*+"?""", RegexOption.DOT_MATCHES_ALL)

        private val LIST_CLOSERS = setOf(NostosTypes.RPAREN, NostosTypes.RBRACKET)
        private val EXPRESSION_ENDS = setOf(
            NostosTypes.IDENTIFIER, NostosTypes.FUNCTION_NAME, NostosTypes.TYPE_NAME, NostosTypes.SELF,
            NostosTypes.NUMBER, NostosTypes.STRING,
            NostosTypes.RPAREN, NostosTypes.RBRACKET, NostosTypes.RBRACE,
        )
        private val AFTER_UNCLOSED = setOf(
            NostosTypes.RPAREN, NostosTypes.RBRACKET, NostosTypes.RBRACE, NostosTypes.INTERPOLATION_END,
            NostosTypes.LBRACE, NostosTypes.SEMICOLON, NostosTypes.EQ, NostosTypes.ARROW, NostosTypes.FAT_ARROW,
            NostosTypes.THEN, NostosTypes.ELSE, NostosTypes.DO, NostosTypes.END, NostosTypes.WHEN,
            NostosTypes.CATCH, NostosTypes.FINALLY, NostosTypes.AFTER,
        )
        private val STATEMENT_SEPARATORS = setOf(NostosTypes.SEMICOLON, NostosTypes.COMMA, NostosTypes.COLON)
        private val STATEMENT_CLOSERS = setOf(NostosTypes.RBRACE, NostosTypes.END)
    }
}
