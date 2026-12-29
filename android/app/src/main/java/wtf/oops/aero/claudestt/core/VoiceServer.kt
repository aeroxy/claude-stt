package wtf.oops.aero.claudestt.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/** Where claude-proxy's voice socket can be reached, for dictating into the phone itself. [key] is null if nothing there asks for one. */
class VoiceServer private constructor(val url: HttpUrl, val key: String?) {
    val address: String get() = url.toString()

    /** Starts a dictation. [onEnd] is as for [Transcriber]. */
    fun transcribe(onEnd: (text: String, problem: Transcriber.Problem?) -> Unit) = Transcriber(client, url, key, onEnd)

    companion object {
        private val client by lazy {
            OkHttpClient.Builder()
                // A gateway may send strangers to another website. Following would hide that the key is wrong.
                .followRedirects(false)
                .followSslRedirects(false)
                // Notices a connection that died without a word, as they do on the move.
                .pingInterval(10, TimeUnit.SECONDS)
                .build()
        }

        /** Null unless the address is usable, and the key too if there is one. */
        fun of(address: String, key: String): VoiceServer? {
            val url = parseAddress(address) ?: return null
            return VoiceServer(url, if (key.isBlank()) null else normalizeKey(key) ?: return null)
        }

        /** Takes the whole address and leaves its path and query alone, since a gateway can put the socket anywhere. Without a scheme it's HTTPS. */
        fun parseAddress(text: String): HttpUrl? {
            val typed = text.trim()
            val scheme = when (typed.substringBefore("://", "https").lowercase()) {
                "https", "wss" -> "https"
                "http", "ws" -> "http"
                else -> return null
            }
            val url = "$scheme://${typed.substringAfter("://")}".toHttpUrlOrNull() ?: return null
            return url.takeIf { it.fragment == null && it.username.isEmpty() && it.password.isEmpty() }
        }

        /** Null for what a header can't carry. */
        fun normalizeKey(text: String): String? = text.trim().takeIf { key -> key.length in 1..4096 && key.all { it in '!'..'~' } }
    }
}
