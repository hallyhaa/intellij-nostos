package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.application.ApplicationManager
import com.intellij.openapi.application.WriteAction
import com.intellij.openapi.vfs.VirtualFile
import com.intellij.openapi.vfs.VirtualFileManager
import com.intellij.openapi.vfs.newvfs.BulkFileListener
import com.intellij.openapi.vfs.newvfs.events.VFileEvent
import com.intellij.testFramework.fixtures.BasePlatformTestCase
import org.eclipse.lsp4j.FileChangeType

class NostosOpenFilesTest : BasePlatformTestCase() {

    private val openFiles = NostosOpenFiles()

    private fun open(path: String): VirtualFile =
        myFixture.addFileToProject(path, "main() = 1").virtualFile.also { assertTrue(openFiles.add(it)) }

    private fun write(action: () -> Unit) = WriteAction.runAndWait<Exception> { action() }

    fun testUntouchedFileIsNotRelocated() {
        val file = open("a.nos")
        assertFalse(openFiles.add(file))
        assertEmpty(openFiles.relocated())
    }

    fun testRenamedFileIsRelocatedAndKeepsItsOldPath() {
        val file = open("a.nos")
        val oldPath = file.path
        write { file.rename(this, "b.nos") }

        assertEquals(listOf(file), openFiles.relocated())
        assertEquals(oldPath, openFiles.remove(file))
        assertTrue(openFiles.add(file))
        assertEquals(file.path, openFiles.pathOf(file))
        assertEmpty(openFiles.relocated())
    }

    fun testMovedFileIsRelocated() {
        val file = open("a.nos")
        val target = myFixture.tempDirFixture.findOrCreateDir("sub")
        write { file.move(this, target) }
        assertEquals(listOf(file), openFiles.relocated())
    }

    fun testFileInRenamedDirectoryIsRelocated() {
        val file = open("old/a.nos")
        write { file.parent.rename(this, "new") }
        assertEquals(listOf(file), openFiles.relocated())
    }

    fun testRenameIsReportedAsDeletedAndCreated() {
        val file = open("a.nos")
        val oldPath = file.path
        val changes = changesDuring { file.rename(this, "b.nos") }
        assertEquals(
            listOf(oldPath to FileChangeType.Deleted, file.path to FileChangeType.Created),
            changes,
        )
    }

    fun testMoveIsReportedAsDeletedAndCreated() {
        val file = open("a.nos")
        val oldPath = file.path
        val target = myFixture.tempDirFixture.findOrCreateDir("sub")
        val changes = changesDuring { file.move(this, target) }
        assertEquals(
            listOf(oldPath to FileChangeType.Deleted, file.path to FileChangeType.Created),
            changes,
        )
    }

    fun testRenamedDirectoryIsReportedAsItsNosFiles() {
        val file = open("old/deep/a.nos")
        myFixture.addFileToProject("old/notes.txt", "")
        val oldPath = file.path
        val changes = changesDuring { file.parent.parent.rename(this, "new") }
        assertEquals(
            listOf(oldPath to FileChangeType.Deleted, file.path to FileChangeType.Created),
            changes,
        )
    }

    private fun changesDuring(action: () -> Unit): List<Pair<String, FileChangeType>> {
        val changes = mutableListOf<Pair<String, FileChangeType>>()
        ApplicationManager.getApplication().messageBus.connect(testRootDisposable)
            .subscribe(VirtualFileManager.VFS_CHANGES, object : BulkFileListener {
                override fun after(events: List<VFileEvent>) {
                    events.flatMapTo(changes) { NostosLspServerManager.pathChanges(it) }
                }
            })
        write(action)
        return changes
    }
}
