package com.omniquest.app.phonecast

import com.omniquest.app.omnifiles.*
import org.junit.Assert.*
import org.junit.Test

class PhoneFilesTest {
    @Test fun importUsesOnlySelectedStages() = kotlinx.coroutines.runBlocking {
        val events = mutableListOf<String>()
        suspend fun run(choice: ImportChoice): List<String> {
            events.clear()
            choice.execute({ events.add("install") }, { events.add("data") })
            return events.toList()
        }
        assertEquals(listOf("install","data"), run(ImportChoice()))
        assertEquals(listOf("data"), run(ImportChoice(app=false)))
        assertEquals(listOf("install"), run(ImportChoice(data=false)))
        assertEquals(7L, ImportChoice(app=false).bytes(11,7))
        assertEquals(11L, ImportChoice(data=false).bytes(11,7))
        assertEquals(18L, ImportChoice().bytes(11,7))
        assertTrue(runCatching { run(ImportChoice(false,false)) }.isFailure)
        assertTrue(runCatching { ImportChoice().execute({ error("install") }, { events.add("data") }) }.isFailure)
        assertTrue(events.isEmpty())
    }

    @Test fun baseAndSplits() {
        val result=packagePaths("package:/data/app/base.apk\r\npackage:/data/app/split_arm.apk\nnoise\npackage:/data/app/split_zh.apk")
        assertEquals(listOf("/data/app/base.apk","/data/app/split_arm.apk","/data/app/split_zh.apk"),result)
        assertEquals(listOf("/sdcard/Android/obb/org.game","/sdcard/Android/data/org.game"),dataPaths("org.game"))
        assertTrue(runCatching { dataPaths("../org.game") }.isFailure)
    }

    @Test fun spaceIncludesSafetyMarginAndRoundsUp() {
        assertEquals(512L*1024*1024+320,requiredBytes(100,100))
        assertEquals(512L*1024*1024+3,requiredBytes(1,0))
    }

    @Test fun primaryDisplay() {
        assertEquals("org.real",foreground("Display #2\n topResumedActivity=ActivityRecord{11 u0 org.other/.Main}\nDisplay #0\n mResumedActivity: ActivityRecord{22 u0 org.real/.Main}"))
        assertEquals("com.demo",foreground("mCurrentFocus=Window{abc u0 com.demo/.Entry}"))
        assertEquals("org.game",foreground("topResumedActivity=ActivityRecord{10 u0 org.game/.Activity}"))
        assertNull(foreground("mCurrentFocus=null"))
    }

    @Test fun directEligibilityAndToken() {
        val token=token256()
        assertNotEquals(token,token256())
        assertTrue(validPeer("192.168.0.1",token))
        assertFalse(validPeer("192.168.0.1",token.drop(1)))
        assertFalse(validPeer("127.0.0.1",token))
        assertFalse(validPeer(null,token))
        assertFalse(validPeer("8.8.8.8",token))
        assertFalse(validPeer("192.168.1.400",token))
        assertTrue(chooseDirect("10.0.0.1","10.0.0.2",token,200))
        assertFalse(chooseDirect("10.0.0.1","10.0.0.2",token,403))
        assertFalse(chooseDirect("10.0.0.1","10.0.0.2",token,0))
    }

    @Test fun pathsAndClipboard() {
        listOf("/sdcard","/sdcard/../data","/sdcard//a","/data/app").forEach {
            assertTrue(runCatching { storagePath(it) }.isFailure)
        }
        val root = OmniFileLocation.PhoneDevice("a","phone").path
        val paths=listOf("$root/one","$root/two")
        assertTrue("$root/DCIM".criticalPhoneFolder())
        assertFalse("$root/DCIM/photos".criticalPhoneFolder())
        val move=OmniFileClipboard(paths,true)
        assertTrue(move.validFor("a"))
        assertFalse(move.validFor("b"))
        assertFalse(move.validFor(null))
        assertEquals(paths.takeLast(1),move.afterPaste(setOf(paths.first()))?.paths)
        assertNull(move.afterPaste(paths.toSet()))
        assertEquals(paths,move.copy(isMove=false).afterPaste(paths.toSet())?.paths)
    }

    @Test fun onlySafeCompleteTarReachesExtractor() = kotlinx.coroutines.runBlocking {
        fun archive(name: String, type: Char = '0'): ByteArray {
            val h = ByteArray(512)
            fun set(offset: Int, text: String) { text.toByteArray().copyInto(h,offset) }
            set(0,name)
            set(124,"00000000003")
            set(148,"        ")
            h[156] = type.code.toByte()
            set(257,"ustar")
            val checksum = h.sumOf { it.toInt() and 255 }
            set(148,checksum.toString(8).padStart(6,'0'))
            h[154] = 0
            return h + "abc".toByteArray() + ByteArray(509+1024)
        }
        val valid = archive("游戏/save")
        val output=java.io.ByteArrayOutputStream()
        var bytes=0L
        relayTar(valid.inputStream(),output) { bytes+=it }
        assertEquals(3L,bytes)
        assertArrayEquals(valid,output.toByteArray())
        for (bad in listOf(archive("../evil"),archive("/absolute"),archive("link",'2'),
            valid.copyOf(600),valid.clone().apply { this[7]=42 })) {
            assertTrue(runCatching { relayTar(bad.inputStream(),output) {} }.isFailure)
        }
    }
}
