package org.itantra.app.transport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PacketCompressionTest {
    @Test fun shortPacketsAvoidCompressionOverhead() {
        val packet = "{\"text\":\"send help now\",\"src\":\"en\",\"dst\":\"ta\"}"
        assertEquals(packet, PacketCompression.encode(packet))
    }

    @Test fun longPacketsRoundTripAndShrink() {
        val text = "The bridge is blocked. Send medical assistance to the north entrance. ".repeat(40)
        val packet = "{\"text\":\"$text\",\"src\":\"en\",\"dst\":\"ta\"}"
        val compressed = PacketCompression.encode(packet)
        assertTrue(compressed.startsWith("~z1:"))
        assertTrue(compressed.toByteArray().size < packet.toByteArray().size / 3)
        assertEquals(packet, PacketCompression.decode(compressed))
    }

    @Test fun differentScriptsRoundTripExactly() {
        val packet = "{\"ta\":\"அவசர உதவி தேவை\",\"or\":\"ଜରୁରୀ ସହାୟତା\",\"bn\":\"জরুরি সাহায্য\"}".repeat(12)
        val compressed = PacketCompression.encode(packet)
        assertFalse(compressed == packet)
        assertEquals(packet, PacketCompression.decode(compressed))
    }
}
