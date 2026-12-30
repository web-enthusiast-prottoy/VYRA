package dev.airdesk.vr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.min

class PcStreamProtocolTest {
    @Test fun macCodeRecognition() {
        assertTrue(PcStreamProtocol.isMacCode("13572468"))
        assertTrue(PcStreamProtocol.isMacCode("  00112233  "))
        assertFalse(PcStreamProtocol.isMacCode("1234567"))
        assertFalse(PcStreamProtocol.isMacCode("usb"))
        assertNull(PcStreamProtocol.parseAddress("13572468"))
    }

    @Test fun macWirelessTargetParsing() {
        assertEquals(PcStreamProtocol.MacTarget("13572468", null, 8765), PcStreamProtocol.parseMacTarget("13572468"))
        assertEquals(
            PcStreamProtocol.MacTarget("13572468", "192.168.1.20", 8765),
            PcStreamProtocol.parseMacTarget("13572468@192.168.1.20"),
        )
        assertEquals(
            PcStreamProtocol.MacTarget("13572468", "192.168.1.20", 9000),
            PcStreamProtocol.parseMacTarget("13572468@192.168.1.20:9000"),
        )
        assertEquals(
            PcStreamProtocol.MacTarget("13572468", "192.168.1.20", 8765),
            PcStreamProtocol.parseMacTarget("192.168.1.20@13572468"),
        )
        assertEquals(
            PcStreamProtocol.MacTarget("13572468", "192.168.1.20", 8765),
            PcStreamProtocol.parseMacTarget("13572468 192.168.1.20"),
        )
        assertNull(PcStreamProtocol.parseAddress("13572468@192.168.1.20"))
        assertNull(PcStreamProtocol.parseMacTarget("192.168.1.20"))
        assertNull(PcStreamProtocol.parseMacTarget("13572468@"))
    }

    @Test fun addressNeedsNoPort() {
        assertEquals("192.168.1.20" to PcStreamProtocol.DEFAULT_PORT, PcStreamProtocol.parseAddress("192.168.1.20"))
        assertEquals("my-pc.local" to PcStreamProtocol.DEFAULT_PORT, PcStreamProtocol.parseAddress("my-pc.local"))
    }

    @Test fun addressWithPortAndUsb() {
        assertEquals("192.168.1.20" to 5000, PcStreamProtocol.parseAddress("192.168.1.20:5000"))
        assertEquals(PcStreamProtocol.USB_HOST to PcStreamProtocol.DEFAULT_PORT, PcStreamProtocol.parseAddress("usb"))
        assertTrue(PcStreamProtocol.isUsb(PcStreamProtocol.parseAddress("  USB ")!!.first))
    }

    @Test fun badAddressesAreRejected() {
        for (input in listOf("", "   ", ":", "192.168.1.20:", "192.168.1.20:0", "my pc", "host/path")) {
            assertNull("should reject $input", PcStreamProtocol.parseAddress(input))
        }
    }

    @Test fun logicalSizeKeepsLongEdge() {
        assertEquals(1440 to 810, PcStreamProtocol.logicalSize(1920, 1080))
        assertEquals(1440 to 1080, PcStreamProtocol.logicalSize(800, 600))
        assertEquals(810 to 1440, PcStreamProtocol.logicalSize(1080, 1920))
    }

    @Test fun realX264OutputSplitsIntoTwoPictures() {
        val data = javaClass.classLoader!!.getResourceAsStream("pcstream/base-2frames.h264")!!.use { it.readBytes() }
        assertEquals(17_995, data.size)
        val expected = listOf(data.copyOfRange(0, 16_847), data.copyOfRange(16_847, 17_995))
        for (chunk in intArrayOf(1, 7, 188, 1400, 17_995)) {
            val out = ArrayList<ByteArray>()
            val splitter = AnnexBSplitter { out += it }
            var off = 0
            while (off < data.size) {
                val n = min(chunk, data.size - off)
                splitter.feed(data, off, n)
                off += n
            }
            splitter.flush()
            assertEquals("chunk $chunk", 2, out.size)
            assertArrayEquals(expected[0], out[0])
            assertArrayEquals(expected[1], out[1])
        }
        val sps = PcStreamProtocol.findNal(expected[0], 7)
        assertNotNull(sps)
        val sz = PcStreamProtocol.spsSize(expected[0], sps!!.offset, sps.length)!!
        assertEquals(1280 to 720, (sz / 8192) to (sz % 8192))
    }
}
