package com.shilapi.xcertplay.media

import org.junit.Assert.*
import org.junit.Test

class MusicPacketOrderTest {
    private val played = mutableListOf<Int>()
    private val order = MusicPacketOrder<Int> { played.add(it) }
    private fun send(n: Int) = order.offer(n and 0xffff, n*1024,n,0)

    @Test fun outOfOrderAndDuplicate() {
        listOf(1,3,3,2,3,4).forEach(::send)
        assertEquals((1..4).toList(),played)
        assertEquals(2L,order.rejected)
    }
    @Test fun wraparound() {
        listOf(65534,65536,65535,65537).forEach(::send)
        assertEquals((65534..65537).toList(),played)
    }
    @Test fun lossDoesNotBlockTailOrPlayLateAudio() {
        send(10);send(12)
        order.expire(44_000_000)
        assertEquals(listOf(10),played)
        order.expire(46_000_000)
        send(11);send(13)
        assertEquals(listOf(10,12,13),played)
    }
    @Test fun restartAfterDiscontinuity() {
        send(500)
        (0..6).forEach(::send)
        assertEquals(6,played.last())
    }
    @Test fun fixedSequenceCounter() {
        for (i in 0..4) order.offer(0,i*1024,i,0)
        assertEquals((0..4).toList(),played)
    }
}
