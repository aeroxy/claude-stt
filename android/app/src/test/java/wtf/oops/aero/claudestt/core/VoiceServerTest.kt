package wtf.oops.aero.claudestt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceServerTest {
    private val key = "0123456789abcdef0123456789abcdef"

    @Test
    fun `finds the voice socket however the address was typed`() {
        val socket = "/claude_code/speech_to_text/voice_stream"
        for (typed in listOf("stt.example.com", " stt.example.com/ ", "https://stt.example.com", "wss://stt.example.com/", "WSS://STT.example.com", "wss://stt.example.com$socket")) {
            val server = VoiceServer.of(typed, " $key\n")!!
            assertEquals(typed, "https://stt.example.com$socket", server.socket.toString())
            assertEquals(typed, "stt.example.com", server.address)
            assertEquals(key, server.key)
        }
        val server = VoiceServer.of("stt.example.com:8443/some/path//", key)!!
        assertEquals("https://stt.example.com:8443/some/path$socket", server.socket.toString())
        assertEquals("stt.example.com:8443/some/path", server.address)
    }

    @Test
    fun `turns down an address that would send the key in the clear, or isn't one`() {
        for (typed in listOf("", "http://stt.example.com", "ws://stt.example.com", "ftp://stt.example.com", "a b", "stt.example.com?x=1", "stt.example.com#x", "me:secret@stt.example.com", "stt.example.com:port")) {
            assertNull(typed, VoiceServer.of(typed, key))
        }
    }

    @Test
    fun `turns down what can't be a key`() {
        for (typed in listOf("", "short", "0123456789abcdef 0123456789abcdef", "0123456789abcdef\n0123456789abcdef", "0123456789abcdé0123456789abcdef", "x".repeat(5000))) {
            assertNull(typed, VoiceServer.of("stt.example.com", typed))
        }
    }
}
