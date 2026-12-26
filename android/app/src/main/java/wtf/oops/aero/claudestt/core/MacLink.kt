package wtf.oops.aero.claudestt.core

import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** What the Mac is doing, in the order of its wire values. */
enum class MacMode {
    IDLE,
    LISTENING,  // to this phone
    FINISHING,
    BUSY,  // listening to its own microphone, or to another phone
    STREAMING,  // using this phone as its microphone
}

sealed interface Link {
    data object Connecting : Link

    /** Couldn't connect, or lost the connection. Still trying. */
    data object Unreachable : Link

    /** Someone answered, but not with this code. Not trying again. */
    data object WrongCode : Link

    /** [startId] is the last [MacLink.start] or [MacLink.stream] the Mac has seen on this connection, and [message] is why the last try failed, if it did. */
    data class Connected(val mode: MacMode, val startId: Int, val message: String) : Link
}

/**
 * The connection to the Mac, kept up until [close]. [onLink] is called on a background thread.
 *
 * The protocol is described in its other half, the Mac app's Phone.swift.
 */
class MacLink(private val pairing: Pairing, private val onLink: (Link) -> Unit) {

    /** Seals and writes on the writer's thread alone, so frames go out in the order of their nonces. */
    private class Outgoing(private val socket: Socket, private val cipher: FrameCipher) {
        fun write(frame: ByteArray) {
            val sealed = cipher.seal(frame)
            try {
                socket.getOutputStream().write(ByteBuffer.allocate(2 + sealed.size).putShort(sealed.size.toShort()).put(sealed).array())
            } catch (_: IOException) {
                socket.close()  // which ends the reader's wait
            }
        }
    }

    private class WrongCodeException : Exception()

    private val writer = Executors.newSingleThreadScheduledExecutor()
    @Volatile private var closed = false
    @Volatile private var socket: Socket? = null
    @Volatile private var outgoing: Outgoing? = null

    // Before the reader, which shuts the writer down when it ends.
    init {
        writer.scheduleWithFixedDelay({ outgoing?.write(byteArrayOf(STILL_HERE)) }, BEAT_MS, BEAT_MS, TimeUnit.MILLISECONDS)
    }

    private val reader = thread(name = "mac-link") {
        while (!closed) {
            try {
                converse()
            } catch (_: WrongCodeException) {
                report(Link.WrongCode)
                break
            } catch (_: IOException) {
            }
            outgoing = null
            report(Link.Unreachable)
            try {
                Thread.sleep(BEAT_MS)
            } catch (_: InterruptedException) {
            }
        }
        writer.shutdown()
    }

    /** Starts a dictation. [id] is 1 to 255 and comes back in [Link.Connected.startId]. */
    fun start(id: Int) = send(byteArrayOf(START, id.toByte()))

    /** Makes this phone the Mac's microphone, until [stopStream]. [id] is as for [start]. */
    fun stream(id: Int) = send(byteArrayOf(STREAM, id.toByte()))

    fun stopStream() = send(byteArrayOf(STOP_STREAM))

    /** Mono 16-bit little-endian PCM: 16 kHz for a dictation, 48 kHz as the microphone. */
    fun audio(pcm: ByteArray) = send(byteArrayOf(AUDIO) + pcm)

    fun finish() = send(byteArrayOf(FINISH))

    fun close() {
        closed = true
        writer.shutdownNow()
        socket?.close()
        reader.interrupt()
    }

    /** Frames belong to the connection they were sent on: what a lost one didn't deliver isn't for the next. */
    private fun send(frame: ByteArray) {
        val outgoing = outgoing ?: return
        try {
            writer.execute { outgoing.write(frame) }
        } catch (_: RejectedExecutionException) {  // closed meanwhile
        }
    }

    private fun report(link: Link) {
        if (!closed) onLink(link)
    }

    /** One connection, until it breaks. */
    private fun converse(): Unit = Socket().use { socket ->
        this.socket = socket
        if (closed) return
        socket.tcpNoDelay = true
        socket.connect(InetSocketAddress(pairing.host, pairing.port), PATIENCE_MS)
        socket.soTimeout = PATIENCE_MS
        val input = DataInputStream(socket.getInputStream())
        val salt = ByteArray(32)
        SecureRandom().nextBytes(salt)
        socket.getOutputStream().write(MAGIC + salt.copyOf(16))
        input.readFully(salt, 16, 16)
        val cipher = FrameCipher(pairing.code, salt, "mac to phone")
        while (true) {
            val sealed = ByteArray(input.readUnsignedShort())
            input.readFully(sealed)
            val frame = try {
                cipher.open(sealed)
            } catch (e: GeneralSecurityException) {
                throw if (outgoing == null) WrongCodeException() else IOException(e)
            }
            if (outgoing == null) {
                outgoing = Outgoing(socket, FrameCipher(pairing.code, salt, "phone to mac"))
                send(byteArrayOf(STILL_HERE))  // shows the Mac that this phone has the code
            }
            val mode = MacMode.entries.getOrNull(frame[0].toInt()) ?: throw IOException("Unknown state ${frame[0]}")
            report(Link.Connected(mode, frame[1].toInt() and 0xFF, String(frame, 2, frame.size - 2)))
        }
    }

    private companion object {
        val MAGIC = "CST2".toByteArray()
        const val STILL_HERE: Byte = 0
        const val START: Byte = 1
        const val AUDIO: Byte = 2
        const val FINISH: Byte = 3
        const val STREAM: Byte = 4
        const val STOP_STREAM: Byte = 5
        const val BEAT_MS = 2_000L
        const val PATIENCE_MS = 6_000
    }
}
