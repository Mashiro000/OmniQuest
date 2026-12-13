package com.omniquest.app.webcast

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebCastLowLatencyTest {

    @Test
    fun targetFpsLinksRefreshRateForCast2() {
        val initial = WebCastConfig(source = WebCastSource.ADB, fps = 60, adbRefreshRate = 0)
        val at120 = initial.withTargetFps(120)
        assertEquals(120, at120.fps)
        assertEquals(120, at120.adbRefreshRate)

        val at90 = initial.withTargetFps(90)
        assertEquals(90, at90.fps)
        assertEquals(90, at90.adbRefreshRate)

        // Switching from projection (120 fps) to Cast 2.0 should also lift refresh rate.
        val switched = WebCastConfig(source = WebCastSource.PROJECTION, fps = 120, adbRefreshRate = 0)
            .withSource(WebCastSource.ADB)
        assertEquals(WebCastSource.ADB, switched.source)
        assertEquals(120, switched.adbRefreshRate)
    }

    @Test
    fun refreshRateLinksTargetFpsBidirectionallyForCast2() {
        val initial = WebCastConfig(source = WebCastSource.ADB, fps = 60, adbRefreshRate = 0)
        val at120Hz = initial.withAdbRefreshRate(120)
        assertEquals(120, at120Hz.adbRefreshRate)
        assertEquals(120, at120Hz.fps)

        val at90Hz = initial.withAdbRefreshRate(90)
        assertEquals(90, at90Hz.adbRefreshRate)
        assertEquals(90, at90Hz.fps)

        // Setting 72Hz when already at 120fps should keep fps intact.
        val lowered = at120Hz.withAdbRefreshRate(72)
        assertEquals(72, lowered.adbRefreshRate)
        assertEquals(120, lowered.fps)
    }

    @Test
    fun remotePatchValidatesWhitelistAndLinks120Fps() {
        val base = WebCastConfig(source = WebCastSource.ADB, resolution = WebCastResolution.HD_720, fps = 60, bitrateMbps = 6)
        val patched = base.applyRemotePatch(resolutionId = "1080p", targetFps = 120, targetBitrateMbps = null, targetRefreshRate = null)
        assertEquals(WebCastResolution.FHD_1080, patched.resolution)
        assertEquals(WebCastResolution.FHD_1080.suggestedMbps, patched.bitrateMbps)
        assertEquals(120, patched.fps)
        assertEquals(120, patched.adbRefreshRate)

        val invalidIgnored = patched.applyRemotePatch(resolutionId = "9999p", targetFps = 240, targetBitrateMbps = 999, targetRefreshRate = 144)
        assertEquals(patched, invalidIgnored)
    }

    @Test
    fun targetFpsDoesNotOverrideRefreshRateInProjectionMode() {
        val initial = WebCastConfig(source = WebCastSource.PROJECTION, fps = 30, adbRefreshRate = 0)
        val updated = initial.withTargetFps(120)
        assertEquals(120, updated.fps)
        assertEquals(0, updated.adbRefreshRate)
    }

    @Test
    fun annexBToAvccStripsParameterSetsAndAud() {
        val annexB = byteArrayOf(
            0, 0, 0, 1, 0x09, 0x10,                         // AUD (type 9)
            0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1F,             // SPS (type 7)
            0, 0, 0, 1, 0x68, 0xCE.toByte(), 0x3C, 0x80.toByte(), // PPS (type 8)
            0, 0, 1, 0x65, 0x11, 0x22, 0x33                 // IDR (type 5, 3-byte start code)
        )
        val avcc = Fmp4Muxer.annexBToAvcc(annexB)
        assertNotNull(avcc)
        assertArrayEquals(
            byteArrayOf(0, 0, 0, 4, 0x65, 0x11, 0x22, 0x33),
            avcc
        )

        val configOnly = byteArrayOf(0, 0, 0, 1, 0x67, 0x42, 0x00, 0x1F)
        assertNull(Fmp4Muxer.annexBToAvcc(configOnly))
    }

    @Test
    fun buildAvcCAndCodecStringMatchSps() {
        val sps = byteArrayOf(0x67, 0x64, 0x00, 0x2A, 0xAC.toByte())
        val pps = byteArrayOf(0x68, 0xEE.toByte(), 0x3C, 0x80.toByte())
        assertEquals("avc1.64002A", Fmp4Muxer.avcCodecString(sps))
        val avcC = Fmp4Muxer.buildAvcC(sps, pps)
        // High profile (100 = 0x64) includes 4-byte chroma/bitdepth extension
        assertEquals(1, avcC[0].toInt())
        assertEquals(0x64, avcC[1].toInt())
        assertEquals(0x2A, avcC[3].toInt())
        assertEquals(6 + 2 + sps.size + 1 + 2 + pps.size + 4, avcC.size)
    }

    @Test
    fun packRawFrameEncodesHeaderAndPayload() {
        val payload = byteArrayOf(0x01, 0x02, 0x03)
        val ts = 0x0000_0001_0203_0405L
        val packet = packRawFrame(1, 1, ts, payload)
        assertEquals(13, packet.size)
        assertEquals(1, packet[0].toInt())
        assertEquals(1, packet[1].toInt())
        assertEquals(0x00, packet[2].toInt())
        assertEquals(0x01, packet[5].toInt())
        assertEquals(0x02, packet[6].toInt())
        assertEquals(0x03, packet[7].toInt())
        assertEquals(0x04, packet[8].toInt())
        assertEquals(0x05, packet[9].toInt())
        assertArrayEquals(payload, packet.copyOfRange(10, 13))
    }

    @Test
    fun continuousGopBufferRejectsDeltaWithoutKeyAndInvalidatesOnSkippedFrames() {
        val gop = ContinuousGopBuffer(maxVideoFrames = 4, maxBytes = 1024)

        // Delta frame before any IDR must not enter GOP.
        gop.offerVideo(byteArrayOf(0x41, 0x01), keyFrame = false)
        assertFalse(gop.isValid)
        assertNull(gop.snapshot())

        // IDR + 2 consecutive P frames + audio stays valid and complete.
        val idr = byteArrayOf(0x65, 0x10)
        val p1 = byteArrayOf(0x41, 0x11)
        val p2 = byteArrayOf(0x41, 0x12)
        val aud = byteArrayOf(0xFF.toByte(), 0xF1.toByte())
        gop.offerVideo(idr, keyFrame = true)
        gop.offerVideo(p1, keyFrame = false)
        gop.offerAudio(aud)
        gop.offerVideo(p2, keyFrame = false)
        assertTrue(gop.isValid)
        assertEquals(3, gop.videoFrameCount)
        val snap = gop.snapshot()
        assertNotNull(snap)
        assertEquals(4, snap!!.first.size)

        // Simulating idle skipped P-frame: invalidate() must purge the stale IDR so late joiners never freeze.
        gop.invalidate()
        assertFalse(gop.isValid)
        assertNull(gop.snapshot())
        gop.offerVideo(byteArrayOf(0x41, 0x13), keyFrame = false)
        assertFalse(gop.isValid)

        // Next fresh IDR starts a clean continuous GOP again.
        gop.offerVideo(idr, keyFrame = true)
        assertTrue(gop.isValid)
        assertEquals(1, gop.videoFrameCount)
    }

    @Test
    fun continuousGopBufferInvalidatesWhenExceedingMaxFrames() {
        val gop = ContinuousGopBuffer(maxVideoFrames = 2, maxBytes = 1024)
        gop.offerVideo(byteArrayOf(1), keyFrame = true)
        gop.offerVideo(byteArrayOf(2), keyFrame = false)
        assertTrue(gop.isValid)

        // 3rd video frame exceeds maxVideoFrames=2 -> invalidates instead of keeping broken tail.
        gop.offerVideo(byteArrayOf(3), keyFrame = false)
        assertFalse(gop.isValid)
        assertNull(gop.snapshot())
    }

    @Test
    fun setStreamDoesNotTriggerKeyFrameWhenNoViewersAreWaiting() {
        val reasons = mutableListOf<KeyFrameReason>()
        val server = QuestWebCastServer(
            pageHtml = "ok".toByteArray(),
            onKeyFrameNeeded = { reasons.add(it) },
            onViewersChanged = {},
            statusJson = { "{}" },
            cacheGop = true
        )
        // Initial stream setup before any viewer connects must NOT trigger a keyframe/rehandshake!
        server.setStream(byteArrayOf(0, 0, 0, 8), """{"mode":"fmp4"}""", """{"mode":"raw"}""")
        assertTrue(reasons.isEmpty())
    }

    @Test
    fun visualAndStreamSyncFieldsRoundTripInRemotePatch() {
        val initial = WebCastConfig(source = WebCastSource.ADB)
        val updated = initial.applyRemotePatch(
            resolutionId = "1440p",
            targetFps = 90,
            targetBitrateMbps = 24,
            cropId = "square",
            fitId = "cover",
            targetRotation = 180,
            targetMirrored = true,
            bgId = "ambient"
        )
        assertEquals(WebCastResolution.QHD_1440, updated.resolution)
        assertEquals(90, updated.fps)
        assertEquals(90, updated.adbRefreshRate)
        assertEquals(24, updated.bitrateMbps)
        assertEquals(WebCastCropMode.EYE_SQUARE, updated.defaultCrop)
        assertEquals("square", updated.resolvedViewerCrop(capturesCompositor = true))
        assertEquals(WebCastFitMode.COVER, updated.fitMode)
        assertEquals(180, updated.rotation)
        assertTrue(updated.mirrored)
        assertEquals(WebCastBgMode.AMBIENT, updated.bgMode)

        val syncJson = updated.toSyncJson(capturesCompositor = true)
        assertTrue(syncJson.contains("\"res\":\"1440p\""))
        assertTrue(syncJson.contains("\"fps\":90"))
        assertTrue(syncJson.contains("\"bitrate\":24"))
        assertTrue(syncJson.contains("\"crop\":\"square\""))
        assertTrue(syncJson.contains("\"fit\":\"cover\""))
        assertTrue(syncJson.contains("\"rotation\":180"))
        assertTrue(syncJson.contains("\"mirrored\":true"))
        assertTrue(syncJson.contains("\"bg\":\"ambient\""))
    }
}
