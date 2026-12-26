package wtf.oops.aero.claudestt.core

import java.nio.ByteBuffer
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * AES-256-GCM for one direction of one connection. The nonce is the frame's index, so a dropped, repeated or reordered frame doesn't open.
 * The same as FrameCipher in the Mac app's Phone.swift.
 */
class FrameCipher(code: String, salt: ByteArray, direction: String) {
    private val key = SecretKeySpec(hkdf(code.toByteArray(), salt, "claude-stt $direction".toByteArray()), "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var index = 0L

    fun seal(frame: ByteArray): ByteArray = run(Cipher.ENCRYPT_MODE, frame)

    /** Throws a GeneralSecurityException if [sealed] wasn't made with the same code, or isn't the next frame. */
    fun open(sealed: ByteArray): ByteArray = run(Cipher.DECRYPT_MODE, sealed)

    private fun run(mode: Int, data: ByteArray): ByteArray {
        cipher.init(mode, key, GCMParameterSpec(128, ByteBuffer.allocate(12).putInt(0).putLong(index++).array()))
        return cipher.doFinal(data)
    }

    /** RFC 5869 with SHA-256, for the 32 bytes that its first block gives. */
    private fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray): ByteArray = hmac(hmac(salt, secret), info + 1)

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray =
        Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }.doFinal(data)
}
