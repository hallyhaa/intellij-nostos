package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.vfs.LocalFileSystem
import com.intellij.openapi.vfs.VirtualFile

/**
 * The directory at [path], followed when it, or a directory above it, is renamed
 * or moved. A [VirtualFile] keeps its identity then, whereas a path goes stale.
 */
internal class NostosFollowedDirectory(
    val path: String,
    private val file: VirtualFile? = LocalFileSystem.getInstance().findFileByPath(path),
) {
    private val initialPath = file?.path

    /** Where the directory is now, or null if it is still at [path] or no longer exists. */
    val newPath: String? get() = file?.takeIf { it.isValid }?.path?.takeIf { it != initialPath }

    val currentPath: String get() = newPath ?: path
}
