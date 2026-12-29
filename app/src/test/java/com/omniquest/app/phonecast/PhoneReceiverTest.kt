package com.omniquest.app.phonecast

import com.omniquest.app.phonecast.receive.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class PhoneReceiverTest {
    private fun msg(first: String, seq: Int, data: String="", extra: String=""):String =
        "$first\r\nCSeq: $seq\r\n${extra}Content-Length: ${data.length}\r\n\r\n$data"

    @Test fun negotiatePlayAndCloseTwice() {
        for (hd in listOf(false,true)) for (fast in listOf(false,true)) {
            val requests = msg("OPTIONS * RTSP/1.0",1) +
                msg("RTSP/1.0 200 OK",1) +
                msg("GET_PARAMETER rtsp://host RTSP/1.0",2,"wfd_video_formats\r\nwfd_client_rtp_ports\r\nwfd_content_protection\r\n") +
                msg("SET_PARAMETER rtsp://host RTSP/1.0",3,"wfd_presentation_URL: rtsp://host/live none\r\n") +
                msg("SET_PARAMETER rtsp://host RTSP/1.0",4,"wfd_trigger_method: SETUP\r\n") +
                msg("RTSP/1.0 200 OK",2,extra="Session: foo;timeout=60\r\n") +
                msg("RTSP/1.0 200 OK",3) +
                msg("GET_PARAMETER rtsp://host RTSP/1.0",5) +
                msg("SET_PARAMETER rtsp://host RTSP/1.0",6,"wfd_trigger_method: TEARDOWN\r\n")
            var starts=0
            val out=ByteArrayOutputStream()
            WfdSession(19000,hd,fast).run(requests.byteInputStream(),out) { starts++ }
            assertEquals(1,starts)
            val reply=out.toString()
            for (field in listOf("client_port=19000","SETUP rtsp://host/live","PLAY rtsp://host/live",
                "Session: foo\r\n","wfd_content_protection: none","CSeq: 6"))
                assertTrue(field,reply.contains(field))
            val fmt=reply.substringAfter("wfd_video_formats: ").substringBefore("\r").split(" ")
            val mask=fmt[4].toInt(16)
            assertEquals(true,mask and 32 != 0)
            assertEquals(fast,mask and 64 != 0)
            assertEquals(hd,mask and 128 != 0)
            assertEquals(hd && fast,mask and 256 != 0)
            assertEquals((if(hd) 7 else 5) + (if(fast) 1 else 0),fmt[0].toInt(16) shr 3)
            if(hd && fast) assertEquals("10",fmt[3])
        }
    }

    @Test fun malformedControlFrames() {
        for (s in listOf("OPTIONS * RTSP/1.0\r\nCSeq: 1\r\nContent-Length: 99999999\r\n\r\n","a".repeat(5000))) {
            assertTrue(runCatching { WfdSession(19000,false).run(s.byteInputStream(),ByteArrayOutputStream()) {} }.isFailure)
        }
    }

    @Test fun rtpExtensionsAndPadding() {
        val packet=ByteArray(12+8+188+2)
        packet[0]=0xb0.toByte()
        packet[1]=33
        packet[15]=1
        packet[20]=0x47
        packet[packet.lastIndex]=2
        assertEquals(20..207,tsPayload(packet,packet.size))
        for(n in 0..19) assertNull(tsPayload(packet,n))
        packet[1]=12
        assertNull(tsPayload(packet,packet.size))
    }
}
