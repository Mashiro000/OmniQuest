package com.omniquest.app

import com.omniquest.app.shizuku.drainProcessErrors
import org.junit.Assert.assertEquals
import org.junit.Test

class ShizukuPipeTest {
    @Test fun errorStreamIsFullyDrainedWithBoundedDiagnostic() {
        val data = "错误".repeat(100_000)
        val reader = data.reader()
        assertEquals(data.take(4096), drainProcessErrors(reader))
        assertEquals(-1, reader.read())
        assertEquals("", drainProcessErrors("".reader()))
    }
}
