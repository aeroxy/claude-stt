package wtf.oops.aero.claudestt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PairingTest {
    @Test
    fun `takes a code however it was typed`() {
        for (typed in listOf("0123-4567-89AB-CDEF", "0123456789abcdef", " o123 4567 89ab cdef ", "OI23-4567-89AB-CDEF", "0L23-4567-89AB-CDEF")) {
            assertEquals(typed, "0123456789ABCDEF", Pairing.normalizeCode(typed))
        }
    }

    @Test
    fun `turns down what can't be a code`() {
        for (typed in listOf("", "0123-4567-89AB-CDE", "0123-4567-89AB-CDEF0", "0123-4567-89AB-CDEU")) assertNull(typed, Pairing.normalizeCode(typed))
    }

    @Test
    fun `reads the Mac's QR code and no other`() {
        assertEquals(Pairing("192.168.1.20", 7780, "0123456789ABCDEF"), Pairing.fromQr("claude-stt://192.168.1.20:7780/0123456789ABCDEF"))
        for (text in listOf("", "https://example.com/0123456789ABCDEF", "claude-stt://192.168.1.20:7780", "claude-stt://192.168.1.20:7780/0123")) assertNull(text, Pairing.fromQr(text))
    }

    @Test
    fun `reads an address with or without a port`() {
        assertEquals("192.168.1.20" to 7780, Pairing.parseAddress(" 192.168.1.20 "))
        assertEquals("mac.local" to 9000, Pairing.parseAddress("mac.local:9000"))
        for (typed in listOf("", ":7780", "a b", "mac:", "mac:0", "mac:65536", "mac:x", "http://mac")) assertNull(typed, Pairing.parseAddress(typed))
    }
}
