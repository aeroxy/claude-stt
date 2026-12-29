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
 * [onEnd] is called once on a background thread, unless it's cancelled first: with everything that was heard, even if something went wrong.
 */
class Transcriber(client: OkHttpClient, url: HttpUrl, key: String, private val onEnd: (text: String, problem: Problem?) -> Unit) {
    sealed interface Problem {
        data object Unreachable : Problem

        /** Something answered, but not with a voice socket. A gateway that doesn't know the key may look like any other website. */
        data class Refused(val status: Int) : Problem

        /** The connection was lost, or closed too early. */
        data object Broken : Problem
    }

    private var text = ""
    private var open = false
    private var finishing = false
    private var ended = false

    // Last, because the listener can be called before this constructor returns.
    private val socket = client.newWebSocket(
        Request.Builder().url(url).header("Authorization", "Bearer $key").build(),
        object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) = synchronized(this@Transcriber) { open = true }

            override fun onMessage(webSocket: WebSocket, text: String) = heard(text)

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(code, null)
                end(Problem.Broken)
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

    private fun heard(message: String) {
        val json = try {
            JSONObject(message)
        } catch (_: JSONException) {
            return
        }
        when (json.optString("type")) {
            // Each one is the whole transcript so far.
            "TranscriptText" -> synchronized(this) { text = json.optString("data").trim() }
            "TranscriptStreamEnd" -> {
                end(null)
                socket.close(1000, null)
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
            actual = when {
                problem == Problem.Broken && !open -> Problem.Unreachable
                // The audio was all sent and there is a transcript, so only its last polish is missing.
                problem == Problem.Broken && finishing && text.isNotEmpty() -> null
                else -> problem
            }
        }
        onEnd(heard, actual)
    }
}
