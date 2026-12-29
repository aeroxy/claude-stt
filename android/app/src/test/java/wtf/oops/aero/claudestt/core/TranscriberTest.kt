package wtf.oops.aero.claudestt.core

import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.Buffer
import okio.ByteString
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import wtf.oops.aero.claudestt.core.Transcriber.Problem
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class TranscriberTest {
    private val server = MockWebServer()
    private val client = OkHttpClient.Builder().followRedirects(false).build()
    private val ends = LinkedBlockingQueue<Pair<String, Problem?>>()
    private val texts = LinkedBlockingQueue<String>()

    /** What the server got, and how it answers the end of the audio. */
    private val audio = Buffer()
    @Volatile private var atTheEnd: (WebSocket) -> Unit = {}
    private val voice = object : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            synchronized(audio) { audio.write(bytes) }
            webSocket.send("""{"type":"TranscriptText","data":" hello "}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            if (text == """{"type":"CloseStream"}""") atTheEnd(webSocket)
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(code, null)
        }
    }

    @Before
    fun start() = server.start()

    @After
    fun stop() {
        server.close()
        client.dispatcher.executorService.shutdown()
    }

    private fun transcriber(key: String? = "the-key") = Transcriber(client, server.url("/voice"), key, texts::add) { text, problem -> ends.put(text to problem) }

    private fun end() = ends.poll(5, TimeUnit.SECONDS)

    private fun waitFor(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "it never happened" }
            Thread.sleep(5)
        }
    }

    private fun answerWithVoice() = server.enqueue(MockResponse.Builder().webSocketUpgrade(voice).build())

    @Test
    fun `sends the key and all the audio, and ends with the last transcript`() {
        answerWithVoice()
        atTheEnd = {
            it.send("""{"type":"TranscriptEndpoint"}""")
            it.send("""{"type":"TranscriptText","data":"Hello, world."}""")
            it.send("""{"type":"TranscriptStreamEnd"}""")
        }
        val transcriber = transcriber()
        // Right away, so most of it is said before the socket opens.
        val chunks = List(50) { i -> ByteArray(3200) { (i + it).toByte() } }
        chunks.forEach(transcriber::audio)
        transcriber.finish()
        assertEquals("Hello, world." to null, end())
        assertEquals("Bearer the-key", server.takeRequest().headers["Authorization"])
        assertArrayEquals(chunks.reduce { all, chunk -> all + chunk }, synchronized(audio) { audio.readByteArray() })
        assertEquals("each text as it came", List(50) { "hello" } + "Hello, world.", texts.toList())
        assertNull("it ended twice", ends.poll(300, TimeUnit.MILLISECONDS))
    }

    @Test
    fun `sends no key when there is none`() {
        answerWithVoice()
        atTheEnd = { it.send("""{"type":"TranscriptStreamEnd"}""") }
        transcriber(key = null).finish()
        assertEquals("" to null, end())
        assertNull(server.takeRequest().headers["Authorization"])
    }

    @Test
    fun `says so when the key is wrong, whatever the gateway answers strangers`() {
        for (status in listOf(302, 401, 404, 200)) {
            server.enqueue(MockResponse.Builder().code(status).addHeader("Location", "https://example.com/pay").build())
            transcriber()
            assertEquals("" to Problem.Refused(status), end())
        }
    }

    @Test
    fun `says so when there is no server`() {
        val url = server.url("/voice")
        server.close()
        Transcriber(client, url, "the-key", {}) { text, problem -> ends.put(text to problem) }
        assertEquals("" to Problem.Unreachable, end())
    }

    @Test
    fun `keeps what it heard when the connection breaks while talking`() {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    webSocket.send("""{"type":"TranscriptText","data":"half a sen"}""")
                    webSocket.close(1011, "gone")
                }
            }).build(),
        )
        transcriber().audio(ByteArray(3200))
        assertEquals("half a sen" to Problem.Broken, end())
    }

    @Test
    fun `takes a clean close after the audio for the end`() {
        answerWithVoice()
        atTheEnd = { it.close(1000, null) }
        val transcriber = transcriber()
        transcriber.audio(ByteArray(3200))
        transcriber.finish()
        assertEquals("hello" to null, end())
    }

    /** The end of the audio may never have arrived, however much text there is already. */
    @Test
    fun `says so when the end may be missing`() {
        val endings = listOf<(WebSocket) -> Unit>({ it.cancel() }, { it.close(1011, "gone") }, {})
        for ((index, ending) in endings.withIndex()) {
            answerWithVoice()
            atTheEnd = ending
            val transcriber = transcriber()
            transcriber.audio(ByteArray(3200))
            waitFor { transcriber.text == "hello" }
            transcriber.finish()
            if (index == 2) transcriber.giveUp()
            assertEquals("ending $index", "hello" to Problem.Broken, end())
        }
    }

    @Test
    fun `a clean close while still talking is a problem too`() {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    webSocket.close(1000, null)
                }
            }).build(),
        )
        transcriber().audio(ByteArray(3200))
        assertEquals("" to Problem.Broken, end())
    }

    @Test
    fun `an empty dictation ends without a problem`() {
        answerWithVoice()
        atTheEnd = { it.send("""{"type":"TranscriptStreamEnd","outcome":"empty"}""") }
        transcriber().finish()
        assertEquals("" to null, end())
    }

    @Test
    fun `says nothing more once it's cancelled`() {
        answerWithVoice()
        val transcriber = transcriber()
        transcriber.audio(ByteArray(3200))
        transcriber.cancel()
        assertNull(ends.poll(500, TimeUnit.MILLISECONDS))
    }
}
