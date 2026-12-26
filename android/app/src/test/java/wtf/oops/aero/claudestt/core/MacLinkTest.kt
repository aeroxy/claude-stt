package wtf.oops.aero.claudestt.core

import java.io.DataInputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class MacLinkTest {
    private val code = "0123456789ABCDEF"
    private val server = ServerSocket(0).apply { soTimeout = 5_000 }
    private val links = LinkedBlockingQueue<Link>()
    private val link = MacLink(Pairing("127.0.0.1", server.localPort, code), links::add)

    /** The Mac's end of one connection. */
    private inner class FakeMac(code: String) {
        val socket: Socket = server.accept().apply { soTimeout = 5_000 }
        private val input = DataInputStream(socket.getInputStream())
        private val inbound: FrameCipher
        private val outbound: FrameCipher

        init {
            val hello = ByteArray(20).also(input::readFully)
            assertEquals("CST2", String(hello, 0, 4))
            val nonce = ByteArray(16) { 9 }
            socket.getOutputStream().write(nonce)
            val salt = hello.copyOfRange(4, 20) + nonce
            inbound = FrameCipher(code, salt, "phone to mac")
            outbound = FrameCipher(code, salt, "mac to phone")
        }

        fun report(mode: MacMode, startId: Int, message: String = "") {
            val sealed = outbound.seal(byteArrayOf(mode.ordinal.toByte(), startId.toByte()) + message.toByteArray())
            socket.getOutputStream().write(ByteBuffer.allocate(2 + sealed.size).putShort(sealed.size.toShort()).put(sealed).array())
        }

        fun frame(): ByteArray = inbound.open(ByteArray(input.readUnsignedShort()).also(input::readFully))

        /** The next frame that isn't just the heartbeat. */
        fun next(): ByteArray = generateSequence(::frame).first { it[0] != 0.toByte() }
    }

    private fun heard(): Link? = links.poll(5, TimeUnit.SECONDS)

    @After
    fun tearDown() {
        link.close()
        server.close()
    }

    @Test
    fun `sends a dictation in order, and reconnects after losing the Mac`() {
        val mac = FakeMac(code)
        mac.report(MacMode.IDLE, 0, "no proxy ✗")
        assertEquals(Link.Connected(MacMode.IDLE, 0, "no proxy ✗"), heard())
        assertArrayEquals("shows it has the code without being asked", byteArrayOf(0), mac.frame())

        link.start(200)
        link.audio(byteArrayOf(5, 6))
        link.finish()
        assertArrayEquals(byteArrayOf(1, 200.toByte()), mac.next())
        assertArrayEquals(byteArrayOf(2, 5, 6), mac.next())
        assertArrayEquals(byteArrayOf(3), mac.next())
        mac.report(MacMode.FINISHING, 200)
        assertEquals(Link.Connected(MacMode.FINISHING, 200, ""), heard())

        mac.socket.close()
        assertEquals(Link.Unreachable, heard())
        link.audio(byteArrayOf(7))  // nobody to hear it, now or later
        val again = FakeMac(code)
        again.report(MacMode.BUSY, 0)
        assertEquals(Link.Connected(MacMode.BUSY, 0, ""), heard())
        link.finish()
        assertArrayEquals(byteArrayOf(3), again.next())
    }

    @Test
    fun `becomes the microphone and stops being it`() {
        val mac = FakeMac(code)
        mac.report(MacMode.IDLE, 0)
        assertEquals(Link.Connected(MacMode.IDLE, 0, ""), heard())
        link.stream(3)
        link.audio(byteArrayOf(5, 6))
        link.stopStream()
        assertArrayEquals(byteArrayOf(4, 3), mac.next())
        assertArrayEquals(byteArrayOf(2, 5, 6), mac.next())
        assertArrayEquals(byteArrayOf(5), mac.next())
        mac.report(MacMode.STREAMING, 3)
        assertEquals(Link.Connected(MacMode.STREAMING, 3, ""), heard())
    }

    @Test
    fun `stops at a Mac with another code`() {
        FakeMac("FEDCBA9876543210").report(MacMode.IDLE, 0)
        assertEquals(Link.WrongCode, heard())
    }
}
