package com.omniquest.app

import com.omniquest.app.cleaner.*
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class QuestScanSourcesTest {
    @Test fun packageInventoryRejectsPartialLists() {
        assertNull(parsePackageList("package:org.app uid:1000"))
        assertNull(parsePackageList("package:android uid:1000\nError: no permission"))
        assertEquals(setOf("android", "org.app"), parsePackageList(
            "package:android uid:1000\npackage:org.app uid:12345,1012345"))
    }

    @Test fun nulDirectoryMarkersAndTruncatedTail() {
        val records = mutableListOf<ShizukuStatRecord>()
        val errors = mutableListOf<Int>()
        val markers = mutableListOf<String>()
        parseShizukuStatStream("D\u00001:2:1 3 4 Android/media/pkg/a\nb\u00001:2:1 3 4 Android/data/pkg/c".reader(),
            { records.add(it) }, { errors.add(it) }, { markers.add(it) })
        assertEquals("Android/media/pkg/a\nb", records.single().relative)
        assertEquals(1, errors.size)
        assertEquals(listOf("D"), markers)
        assertNull(parseShizukuStatRecord("1:2:1 3 4 Android/data/../other"))
    }

    @Test fun batchedMetadataNeverConsumesFileNameNewlines() {
        val names = mutableListOf<String>()
        val markers = mutableListOf<String>()
        val raw = "B 2 41fd 1:2:2 10 12\n81b0 2:3:1 5 6\u0000Android/data\u0000Android/data/x/y\nz\u0000END\u0000"
        parseShizukuStatStream(raw.reader(), { names += it.relative }, { fail() }, { markers += it })
        assertEquals(listOf("Android/data/x/y\nz"), names)
        assertEquals(listOf("D", "END"), markers)
    }

    @Test fun archiveMetadataIsBounded() {
        val file = File.createTempFile("quest", ".xapk")
        fun write(text: String) {
            ZipOutputStream(file.outputStream()).use {
                it.putNextEntry(ZipEntry("manifest.json"))
                it.write(text.toByteArray())
                it.closeEntry()
            }
        }
        try {
            write("""{"package_name":"org.test","version_name":"1.5"}""")
            assertEquals("org.test" to "1.5", archivePackage(file))
            write(" ".repeat(262145) + """{"package_name":"org.test"}""")
            assertNull(archivePackage(file))
            write("garbage")
            assertNull(archivePackage(file))
        } finally { file.delete() }
    }
}
