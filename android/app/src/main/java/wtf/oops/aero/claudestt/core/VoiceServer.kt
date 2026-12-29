package wtf.oops.aero.claudestt.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** claude-proxy's voice socket behind a gateway that asks for a key, for dictating into the phone itself. */
class VoiceServer private constructor(private val base: HttpUrl, val key: String) {
    /** As it can be typed. */
    val address: String get() = base.toString().removePrefix("https://").removeSuffix("/")

    val socket: HttpUrl get() = base.newBuilder().addPathSegments(PATH).build()

    /** Starts a dictation. [onEnd] is as for [Transcriber]. */
    fun transcribe(onEnd: (text: String, problem: Transcriber.Problem?) -> Unit) = Transcriber(client, socket, key, onEnd)

    companion object {
        private const val PATH = "claude_code/speech_to_text/voice_stream"

        private val client by lazy {
            OkHttpClient.Builder()
                // A gateway may send strangers to another website. Following would hide that the key is wrong.
                .followRedirects(false)
                .followSslRedirects(false)
                // Notices a connection that died without a word, as they do on the move.
                .pingInterval(10, TimeUnit.SECONDS)
                .build()
        }

        /** Null unless both are usable. */
        fun of(address: String, key: String): VoiceServer? {
            return VoiceServer(parseAddress(address) ?: return null, normalizeKey(key) ?: return null)
        }

        /** Takes a host, with a port or path if it has one. Only over TLS, since the key goes with every request. */
        fun parseAddress(text: String): HttpUrl? {
            val typed = text.trim()
            val scheme = typed.substringBefore("://", "https").lowercase()
            if (scheme != "https" && scheme != "wss") return null
            val rest = typed.substringAfter("://").trimEnd('/').removeSuffix("/$PATH").trimEnd('/')
            val base = "https://$rest".toHttpUrlOrNull() ?: return null
            return base.takeIf { it.query == null && it.fragment == null && it.username.isEmpty() && it.password.isEmpty() }
        }

        /** Null for what a header can't carry, or no gateway would hand out. */
        fun normalizeKey(text: String): String? = text.trim().takeIf { key -> key.length in 16..4096 && key.all { it in '!'..'~' } }
    }
}
