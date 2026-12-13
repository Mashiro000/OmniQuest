package com.omniquest.app.omnifiles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class OmniFileDropValidationTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun oldAndroidDataPageCannotAcceptDropAfterGoingBack() {
        val root = "/storage/emulated/0"
        val androidData = "$root/Android/data"
        assertFalse(isCurrentFileDropPage(androidData, root, androidData))
        assertFalse(isCurrentFileDropPage(androidData, root, root))
        assertFalse(isCurrentFileDropPage(root, root, androidData))
        assertTrue(isCurrentFileDropPage(root, root, root))
    }

    @Test
    fun dropRejectsSelfAndDescendantsButAllowsSimilarSiblingNames() {
        val source = "/storage/emulated/0/Folder"
        assertFalse(canMoveIntoFileFolder(source, "$source/"))
        assertFalse(canMoveIntoFileFolder(source, "$source/../Folder/Subfolder"))
        assertTrue(canMoveIntoFileFolder(source, "${source} 2"))
    }

    @Test
    fun undoRestoresFolderAndItsContents() {
        val moved = temp.newFolder("moved")
        val original = moved.resolveSibling("original")
        moved.resolve("note.txt").writeText("existing contents")

        assertTrue(restoreLocalFileMoveWithoutReplacing(moved, original))
        assertFalse(moved.exists())
        assertEquals("existing contents", original.resolve("note.txt").readText())
    }

    @Test
    fun undoLeavesBothFilesIntactWhenOriginalPathIsOccupied() {
        val moved = temp.newFile("moved.txt").apply { writeText("moved item") }
        val original = temp.newFile("original.txt").apply { writeText("new item") }

        assertFalse(restoreLocalFileMoveWithoutReplacing(moved, original))
        assertEquals("moved item", moved.readText())
        assertEquals("new item", original.readText())
    }
}
