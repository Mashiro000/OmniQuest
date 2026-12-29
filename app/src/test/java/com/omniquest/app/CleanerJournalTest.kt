package com.omniquest.app

import com.omniquest.app.cleaner.writeCleanerIndex
import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class CleanerJournalTest {
    @Test fun committedIndexSurvivesUnpublishedWriteAndCanBeReplaced() {
        val root = Files.createTempDirectory("journal").toFile()
        try {
            val index = File(root,"trash.json")
            writeCleanerIndex(index, "before")
            val incomplete = File(root,".trash.json.interrupted.pending")
            incomplete.writeText("truncated")
            assertEquals("before",index.readText())
            writeCleanerIndex(index,"after")
            assertEquals("after",index.readText())
            assertEquals("truncated",incomplete.readText())
            assertEquals(2,root.list()!!.size)
        } finally { root.deleteRecursively() }
    }

    @Test fun failedCommitKeepsExistingDestination() {
        val root = Files.createTempDirectory("journal").toFile()
        try {
            val index = File(root,"occupied").apply { mkdir() }
            val preserved = File(index,"kept").apply { writeText("unchanged") }
            assertTrue(runCatching { writeCleanerIndex(index,"replacement") }.isFailure)
            assertEquals("unchanged",preserved.readText())
            assertEquals(1,root.list()!!.size)
        } finally { root.deleteRecursively() }
    }
}
