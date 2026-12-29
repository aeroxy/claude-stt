package wtf.oops.aero.claudestt.core

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** claude-proxy's voice socket behind a gateway that asks for a key, for dictating into the phone itself. */
class VoiceServer private constructor(private val base: HttpUrl, val key: String) {
    /** As it can be typed. */
    val address: String get() = base.toString().removePrefix("https://").removeSuffix("/")

    val socket: HttpUrl get() = base.newBuilder().addPathSegments(PATH).build()

    companion object {
        private const val PATH = "claude_code/speech_to_text/voice_stream"

        /** Null unless [address] is a host, with a port or path if it has one, and [key] could be a key. Only over TLS, since the key goes with every request. */
        fun of(address: String, key: String): VoiceServer? {
            val typed = address.trim()
            val scheme = typed.substringBefore("://", "https").lowercase()
            if (scheme != "https" && scheme != "wss") return null
            val rest = typed.substringAfter("://").removeSuffix("/").removeSuffix("/$PATH")
            val base = "https://$rest".toHttpUrlOrNull() ?: return null
            if (base.query != null || base.fragment != null || base.username.isNotEmpty() || base.password.isNotEmpty()) return null
            return VoiceServer(base, normalizeKey(key) ?: return null)
        }

        /** Null for what a header can't carry, or no gateway would hand out. */
        fun normalizeKey(text: String): String? = text.trim().takeIf { key -> key.length in 16..256 && key.all { it in '!'..'~' } }
    }
}
