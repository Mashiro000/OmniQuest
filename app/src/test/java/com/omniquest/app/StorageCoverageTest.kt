package com.omniquest.app

import com.omniquest.app.cleaner.*
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class StorageCoverageTest {
    @Test fun recentCacheIsVisibleButNeverEligible() {
        val count = CoverageCounter()
        repeat(978) { assertFalse(count.eligible("cache/$it", 4, 86399999)) }
        assertEquals(ScanCoverage(978,3912,978,3912),count.snapshot())
        assertFalse(count.eligible("cache/1", 4, 86400000))
        assertTrue(count.eligible("cache/old", 10, 86400000))
        assertEquals(979,count.files)
    }

    @Test fun deepTreeAndMissingDirectory() = runBlocking {
        val root = Files.createTempDirectory("tree").toFile().canonicalFile
        try {
            val deep = File(root,"games/a/b/c/d/e/f/g").apply { mkdirs() }
            File(deep,"file").writeBytes(ByteArray(354))
            Files.createSymbolicLink(File(deep,"loop").toPath(),root.toPath())
            val tree = readTree(root,null)
            assertEquals(354L,tree.children.single().sizeBytes)
            assertTrue(tree.children.single().partial)
            assertNotNull(readTree(File(root,"missing"),null).warning)
        } finally { Files.walk(root.toPath()).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) } } }
    }

    @Test fun shellRecordsPreserveNamesAndAllChildren() = runBlocking {
        val data = (1..9).joinToString("") { "drwx 4096 Dir $it\u0000-rw 12 Dir $it/a\nb\u0000" }
        val tree = parseTree(File("/sdcard"),data.byteInputStream())
        assertEquals(9,tree.children.size)
        assertEquals(108L,tree.children.sumOf { it.sizeBytes })
    }
}
