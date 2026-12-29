package com.omniquest.app

import com.omniquest.app.cleaner.byteIdentical
import com.omniquest.app.cleaner.mediaAgeBucket
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class SpecializedStorageTest {
    @Test fun mediaTimeBoundaries() {
        val day = 86_400_000L
        assertEquals("日期异常", mediaAgeBucket(-1))
        assertEquals("近 7 天", mediaAgeBucket(7 * day))
        assertEquals("近 30 天", mediaAgeBucket(7 * day + 1))
        assertEquals("近 90 天", mediaAgeBucket(90 * day))
        assertEquals("90 天以前", mediaAgeBucket(90 * day + 1))
    }

    @Test fun fullComparisonHandlesPartialLastBlock() = runBlocking {
        val a = File.createTempFile("original", ".zip")
        val b = File.createTempFile("copy", ".zip")
        try {
            val bytes = ByteArray(131079) { it.toByte() }
            a.writeBytes(bytes)
            b.writeBytes(bytes)
            assertTrue(byteIdentical(a,b))
            bytes[66000]++
            b.writeBytes(bytes)
            assertFalse(byteIdentical(a,b))
            b.delete()
            assertFalse(byteIdentical(a,b))
        } finally {
            a.delete()
            b.delete()
        }
    }
}
