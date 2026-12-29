package wtf.oops.aero.claudestt.core

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import org.json.JSONException
import org.json.JSONObject

/**
 * One dictation over claude-proxy's voice socket, like Transcriber.swift on the Mac. What's said before the socket opens is held and sent once it does.
 *
 * [onText] gets the whole transcript so far, each time it has changed. [onEnd] is called once, unless it's cancelled first: with everything that was heard, even if something went wrong. Both come on any thread.
 */
class Transcriber(client: OkHttpClient, url: HttpUrl, key: String?, private val onText: (String) -> Unit = {}, private val onEnd: (text: String, problem: Problem?) -> Unit) {
    sealed interface Problem {
        data object Unreachable : Problem

        /** Something answered, but not with a voice socket. A gateway that doesn't know the key may look like any other website. */
        data class Refused(val status: Int) : Problem

        /** The connection was lost, so the end of the text may be missing. */
        data object Broken : Problem
    }

    /** What was heard so far. */
    @Volatile var text = ""
        private set
    private var open = false
    private var finishing = false
    private var ended = false

    // Last, because the listener can be called before this constructor returns. That's also why it never uses this property.
    private val socket = client.newWebSocket(
        Request.Builder().url(url).apply { if (key != null) header("Authorization", "Bearer $key") }.build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = synchronized(this@Transcriber) { open = true }

            override fun onMessage(webSocket: WebSocket, text: String) = heard(webSocket, text)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                val done = synchronized(this@Transcriber) { finishing } && code == 1000
                end(if (done) null else Problem.Broken)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
                end(if (response != null && response.code != 101) Problem.Refused(response.code) else Problem.Broken)
        },
    )

    /** Mono 16-bit little-endian PCM at 16 kHz. */
    fun audio(pcm: ByteArray) {
        socket.send(pcm.toByteString())
    }

    /** Ends the audio. The transcript that comes back can still revise what was heard so far. */
    fun finish() {
        synchronized(this) { finishing = true }
        socket.send("""{"type":"CloseStream"}""")
    }

    /** Ends with what there is, when the rest is taking too long. */
    fun giveUp() {
        end(Problem.Broken)
        socket.cancel()
    }

    fun cancel() {
        synchronized(this) { ended = true }
        socket.cancel()
    }

    private fun heard(webSocket: WebSocket, message: String) {
        val json = try {
            JSONObject(message)
        } catch (_: JSONException) {
            return
        }
        when (json.optString("type")) {
            // Each one is the whole transcript so far. Not optString, which on Android reads null as the word "null".
            "TranscriptText" -> {
                val new = (json.opt("data") as? String).orEmpty().trim()
                synchronized(this) {
                    if (ended || new == text) return
                    text = new
                }
                onText(new)
            }
            "TranscriptStreamEnd" -> {
                end(null)
                webSocket.close(1000, null)
            }
        }
    }

    private fun end(problem: Problem?) {
        val heard: String
        val actual: Problem?
        synchronized(this) {
            if (ended) return
            ended = true
            heard = text
            actual = if (problem == Problem.Broken && !open) Problem.Unreachable else problem
        }
        onEnd(heard, actual)
    }
}
