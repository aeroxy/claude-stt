package wtf.oops.aero.claudestt

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/** One recording from the microphone, in the format the voice socket takes: 16 kHz mono 16-bit little-endian. */
class Recorder private constructor(private val record: AudioRecord) {
    @Volatile private var stopping = false
    @Volatile private var aborted = false

    /** Both callbacks come on the recording thread. [onEnd] follows the last chunk, unless it was aborted. */
    fun start(onChunk: (pcm: ByteArray, level: Float) -> Unit, onEnd: () -> Unit) {
        thread(name = "recorder") {
            val buffer = ByteArray(CHUNK_BYTES)
            var tail = TAIL_CHUNKS
            while (!aborted) {
                val count = record.read(buffer, 0, buffer.size)
                if (count <= 0 || aborted) break
                val chunk = buffer.copyOf(count)
                onChunk(chunk, level(chunk))
                if (stopping && tail-- == 0) break
            }
            record.release()
            if (!aborted) onEnd()
        }
    }

    /** Ends after a short tail, so the last syllable isn't clipped. */
    fun stop() {
        stopping = true
    }

    /** Ends now. */
    fun abort() {
        aborted = true
    }

    companion object {
        private const val RATE = 16_000
        private const val CHUNK_BYTES = RATE / 10 * 2  // 100 ms
        private const val TAIL_CHUNKS = 2

        /** Starts the microphone, or returns null if it can't be had. */
        @SuppressLint("MissingPermission")  // MainActivity asks first
        fun open(): Recorder? {
            val smallest = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (smallest <= 0) return null
            val record = AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(smallest, CHUNK_BYTES * 4),
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record.startRecording()
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return Recorder(record)
            }
            record.release()
            return null
        }

        /** The Mac's meter: speech sits around -50 to -10 dBFS, mapped onto 0 to 1. */
        private fun level(pcm: ByteArray): Float {
            var sum = 0.0
            for (i in 0 until pcm.size - 1 step 2) {
                val sample = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xFF)) / 32768.0
                sum += sample * sample
            }
            val db = 20 * log10(maxOf(sqrt(sum / (pcm.size / 2)), 1e-6))
            return ((db + 50) / 40).coerceIn(0.0, 1.0).toFloat()
        }
    }
}
