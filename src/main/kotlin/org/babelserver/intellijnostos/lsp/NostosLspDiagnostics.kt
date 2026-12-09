package org.babelserver.intellijnostos.lsp

import org.eclipse.lsp4j.Diagnostic

/**
 * The diagnostic message as plain text. LSP 3.18 lets a server send either a
 * string or a MarkupContent here, so lsp4j models it as an Either.
 */
val Diagnostic.messageText: String?
    get() {
        val message = message ?: return null
        return if (message.isLeft) message.left else message.right?.value
    }
