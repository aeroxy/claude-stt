package wtf.oops.aero.claudestt.core

import java.security.GeneralSecurityException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class FrameCipherTest {
    private val salt = ByteArray(32) { it.toByte() }

    private fun cipher(code: String = "0123456789ABCDEF", direction: String = "phone to mac") = FrameCipher(code, salt, direction)

    @Test
    fun `makes the same frames as the Mac app`() {
        // What FrameCipher in Phone.swift gives for the same input.
        val cipher = cipher()
        assertEquals("7fb92a382968b9bd7f2c659c02444df90f04", cipher.seal(byteArrayOf(1, 7)).toHexString())
        assertEquals("98066b7f80ec8cb84a50dc0cb565155a82", cipher.seal(byteArrayOf(3)).toHexString())
    }

    @Test
    fun `opens frames in order, once`() {
        val sender = cipher()
        val first = sender.seal(byteArrayOf(1))
        val second = sender.seal(byteArrayOf(2))
        val receiver = cipher()
        assertArrayEquals(byteArrayOf(1), receiver.open(first))
        assertArrayEquals(byteArrayOf(2), receiver.open(second))
        assertThrows(GeneralSecurityException::class.java) { receiver.open(second) }
        assertThrows(GeneralSecurityException::class.java) { cipher().open(second) }
    }

    @Test
    fun `needs the same code and direction`() {
        val sealed = cipher().seal(byteArrayOf(1))
        assertThrows(GeneralSecurityException::class.java) { cipher(code = "0123456789ABCDEG").open(sealed) }
        assertThrows(GeneralSecurityException::class.java) { cipher(direction = "mac to phone").open(sealed) }
    }
}
