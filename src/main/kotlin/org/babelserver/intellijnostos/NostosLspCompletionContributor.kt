package org.babelserver.intellijnostos

import com.intellij.codeInsight.completion.*
import com.intellij.codeInsight.completion.PrioritizedLookupElement
import com.intellij.codeInsight.lookup.LookupElement
import com.intellij.codeInsight.lookup.LookupElementBuilder
import com.intellij.openapi.diagnostic.Logger
import com.intellij.openapi.editor.Document
import com.intellij.openapi.progress.ProcessCanceledException
import com.intellij.openapi.util.TextRange
import com.intellij.patterns.PlatformPatterns
import com.intellij.psi.PsiElement
import com.intellij.psi.PsiFile
import com.intellij.psi.util.PsiTreeUtil
import com.intellij.util.PlatformIcons
import com.intellij.util.ProcessingContext
import org.babelserver.intellijnostos.lsp.NostosLspServerManager
import org.babelserver.intellijnostos.lsp.NostosLspUri
import org.babelserver.intellijnostos.lsp.isNostosReplFile
import org.babelserver.intellijnostos.psi.NostosGenericType
import org.babelserver.intellijnostos.psi.NostosSimpleType
import org.babelserver.intellijnostos.psi.NostosUseDecl
import org.babelserver.intellijnostos.psi.NostosVarPattern
import org.eclipse.lsp4j.*
import org.eclipse.lsp4j.jsonrpc.messages.Either
import java.util.concurrent.TimeUnit
import javax.swing.Icon

/**
 * Completion from nostos-lsp. After a dot it gives the members of a value or a
 * module. Elsewhere it adds what the plugin's own completion leaves out: the
 * functions in the standard library, and names that must be imported first. It
 * therefore runs before the others.
 */
class NostosLspCompletionContributor : CompletionContributor() {

    override fun beforeCompletion(context: CompletionInitializationContext) {
        // The server must know about the dot before it is asked for members.
        context.project.getServiceIfCreated(NostosLspServerManager::class.java)?.flushPendingChanges()

        val offset = context.startOffset
        val doc = context.editor.document
        if (offset > 0 && doc.getText(TextRange(offset - 1, offset)) == ".") {
            context.dummyIdentifier = CompletionInitializationContext.DUMMY_IDENTIFIER_TRIMMED
        }
    }

    init {
        extend(
            CompletionType.BASIC,
            PlatformPatterns.psiElement().withLanguage(NostosLanguage),
            LspCompletionProvider()
        )
    }

    private class LspCompletionProvider : CompletionProvider<CompletionParameters>() {

        private val log = Logger.getInstance(LspCompletionProvider::class.java)

        override fun addCompletions(
            parameters: CompletionParameters,
            context: ProcessingContext,
            result: CompletionResultSet
        ) {
            val file = parameters.originalFile
            val document = file.viewProvider.document ?: return
            val text = document.charsSequence
            val caret = parameters.offset.coerceAtMost(document.textLength)
            if (NostosQuotePlace.at(text, caret).isInText) return

            var wordStart = caret
            while (wordStart > 0 && (text[wordStart - 1].isLetterOrDigit() || text[wordStart - 1] == '_')) wordStart--
            val prefixed = result.withPrefixMatcher(
                result.prefixMatcher.cloneWithPrefix(text.substring(wordStart, caret))
            )
            if (wordStart > 0 && text[wordStart - 1] == '.') {
                // Asked right after the dot, the server gives all members.
                addMembers(processCompletionItems(request(file, document, wordStart)), prefixed)
                return
            }

            // The plugin knows local names and what is imported within the project.
            val offered = mutableSetOf<String>()
            result.runRemainingContributors(parameters) {
                offered.add(it.lookupElement.lookupString)
                result.passResult(it)
            }
            val position = parameters.position
            // Not in an import, nor where a new name is given
            if (PsiTreeUtil.getParentOfType(position, NostosUseDecl::class.java, NostosVarPattern::class.java) != null) return
            val typesOnly =
                PsiTreeUtil.getParentOfType(position, NostosSimpleType::class.java, NostosGenericType::class.java) != null
            val visible = NostosModules.visibleDeclarations(position).mapTo(HashSet()) { it.first }

            for ((module, declaration) in NostosModules.exportsOfOtherFiles(position, typesOnly)) {
                val name = declaration.name ?: continue
                if (name in offered || name in visible) continue
                val element = LookupElementBuilder.create(declaration, name)
                    .withIcon(declarationIcon(declaration))
                prefixed.addElement(imported(element, module, name))
            }

            // The server takes everything after a dot on the line for members of what stands before it.
            val lineStart = document.getLineStartOffset(document.getLineNumber(caret))
            if (text.subSequence(lineStart, wordStart).contains('.')) return
            val items = request(file, document, caret)
            // A full answer leaves out names that a longer prefix would bring in.
            if (items.size >= SERVER_LIMIT) result.restartCompletionOnAnyPrefixChange()
            for (item in processCompletionItems(items)) {
                if (item.label in offered || typesOnly && item.kind != CompletionItemKind.Class) continue
                fillIn(item, position, visible)?.let(prefixed::addElement)
            }
        }

        /**
         * A suggestion for [item], or null if its name cannot be used at [position].
         * The server suggests everything it knows, also what is private. It also
         * suggests keywords, but some of them do not exist in Nostos, and the plugin
         * has its own.
         */
        private fun fillIn(item: CompletionItem, position: PsiElement, visible: Set<String>): LookupElement? {
            val module = when (item.kind) {
                CompletionItemKind.Keyword -> return null
                CompletionItemKind.EnumMember -> {
                    if (item.label !in visible && NostosModules.hasVariant(position.project, item.label)) return null
                    emptyList()
                }
                CompletionItemKind.Class -> moduleOf(item.detail.orEmpty())
                else -> moduleOf(QUALIFIED_NAME.find(item.detail.orEmpty())?.groupValues?.get(1).orEmpty())
            }
            val element = lookupElement(item)
            return when {
                module.isEmpty() || NostosModules.isImportedFromOutside(position, module, item.label) ->
                    PrioritizedLookupElement.withPriority(element, FILL_IN_PRIORITY)
                module.first() == NostosModules.STDLIB -> imported(element, module, item.label)
                else -> null
            }
        }

        private fun moduleOf(qualifiedName: String) = qualifiedName.split('.').dropLast(1)

        /** [element] as a suggestion that also imports [name] from [module]. */
        private fun imported(element: LookupElementBuilder, module: List<String>, name: String): LookupElement =
            PrioritizedLookupElement.withPriority(
                element.withTailText(" (${module.joinToString(".")})", true)
                    .withInsertHandler(NostosImportInsertHandler(module, name)),
                IMPORT_PRIORITY,
            )

        private fun addMembers(items: List<CompletionItem>, result: CompletionResultSet) {
            for ((index, item) in items.withIndex()) {
                val priority = (items.size - index).toDouble()
                result.addElement(PrioritizedLookupElement.withPriority(lookupElement(item), priority))
            }
        }

        private fun lookupElement(item: CompletionItem) =
            LookupElementBuilder.create(plainInsertText(item))
                .withLookupString(item.filterText ?: item.label)
                .withPresentableText(item.label)
                .withTypeText(item.detail)
                .withIcon(lspKindToIcon(item.kind))

        /** What the server answers at [offset], or nothing if it is not running or fails. */
        private fun request(file: PsiFile, document: Document, offset: Int): List<CompletionItem> {
            val server = file.project.getServiceIfCreated(NostosLspServerManager::class.java)
                ?.activeServer ?: return emptyList()
            val virtualFile = file.virtualFile ?: return emptyList()
            if (isNostosReplFile(virtualFile)) return emptyList()
            val line = document.getLineNumber(offset)
            val position = Position(line, offset - document.getLineStartOffset(line))
            return try {
                val response = server.textDocumentService
                    .completion(CompletionParams(TextDocumentIdentifier(NostosLspUri.of(virtualFile)), position))
                    .get(COMPLETION_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                when {
                    response == null -> emptyList()
                    response.isRight -> response.right?.items ?: emptyList()
                    else -> response.left ?: emptyList()
                }
            } catch (e: ProcessCanceledException) {
                throw e
            } catch (e: Exception) {
                log.debug("LSP completion request failed", e)
                emptyList()
            }
        }
    }

    companion object {
        private const val COMPLETION_TIMEOUT_MS = 1_500L

        /** The most items that nostos-lsp gives for a name without a dot in front. */
        private const val SERVER_LIMIT = 200

        /** Below the names that the plugin finds itself. */
        private const val FILL_IN_PRIORITY = -1.0

        /** Last, since these also add an import. */
        private const val IMPORT_PRIORITY = -2.0

        /** The full name at the end of the description of a function, as in `Int -> Int (shapes.area/Int)`. */
        private val QUALIFIED_NAME = Regex("""\((\w+(?:\.\w+)+)(?:/.*)?\)$""")

        internal fun processCompletionItems(items: List<CompletionItem>): List<CompletionItem> =
            items
                .filter { !it.label.startsWith(":") }
                .sortedWith(compareByDescending<CompletionItem> { lspKindToPriority(it.kind) }
                    .thenBy { it.sortText ?: it.label })

        internal fun plainInsertText(item: CompletionItem): String {
            val raw = item.insertText ?: item.label
            if (item.insertTextFormat != InsertTextFormat.Snippet) return raw
            return raw.replace(Regex("\\$\\{\\d+:([^}]*)}"), "$1").replace(Regex("\\$\\d+"), "")
        }

        internal fun lspKindToPriority(kind: CompletionItemKind?): Double = when (kind) {
            CompletionItemKind.Field, CompletionItemKind.Property -> 20.0
            CompletionItemKind.Method -> 10.0
            CompletionItemKind.Function -> 5.0
            else -> 0.0
        }

        internal fun lspKindToIcon(kind: CompletionItemKind?): Icon? = when (kind) {
            CompletionItemKind.Function, CompletionItemKind.Method -> PlatformIcons.FUNCTION_ICON
            CompletionItemKind.Variable -> PlatformIcons.VARIABLE_ICON
            CompletionItemKind.Field, CompletionItemKind.Property -> PlatformIcons.FIELD_ICON
            CompletionItemKind.Class, CompletionItemKind.Struct -> PlatformIcons.CLASS_ICON
            CompletionItemKind.Interface -> PlatformIcons.INTERFACE_ICON
            CompletionItemKind.Module -> PlatformIcons.PACKAGE_ICON
            CompletionItemKind.Enum, CompletionItemKind.EnumMember -> PlatformIcons.ENUM_ICON
            CompletionItemKind.Constant -> PlatformIcons.FIELD_ICON
            CompletionItemKind.TypeParameter -> PlatformIcons.PARAMETER_ICON
            else -> null
        }
    }
}
