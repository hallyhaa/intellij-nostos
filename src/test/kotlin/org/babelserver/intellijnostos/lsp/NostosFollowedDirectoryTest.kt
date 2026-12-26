package org.babelserver.intellijnostos.lsp

import com.intellij.openapi.application.WriteAction
import com.intellij.testFramework.fixtures.BasePlatformTestCase

class NostosFollowedDirectoryTest : BasePlatformTestCase() {

    private fun write(action: () -> Unit) = WriteAction.runAndWait<Exception> { action() }

    fun testDirectoryIsFollowedWhenItIsRenamedAndRenamedBack() {
        val directory = myFixture.tempDirFixture.findOrCreateDir("above/app")
        val path = directory.path
        val followed = NostosFollowedDirectory(path, directory)
        assertNull(followed.newPath)

        write { directory.rename(this, "program") }
        assertEquals(directory.path, followed.newPath)
        write { directory.parent.rename(this, "new") }
        assertEquals(directory.path, followed.currentPath)

        write { directory.parent.rename(this, "above") }
        write { directory.rename(this, "app") }
        assertNull(followed.newPath)
        assertEquals(path, followed.currentPath)
    }

    fun testDeletedOrUnknownDirectoryKeepsItsPath() {
        val directory = myFixture.tempDirFixture.findOrCreateDir("app")
        val path = directory.path
        val followed = NostosFollowedDirectory(path, directory)
        write { directory.delete(this) }
        assertNull(followed.newPath)
        assertEquals(path, followed.currentPath)
        assertEquals("/nowhere", NostosFollowedDirectory("/nowhere", null).currentPath)
    }
}
