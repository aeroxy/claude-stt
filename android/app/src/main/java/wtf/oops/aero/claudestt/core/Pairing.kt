package wtf.oops.aero.claudestt.core

/** Where the Mac listens, and the code it shows. */
data class Pairing(val host: String, val port: Int, val code: String) {
    companion object {
        const val DEFAULT_PORT = 7780
        private const val QR_PREFIX = "claude-stt://"
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        /** Null unless [address] is a host or host:port and [code] is a whole pairing code. */
        fun of(address: String, code: String): Pairing? {
            val (host, port) = parseAddress(address) ?: return null
            return Pairing(host, port, normalizeCode(code) ?: return null)
        }

        /** Reads the QR code the Mac shows, claude-stt://host:port/code. Null if it's some other one. */
        fun fromQr(text: String): Pairing? {
            if (!text.startsWith(QR_PREFIX)) return null
            val parts = text.removePrefix(QR_PREFIX).split("/")
            return if (parts.size == 2) of(parts[0], parts[1]) else null
        }

        fun parseAddress(text: String): Pair<String, Int>? {
            val parts = text.trim().split(":")
            val host = parts[0]
            val port = if (parts.size == 1) DEFAULT_PORT else parts[1].toIntOrNull() ?: return null
            return if (parts.size > 2 || host.isEmpty() || host.any { it.isWhitespace() } || port !in 1..65535) null else host to port
        }

        /** Takes the code however it was typed: any case, with or without the dashes, O for 0 and I or L for 1. */
        fun normalizeCode(text: String): String? {
            val code = text.uppercase().filterNot { it == '-' || it.isWhitespace() }.replace('O', '0').replace('I', '1').replace('L', '1')
            return code.takeIf { it.length == 16 && it.all(ALPHABET::contains) }
        }
    }
}
