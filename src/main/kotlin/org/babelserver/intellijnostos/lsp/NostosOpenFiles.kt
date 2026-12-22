package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.vfs.VirtualFile
import java.util.concurrent.ConcurrentHashMap

/**
 * The files the server currently considers open, each with the path it was
 * opened under. A [VirtualFile] keeps its identity when it, or a directory above
 * it, is renamed or moved, whereas the server only knows the path it was told.
 */
internal class NostosOpenFiles {

    private val pathsByFile = ConcurrentHashMap<VirtualFile, String>()

    /** Records [file] under its current path. Returns false if it is already open. */
    fun add(file: VirtualFile): Boolean = pathsByFile.putIfAbsent(file, file.path) == null

    /** Forgets [file] and returns the path it was opened under, or null if it was not open. */
    fun remove(file: VirtualFile): String? = pathsByFile.remove(file)

    /** The path [file] was opened under, or null if it is not open. */
    fun pathOf(file: VirtualFile): String? = pathsByFile[file]

    operator fun contains(file: VirtualFile): Boolean = pathsByFile.containsKey(file)

    fun containsPath(path: String): Boolean = pathsByFile.containsValue(path)

    /** The open files whose path is no longer the one they were opened under. */
    fun relocated(): List<VirtualFile> = pathsByFile.filter { (file, path) -> file.path != path }.keys.toList()

    fun clear() = pathsByFile.clear()
}
