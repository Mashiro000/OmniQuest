package com.omniquest.app

import com.omniquest.app.cleaner.StorageChild
import com.omniquest.app.cleaner.InventoryCounter
import com.omniquest.app.cleaner.parseTree
import com.omniquest.app.cleaner.readTree
import com.omniquest.app.cleaner.treeCommand
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class TreeProgressTest {
    @Test fun countsProtectedAndHiddenPathsWithoutDoubleCountingStandardCache() = runBlocking {
        val counter = InventoryCounter()
        val data = listOf("drwx 0 ./Android", "drwx 0 ./Pictures", "listed 0 .",
            "-rw 4 ./Android/data/pkg/cache/a", "-rw 8 ./Android/data/pkg/files/.cache/b",
            "partial 0 ./Android", "done 0 ./Android", "-rw 13 ./Pictures/.thumbnails/a\nb",
            "done 0 ./Pictures", "finished 0 .").joinToString("\u0000", postfix = "\u0000")
        val tree = parseTree(File("/test"), data.byteInputStream(), framed = true, inventory = counter)
        val stats = counter.snapshot(tree.children.filter { it.partial }.map { it.name })
        assertEquals(3, stats.files)
        assertEquals(2, stats.directories)
        assertEquals(2, stats.hiddenFiles)
        assertEquals(2, stats.androidFiles)
        assertEquals(2, stats.cacheHints)
        assertEquals(21L, stats.cacheHintBytes)
        assertEquals(listOf("Android"), stats.partialRoots)
        counter.reset()
        assertEquals(0, counter.snapshot(emptyList()).files)
    }

    @Test fun localCensusIncludesHiddenPathsAndSkipsSymlinks() = runBlocking {
        val root = Files.createTempDirectory("census").toFile().canonicalFile
        try {
            File(root,".cache").mkdir()
            File(root,".cache/item").writeText("test")
            File(root,"direct").writeText("abc")
            Files.createSymbolicLink(File(root,"link").toPath(), root.toPath())
            val counter = InventoryCounter()
            readTree(root, null, counter)
            val stats = counter.snapshot(emptyList())
            assertEquals(2, stats.files)
            assertEquals(1, stats.directories)
            assertEquals(4L, stats.cacheHintBytes)
        } finally {
            File(root,"link").delete()
            root.deleteRecursively()
        }
    }

    @Test fun listsBeforeWalkingAndKeepsUnknownDistinctFromEmpty() = runBlocking {
        val entries = listOf("drwx 4096 ./a", "drwx 4096 ./b", "-rw 8 ./.hidden", "listed 0 .",
            "-rw 91 ./a/-新\n内容", "done 0 ./a", "partial 0 ./b", "done 0 ./b", "finished 0 .")
        var first: List<StorageChild>? = null
        val data = entries.joinToString("\u0000",postfix = "\u0000").byteInputStream()
        val result = parseTree(File("/test"), data, { if (first == null) first = it }, framed = true)
        assertEquals(3, first!!.size)
        assertTrue(first!!.first().pending)
        assertEquals(99L, result.children.sumOf { it.sizeBytes })
        assertTrue(result.children.single { it.name == "b" }.partial)
        assertTrue(result.children.none { it.pending })
        assertNotNull(result.warning)
    }

    @Test fun rejectsTruncatedAndEscapingRecords() = runBlocking {
        for (bad in listOf("listed 0 .\u0000", "-rw 1 ./../bad\u0000", "-rw 1 ./missing", "-rw -1 ./negative\u0000")) {
            assertTrue(runCatching { parseTree(File("/test"), bad.byteInputStream(), framed = true) }.isFailure)
        }
    }

    @Test fun shellCommandQuotesLiteralNames() {
        val cmd = treeCommand(File("/test/it's @f"))
        assertTrue(cmd.contains("cd '/test/it'\\''s @f'"))
    }

    @Test fun localEnumerationReportsImmediateChildren() = runBlocking {
        val base = Files.createTempDirectory("lens").toFile().canonicalFile
        try {
            val child = File(base,"sub").apply { mkdir() }
            File(child,"data").writeText("abc")
            var announced = false
            val result = readTree(base,null) { if (it.single().pending) announced = true }
            assertTrue(announced)
            assertEquals(3L,result.children.single().sizeBytes)
            assertTrue(readTree(File(base, "absent"),null).unreadable)
        } finally { base.deleteRecursively() }
    }
}
