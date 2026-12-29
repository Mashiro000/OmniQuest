package com.shilapi.xcertplay.media

/** Small UDP reorder window before loss accounting. In-order audio is never held back. */
internal class MusicPacketOrder<T>(private val emit: (T) -> Unit) {
    private val waiting = mutableMapOf<Int, Pair<Int,T>>()
    private var expected = -1
    private var deadline = 0L
    private var lastSample = 0
    private var late = -1
    private var lateRun = 0
    @Volatile var rejected = 0L
        private set
    @Volatile var recovered = 0L
        private set

    @Synchronized
    fun offer(sequence: Int, sample: Int, value: T, now: Long) {
        if (expected < 0) expected = sequence
        val distance = (sequence - expected) and 0xffff
        if (distance >= 0x8000) {
            // Some wired senders keep a constant sequence counter. An advancing
            // timestamp distinguishes that case from a repeated datagram.
            if (distance == 0xffff && sample - lastSample > 0 && waiting.isEmpty()) {
                expected = sequence
            } else {
                lateRun = if (sequence == ((late+1) and 0xffff)) lateRun+1 else 1
                late = sequence
                if (lateRun < 4) { rejected++; return }
                waiting.clear()
                expected = sequence
            }
        }
        lateRun = 0
        if (waiting.containsKey(sequence)) { rejected++; return }
        if (waiting.isEmpty()) deadline = now + 45_000_000L
        if (sequence == expected && waiting.isNotEmpty()) recovered++
        waiting[sequence] = sample to value
        drain(now, distance in 8..32767)
    }

    @Synchronized fun expire(now: Long) = drain(now,false)

    private fun drain(now: Long, force: Boolean) {
        while (waiting.isNotEmpty()) {
            if (expected !in waiting) {
                if (!force && waiting.size < 8 && now < deadline) return
                expected = waiting.keys.minBy { (it-expected) and 0xffff }
            }
            val item = waiting.getValue(expected)
            waiting.remove(expected)
            expected = (expected+1) and 0xffff
            lastSample = item.first
            emit(item.second)
        }
    }
}
