package com.omniquest.app.webcast

/**
 * 轻量 Fragmented MP4 封装器（零依赖）。
 *
 * - [buildInitSegment]：`ftyp + moov`（含 mvex/trex），描述 H.264 视频轨（track 1，timescale 90kHz）
 *   和可选 AAC-LC 音频轨（track 2，timescale = 采样率）。
 * - [videoFragment] / [audioFragment]：每帧一个 `moof + mdat` 分片，tfdt 使用绝对解码时间，
 *   default-base-is-moof，浏览器 MSE 可逐帧追加，延迟只取决于网络与解码。
 *
 * 编码器输出为 Annex-B（00 00 00 01 起始码），这里转换为 AVCC 4 字节长度前缀，并剔除 SPS/PPS/AUD
 * （已放入 avcC）。
 */
class Fmp4Muxer(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val sps: ByteArray,
    private val pps: ByteArray,
    private val audioSampleRate: Int?,
    private val audioChannels: Int
) {
    private var sequence = 0

    val hasAudio: Boolean get() = audioSampleRate != null

    /** MSE `addSourceBuffer` 用的 MIME。 */
    val mimeType: String
        get() {
            val avc = "avc1.%02X%02X%02X".format(sps[1].toInt() and 0xFF, sps[2].toInt() and 0xFF, sps[3].toInt() and 0xFF)
            return if (hasAudio) "video/mp4; codecs=\"$avc, mp4a.40.2\"" else "video/mp4; codecs=\"$avc\""
        }

    fun buildInitSegment(): ByteArray {
        val w = BoxWriter()
        w.box("ftyp") {
            w.fourcc("isom"); w.u32(0x200)
            w.fourcc("isom"); w.fourcc("iso5"); w.fourcc("iso6"); w.fourcc("avc1"); w.fourcc("mp41")
        }
        w.box("moov") {
            w.fullBox("mvhd", 0, 0) {
                w.u32(0); w.u32(0); w.u32(1000); w.u32(0)
                w.u32(0x00010000); w.u16(0x0100); w.u16(0); w.u32(0); w.u32(0)
                matrix(w)
                repeat(6) { w.u32(0) }
                w.u32(if (hasAudio) 3 else 2)
            }
            videoTrak(w)
            if (hasAudio) audioTrak(w)
            w.box("mvex") {
                trex(w, 1)
                if (hasAudio) trex(w, 2)
            }
        }
        return w.toByteArray()
    }

    /** @param decodeTime90k 绝对时间（90kHz），@param annexB 编码器一帧输出。 */
    fun videoFragment(
        decodeTime90k: Long,
        annexB: ByteArray,
        keyFrame: Boolean,
        duration: Int = 90_000 / fps.coerceAtLeast(1)
    ): ByteArray? {
        val flags = if (keyFrame) 0x02000000 else 0x01010000
        return fragment(1, decodeTime90k, duration, flags, annexB.size) { w ->
            visitAnnexBNals(annexB) { start, end ->
                val type = annexB[start].toInt() and 31
                if (type != 7 && type != 8 && type != 9) {
                    w.u32(end - start)
                    w.bytes(annexB, start, end - start)
                }
            }
        }
    }

    fun audioFragment(decodeTimeSamples: Long, aacFrame: ByteArray): ByteArray =
        checkNotNull(fragment(2, decodeTimeSamples, 1024, 0x02000000, aacFrame.size) { it.bytes(aacFrame) })

    private inline fun fragment(
        trackId: Int,
        baseTime: Long,
        duration: Int,
        sampleFlags: Int,
        estimatedSampleSize: Int,
        payload: (BoxWriter) -> Unit
    ): ByteArray? {
        val w = BoxWriter(estimatedSampleSize + 128)
        var dataOffsetPos = 0
        var sampleSizePos = 0
        w.box("moof") {
            w.fullBox("mfhd", 0, 0) { w.u32(sequence + 1) }
            w.box("traf") {
                w.fullBox("tfhd", 0, 0x020000) { w.u32(trackId) }
                w.fullBox("tfdt", 1, 0) { w.u64(baseTime) }
                w.fullBox("trun", 0, 0x000001 or 0x000100 or 0x000200 or 0x000400) {
                    w.u32(1)
                    dataOffsetPos = w.size()
                    w.u32(0)
                    w.u32(duration)
                    sampleSizePos = w.size()
                    w.u32(0)
                    w.u32(sampleFlags)
                }
            }
        }
        w.patchU32(dataOffsetPos, w.size() + 8)
        val mdatStart = w.size()
        w.box("mdat") { payload(w) }
        val sampleSize = w.size() - mdatStart - 8
        if (sampleSize == 0) return null
        w.patchU32(sampleSizePos, sampleSize)
        sequence++
        return w.toByteArray()
    }

    private fun videoTrak(w: BoxWriter) = w.box("trak") {
        w.fullBox("tkhd", 0, 3) {
            w.u32(0); w.u32(0); w.u32(1); w.u32(0); w.u32(0)
            w.u32(0); w.u32(0); w.u16(0); w.u16(0); w.u16(0); w.u16(0)
            matrix(w)
            w.u32(width shl 16); w.u32(height shl 16)
        }
        w.box("mdia") {
            mdhd(w, 90_000)
            hdlr(w, "vide", "VideoHandler")
            w.box("minf") {
                w.fullBox("vmhd", 0, 1) { w.u16(0); w.u16(0); w.u16(0); w.u16(0) }
                dinf(w)
                w.box("stbl") {
                    w.fullBox("stsd", 0, 0) {
                        w.u32(1)
                        w.box("avc1") {
                            repeat(6) { w.u8(0) }; w.u16(1)
                            w.u16(0); w.u16(0); w.u32(0); w.u32(0); w.u32(0)
                            w.u16(width); w.u16(height)
                            w.u32(0x00480000); w.u32(0x00480000); w.u32(0); w.u16(1)
                            repeat(32) { w.u8(0) }
                            w.u16(0x0018); w.u16(0xFFFF)
                            w.box("avcC") {
                                w.bytes(buildAvcC(sps, pps))
                            }
                        }
                    }
                    emptySampleTables(w)
                }
            }
        }
    }

    private fun audioTrak(w: BoxWriter) = w.box("trak") {
        val sr = audioSampleRate ?: 48_000
        w.fullBox("tkhd", 0, 3) {
            w.u32(0); w.u32(0); w.u32(2); w.u32(0); w.u32(0)
            w.u32(0); w.u32(0); w.u16(0); w.u16(1); w.u16(0x0100); w.u16(0)
            matrix(w)
            w.u32(0); w.u32(0)
        }
        w.box("mdia") {
            mdhd(w, sr)
            hdlr(w, "soun", "SoundHandler")
            w.box("minf") {
                w.fullBox("smhd", 0, 0) { w.u16(0); w.u16(0) }
                dinf(w)
                w.box("stbl") {
                    w.fullBox("stsd", 0, 0) {
                        w.u32(1)
                        w.box("mp4a") {
                            repeat(6) { w.u8(0) }; w.u16(1)
                            w.u32(0); w.u32(0)
                            w.u16(audioChannels); w.u16(16); w.u16(0); w.u16(0)
                            w.u32(sr shl 16)
                            val asc = audioSpecificConfig(sr, audioChannels)
                            w.fullBox("esds", 0, 0) {
                                w.u8(0x03); w.u8(23 + asc.size); w.u16(0); w.u8(0)
                                w.u8(0x04); w.u8(15 + asc.size); w.u8(0x40); w.u8(0x15)
                                w.u8(0); w.u16(0); w.u32(128_000); w.u32(128_000)
                                w.u8(0x05); w.u8(asc.size); w.bytes(asc)
                                w.u8(0x06); w.u8(1); w.u8(2)
                            }
                        }
                    }
                    emptySampleTables(w)
                }
            }
        }
    }

    private fun mdhd(w: BoxWriter, timescale: Int) = w.fullBox("mdhd", 0, 0) {
        w.u32(0); w.u32(0); w.u32(timescale); w.u32(0); w.u16(0x55C4); w.u16(0)
    }

    private fun hdlr(w: BoxWriter, type: String, name: String) = w.fullBox("hdlr", 0, 0) {
        w.u32(0); w.fourcc(type); w.u32(0); w.u32(0); w.u32(0)
        w.bytes(name.toByteArray()); w.u8(0)
    }

    private fun dinf(w: BoxWriter) = w.box("dinf") {
        w.fullBox("dref", 0, 0) { w.u32(1); w.fullBox("url ", 0, 1) {} }
    }

    private fun emptySampleTables(w: BoxWriter) {
        w.fullBox("stts", 0, 0) { w.u32(0) }
        w.fullBox("stsc", 0, 0) { w.u32(0) }
        w.fullBox("stsz", 0, 0) { w.u32(0); w.u32(0) }
        w.fullBox("stco", 0, 0) { w.u32(0) }
    }

    private fun trex(w: BoxWriter, trackId: Int) = w.fullBox("trex", 0, 0) {
        w.u32(trackId); w.u32(1); w.u32(0); w.u32(0); w.u32(0)
    }

    private fun matrix(w: BoxWriter) {
        intArrayOf(0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000).forEach { w.u32(it) }
    }

    companion object {
        private val SAMPLE_RATES = intArrayOf(96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350)

        /** AAC-LC AudioSpecificConfig（objectType=2）。 */
        fun audioSpecificConfig(sampleRate: Int, channels: Int): ByteArray {
            val idx = SAMPLE_RATES.indexOf(sampleRate).let { if (it < 0) 3 else it }
            val v = (2 shl 11) or (idx shl 7) or (channels shl 3)
            return byteArrayOf((v shr 8).toByte(), v.toByte())
        }

        /** 返回 WebCodecs / MSE 使用的 AVC codec 字符串（如 avc1.64002A）。 */
        fun avcCodecString(sps: ByteArray): String =
            "avc1.%02X%02X%02X".format(sps[1].toInt() and 0xFF, sps[2].toInt() and 0xFF, sps[3].toInt() and 0xFF)

        /** 构建 ISO/IEC 14496-15 AVCDecoderConfigurationRecord（用于 MP4 avcC 与 WebCodecs description）。 */
        fun buildAvcC(sps: ByteArray, pps: ByteArray): ByteArray {
            val w = BoxWriter(sps.size + pps.size + 16)
            val profile = sps[1].toInt() and 0xFF
            w.u8(1); w.u8(profile); w.u8(sps[2].toInt() and 0xFF); w.u8(sps[3].toInt() and 0xFF)
            w.u8(0xFF); w.u8(0xE1); w.u16(sps.size); w.bytes(sps)
            w.u8(1); w.u16(pps.size); w.bytes(pps)
            if (profile == 100 || profile == 110 || profile == 122 || profile == 144) {
                w.u8(0xFD); w.u8(0xF8); w.u8(0xF8); w.u8(0)
            }
            return w.toByteArray()
        }

        /** 将 Annex-B 帧转换为 4 字节大端长度前缀的 AVCC 净荷（剔除 SPS/PPS/AUD），无有效视频切片时返回 null。 */
        fun annexBToAvcc(annexB: ByteArray): ByteArray? {
            val w = BoxWriter(annexB.size + 16)
            visitAnnexBNals(annexB) { start, end ->
                val type = annexB[start].toInt() and 31
                if (type != 7 && type != 8 && type != 9) {
                    w.u32(end - start)
                    w.bytes(annexB, start, end - start)
                }
            }
            return if (w.size() > 0) w.toByteArray() else null
        }

        /** 拆分 Annex-B 为 NAL 列表（不含起始码）。 */
        fun splitAnnexB(data: ByteArray): List<ByteArray> = buildList {
            visitAnnexBNals(data) { start, end ->
                add(if (start == 0 && end == data.size) data else data.copyOfRange(start, end))
            }
        }

        private inline fun visitAnnexBNals(data: ByteArray, visit: (Int, Int) -> Unit) {
            var i = 0
            var start = -1
            while (i + 2 < data.size) {
                if (data[i].toInt() == 0 && data[i + 1].toInt() == 0 &&
                    (data[i + 2].toInt() == 1 ||
                        (i + 3 < data.size && data[i + 2].toInt() == 0 && data[i + 3].toInt() == 1))
                ) {
                    var end = i
                    if (start >= 0) {
                        while (end > start && data[end - 1].toInt() == 0) end--
                        if (end > start) visit(start, end)
                    }
                    i += if (data[i + 2].toInt() == 1) 3 else 4
                    start = i
                } else i++
            }
            start = maxOf(0, start)
            if (start < data.size) visit(start, data.size)
        }
    }
}

/** 支持嵌套、自动回填 size 的 MP4 box 写入器。 */
internal class BoxWriter(initialCapacity: Int = 1024) {
    private var buf = ByteArray(initialCapacity)
    private var pos = 0

    fun size() = pos
    fun toByteArray(): ByteArray = buf.copyOf(pos)

    private fun ensure(n: Int) {
        if (pos + n > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, pos + n))
    }

    fun u8(v: Int) { ensure(1); buf[pos++] = v.toByte() }
    fun u16(v: Int) { u8(v ushr 8); u8(v) }
    fun u32(v: Int) { u8(v ushr 24); u8(v ushr 16); u8(v ushr 8); u8(v) }
    fun u64(v: Long) { u32((v ushr 32).toInt()); u32(v.toInt()) }
    fun fourcc(s: String) { s.forEach { u8(it.code) } }
    fun bytes(b: ByteArray, offset: Int = 0, length: Int = b.size) {
        ensure(length)
        System.arraycopy(b, offset, buf, pos, length)
        pos += length
    }

    fun patchU32(at: Int, v: Int) {
        buf[at] = (v ushr 24).toByte(); buf[at + 1] = (v ushr 16).toByte()
        buf[at + 2] = (v ushr 8).toByte(); buf[at + 3] = v.toByte()
    }

    inline fun box(type: String, body: () -> Unit) {
        val start = size()
        u32(0); fourcc(type)
        body()
        patchU32(start, size() - start)
    }

    inline fun fullBox(type: String, version: Int, flags: Int, body: () -> Unit) = box(type) {
        u32((version shl 24) or (flags and 0xFFFFFF))
        body()
    }
}
