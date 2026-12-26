package wtf.oops.aero.claudestt

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlin.concurrent.thread
import kotlin.math.log10
import kotlin.math.sqrt

/** What the phone is for. */
enum class Mode(val rate: Int, val chunkMs: Int, val tailChunks: Int, val source: Int) {
    /** In the format the voice socket takes, with a short tail so the last syllable isn't clipped. */
    TRANSCRIBE(rate = 16_000, chunkMs = 100, tailChunks = 2, source = MediaRecorder.AudioSource.VOICE_RECOGNITION),

    /** For people to listen to, with little delay. */
    MICROPHONE(rate = 48_000, chunkMs = 20, tailChunks = 0, source = MediaRecorder.AudioSource.MIC),
}

/** One recording from the microphone, as mono 16-bit little-endian PCM. */
class Recorder private constructor(private val record: AudioRecord, private val mode: Mode) {
    @Volatile private var stopping = false
    @Volatile private var aborted = false

    /** Both callbacks come on the recording thread. [onEnd] follows the last chunk, unless it was aborted. */
    fun start(onChunk: (pcm: ByteArray, level: Float) -> Unit, onEnd: () -> Unit) {
        thread(name = "recorder") {
            val buffer = ByteArray(chunkBytes(mode))
            var tail = mode.tailChunks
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

    /** Ends after the mode's tail. */
    fun stop() {
        stopping = true
    }

    /** Ends now. */
    fun abort() {
        aborted = true
    }

    companion object {
        private fun chunkBytes(mode: Mode) = mode.rate * mode.chunkMs / 1000 * 2

        /** Starts the microphone, or returns null if it can't be had. */
        @SuppressLint("MissingPermission")  // MainActivity asks first
        fun open(mode: Mode): Recorder? {
            val smallest = AudioRecord.getMinBufferSize(mode.rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            if (smallest <= 0) return null
            val record = AudioRecord(
                mode.source,
                mode.rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(smallest, chunkBytes(mode) * 4),
            )
            if (record.state == AudioRecord.STATE_INITIALIZED) {
                record.startRecording()
                if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) return Recorder(record, mode)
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
