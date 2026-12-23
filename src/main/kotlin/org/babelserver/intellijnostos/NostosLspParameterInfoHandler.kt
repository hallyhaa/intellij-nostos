package org.babelserver.intellijnostos

import com.intellij.lang.parameterInfo.CreateParameterInfoContext
import com.intellij.lang.parameterInfo.ParameterInfoHandler
import com.intellij.lang.parameterInfo.ParameterInfoUIContext
import com.intellij.lang.parameterInfo.UpdateParameterInfoContext
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.editor.Editor
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.TokenType
import com.intellij.psi.tree.IElementType
import org.babelserver.intellijnostos.lsp.NostosLspServerManager
import org.babelserver.intellijnostos.lsp.NostosLspUri
import org.babelserver.intellijnostos.psi.NostosTypes
import org.eclipse.lsp4j.ParameterInformation
import org.eclipse.lsp4j.Position
import org.eclipse.lsp4j.SignatureHelp
import org.eclipse.lsp4j.SignatureHelpParams
import org.eclipse.lsp4j.SignatureInformation
import org.eclipse.lsp4j.TextDocumentIdentifier
import org.eclipse.lsp4j.jsonrpc.messages.Either
import org.eclipse.lsp4j.jsonrpc.messages.Tuple
import java.util.concurrent.TimeUnit

/**
 * Surfaces nostos-lsp's `textDocument/signatureHelp` in IDEA's parameter-info
 * popup. The popup is triggered automatically by IDEA when the user types an
 * opening parenthesis after a function name (or explicitly via Ctrl+P), and
 * shows the signature label with the active parameter highlighted.
 */
class NostosLspParameterInfoHandler : ParameterInfoHandler<PsiElement, SignatureHelp> {

    private val log = Logger.getInstance(NostosLspParameterInfoHandler::class.java)

    override fun findElementForParameterInfo(context: CreateParameterInfoContext): PsiElement? {
        val file = context.file ?: return null
        if (file.fileType != NostosFileType) return null
        val help = fetchSignatureHelp(file, context.editor, context.offset) ?: return null
        if (help.signatures.isNullOrEmpty()) return null
        context.itemsToShow = arrayOf(help)
        return file
    }

    override fun showParameterInfo(element: PsiElement, context: CreateParameterInfoContext) {
        context.showHint(element, context.offset, this)
    }

    override fun findElementForUpdatingParameterInfo(context: UpdateParameterInfoContext): PsiElement? {
        val file = context.file ?: return null
        if (file.fileType != NostosFileType) return null
        return file
    }

    override fun updateParameterInfo(parameterOwner: PsiElement, context: UpdateParameterInfoContext) {
        val file = parameterOwner.containingFile ?: (parameterOwner as? PsiFile)
        if (file == null || file.fileType != NostosFileType) {
            context.removeHint()
            return
        }
        // Compute the active parameter locally by counting the
        // argument separators between the enclosing `(` and the caret. Refetching
        // signatureHelp from the LSP on every caret movement was blocking the
        // EDT for up to half a second per keystroke, which made the editor
        // visibly slow and starved the diagnostics pipeline. Local counting
        // is essentially free and matches IDEA's own parameter-info pattern.
        val paramIndex = computeCurrentParameterIndex(context.editor.document, context.offset)
        if (paramIndex < 0) {
            // Caret moved outside any enclosing call — close the popup.
            context.removeHint()
            return
        }
        context.setCurrentParameter(paramIndex)
    }

    override fun updateUI(p: SignatureHelp?, context: ParameterInfoUIContext) {
        if (p == null) return
        val signature = activeSignature(p) ?: return
        val params = signature.parameters.orEmpty()
        if (params.isEmpty()) {
            // No structured parameter list. This is NOT the same as "takes no
            // arguments": nostos-lsp omits per-parameter entries for polymorphic
            // functions whose parameters have no concrete type, while still
            // describing them in the signature label (e.g.
            // "chunk: ... => a -> auto -> auto" for a two-arg call). Showing
            // "<no parameters>" there would be a lie. Fall back to the label,
            // which carries the arity and any type constraints; only when even
            // the label is empty do we admit we have nothing to show.
            context.setupUIComponentPresentation(
                fallbackPresentation(signature),
                0,
                0,
                false,
                false,
                false,
                context.defaultParameterColor,
            )
            return
        }

        // Build the comma-separated parameter list IDEA convention expects
        // ("int x, String y"), and remember where the active parameter sits
        // inside that string so the highlight range hits exactly that
        // parameter. setupUIComponentPresentation renders the highlighted
        // slice in bold against a tinted background, matching how Java and
        // Kotlin render the active parameter.
        val activeIndex = context.currentParameterIndex
        val sb = StringBuilder()
        var highlightStart = 0
        var highlightEnd = 0
        for ((i, param) in params.withIndex()) {
            if (i > 0) sb.append(", ")
            val text = parameterText(signature, param)
            if (i == activeIndex) {
                highlightStart = sb.length
                highlightEnd = sb.length + text.length
            }
            sb.append(text)
        }

        context.setupUIComponentPresentation(
            sb.toString(),
            highlightStart,
            highlightEnd,
            !context.isUIComponentEnabled,
            false,
            false,
            context.defaultParameterColor,
        )
    }

    /**
     * Returns the zero-based index of the argument at [caret] in the innermost
     * call around it, or -1 if the caret is not in the arguments of a call, in
     * which case the popup should close.
     */
    private fun computeCurrentParameterIndex(document: Document, caret: Int): Int =
        computeCurrentParameterIndex(document.charsSequence, caret)

    /**
     * Pure overload operating on the raw text, split out so the counting can be
     * unit-tested without a platform [Document].
     *
     * The text is read with the Nostos lexer, so that brackets and commas in
     * strings and comments do not count. Each comma belongs to the innermost
     * open bracket, and only those that belong to the call itself separate its
     * arguments.
     */
    internal fun computeCurrentParameterIndex(text: CharSequence, caret: Int): Int {
        if (caret <= 0) return -1
        val open = ArrayList<OpenBracket>()
        // The last token on the same line, apart from spaces and comments.
        var previous: IElementType? = null
        val lexer = NostosLexerAdapter()
        lexer.start(text, 0, caret.coerceAtMost(text.length), 0)
        while (true) {
            val type = lexer.tokenType ?: break
            when (type) {
                TokenType.WHITE_SPACE -> {
                    val space = text.subSequence(lexer.tokenStart, lexer.tokenEnd)
                    if (space.any { it == '\n' || it == '\r' }) previous = null
                }
                NostosTypes.COMMENT, NostosTypes.BLOCK_COMMENT -> {}
                else -> {
                    if (type in OPENING_BRACKETS) {
                        open.add(OpenBracket(type, type == NostosTypes.LPAREN && previous in CALLEE_ENDS))
                    } else if (type == NostosTypes.COMMA) {
                        open.lastOrNull()?.let { it.commas++ }
                    } else {
                        CLOSING_BRACKETS[type]?.let { close(open, it) }
                    }
                    previous = type
                }
            }
            lexer.advance()
        }
        return open.lastOrNull { it.isCall }?.commas ?: -1
    }

    /**
     * Closes the innermost bracket of one of the [openingTypes], and any
     * unclosed brackets in it. A closing bracket that matches nothing is ignored.
     */
    private fun close(open: MutableList<OpenBracket>, openingTypes: Set<IElementType>) {
        val index = open.indexOfLast { it.type in openingTypes }
        if (index >= 0) open.subList(index, open.size).clear()
    }

    private class OpenBracket(val type: IElementType, val isCall: Boolean) {
        var commas = 0
    }

    /**
     * Text to show when the server returned a signature with no structured
     * parameters: prefer the full signature label (which still conveys arity
     * and types for polymorphic functions), falling back to the explicit
     * no-parameters marker only when the label is blank too.
     */
    internal fun fallbackPresentation(signature: SignatureInformation): String =
        signature.label?.takeIf { it.isNotBlank() } ?: NO_PARAMETERS_TEXT

    internal fun activeSignature(help: SignatureHelp): SignatureInformation? {
        val signatures = help.signatures ?: return null
        if (signatures.isEmpty()) return null
        val idx = (help.activeSignature ?: 0).coerceIn(0, signatures.size - 1)
        return signatures[idx]
    }

    /**
     * Extract the textual representation of a single parameter. lsp4j stores
     * `ParameterInformation.label` as either a substring of the signature
     * label, or as a `[start, end]` integer pair pointing into that label.
     */
    internal fun parameterText(signature: SignatureInformation, param: ParameterInformation): String {
        val labelOrRange: Either<String, Tuple.Two<Int, Int>> = param.label ?: return ""
        return if (labelOrRange.isRight) {
            val range = labelOrRange.right
            val sigLabel = signature.label.orEmpty()
            val start = (range.first ?: 0).coerceIn(0, sigLabel.length)
            val end = (range.second ?: 0).coerceIn(start, sigLabel.length)
            sigLabel.substring(start, end)
        } else {
            labelOrRange.left.orEmpty()
        }
    }

    private fun fetchSignatureHelp(file: PsiFile, editor: Editor, offset: Int): SignatureHelp? {
        val server = NostosLspServerManager.getInstance(file.project).activeServer ?: return null
        val virtualFile = file.virtualFile ?: return null
        val document = editor.document
        if (offset < 0 || offset > document.textLength) return null
        val line = document.getLineNumber(offset)
        val character = offset - document.getLineStartOffset(line)
        val params = SignatureHelpParams().apply {
            textDocument = TextDocumentIdentifier(NostosLspUri.of(virtualFile))
            position = Position(line, character)
        }
        return try {
            server.textDocumentService.signatureHelp(params)
                .get(REQUEST_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: ProcessCanceledException) {
            throw e
        } catch (e: Exception) {
            log.debug("signatureHelp request failed", e)
            null
        }
    }

    companion object {
        private const val REQUEST_TIMEOUT_MS = 500L
        private const val NO_PARAMETERS_TEXT = "<no parameters>"

        /** The opening brackets that each closing bracket may match. */
        private val CLOSING_BRACKETS: Map<IElementType, Set<IElementType>> = mapOf(
            NostosTypes.RPAREN to setOf(NostosTypes.LPAREN),
            NostosTypes.RBRACKET to setOf(NostosTypes.LBRACKET),
            NostosTypes.RBRACE to setOf(NostosTypes.LBRACE, NostosTypes.HASH_LBRACE, NostosTypes.PERCENT_LBRACE),
            NostosTypes.INTERPOLATION_END to setOf(NostosTypes.INTERPOLATION_START),
        )
        private val OPENING_BRACKETS: Set<IElementType> = CLOSING_BRACKETS.values.flatten().toSet()

        /** Tokens that may end the called expression. After any other token, `(` starts a tuple or a group. */
        private val CALLEE_ENDS: Set<IElementType> = setOf(
            NostosTypes.FUNCTION_NAME, NostosTypes.IDENTIFIER, NostosTypes.TYPE_NAME,
            NostosTypes.SELF, NostosTypes.SELF_TYPE, NostosTypes.TO, NostosTypes.FROM, NostosTypes.PANIC,
            NostosTypes.RPAREN, NostosTypes.RBRACKET,
        )
    }
}
