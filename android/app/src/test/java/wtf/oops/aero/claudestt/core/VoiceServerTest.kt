package wtf.oops.aero.claudestt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceServerTest {
    @Test
    fun `takes the address as it is`() {
        for ((typed, url) in listOf(
            "https://stt.example.com/any/path" to "https://stt.example.com/any/path",
            " wss://stt.example.com/any/path\n" to "https://stt.example.com/any/path",
            "stt.example.com:8443/any/path/?language=zh" to "https://stt.example.com:8443/any/path/?language=zh",
            "http://192.168.1.20:7777/claude_code/speech_to_text/voice_stream" to "http://192.168.1.20:7777/claude_code/speech_to_text/voice_stream",
            "WS://mac.local:7777/voice" to "http://mac.local:7777/voice",
            "https://stt.example.com" to "https://stt.example.com/",
            "stt.example.com/voice?next=https://other.example" to "https://stt.example.com/voice?next=https://other.example",
            "http://[::1]:7777/voice" to "http://[::1]:7777/voice",
        )) {
            val server = VoiceServer.of(typed, "")!!
            assertEquals(typed, url, server.address)
            assertEquals("saved and read again", url, VoiceServer.of(server.address, "")!!.address)
        }
    }

    @Test
    fun `turns down what isn't an address`() {
        for (typed in listOf("", "https://", "https:///voice", "/voice", "http:", "http:/127.0.0.1:7777/voice", "https://https://stt.example.com/voice", "ftp://stt.example.com", "a b", "stt.example.com/#x", "https://me:secret@stt.example.com", "stt.example.com:port")) {
            assertNull(typed, VoiceServer.of(typed, ""))
        }
    }

    @Test
    fun `does without a key, but not with a broken one`() {
        val address = "https://stt.example.com/voice"
        for (none in listOf("", " \n")) assertNull(VoiceServer.of(address, none)!!.key)
        assertEquals("the-key", VoiceServer.of(address, " the-key\n")!!.key)
        for (typed in listOf("two words", "two\nlines", "clé", "x".repeat(5000))) assertNull(typed, VoiceServer.of(address, typed))
    }
}
