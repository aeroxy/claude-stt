package wtf.oops.aero.claudestt

import android.app.Application
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import wtf.oops.aero.claudestt.core.Link
import wtf.oops.aero.claudestt.core.MacLink
import wtf.oops.aero.claudestt.core.MacMode
import wtf.oops.aero.claudestt.core.Pairing

/** The pairing, the connection and what the phone is recording for, for the screen to show. Everything here runs on the main thread. */
class Dictation(app: Application) : AndroidViewModel(app) {
    enum class Phase {
        READY,
        RECORDING,
        ENDING,  // told to finish: the tail is still going out, or the Mac hasn't said it's done listening
    }

    enum class MicProblem { NOT_ALLOWED, UNAVAILABLE }

    private val prefs = app.getSharedPreferences("pairing", Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())

    var pairing by mutableStateOf(load())
        private set
    var link by mutableStateOf<Link>(Link.Connecting)
        private set
    var mode by mutableStateOf(Mode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: Mode.TRANSCRIBE)
        private set
    /** The mode of the last recording, which is what [Link.Connected.message] is about. */
    var tried by mutableStateOf<Mode?>(null)
        private set
    var phase by mutableStateOf(Phase.READY)
        private set
    var level by mutableFloatStateOf(0f)
        private set
    var micProblem by mutableStateOf<MicProblem?>(null)

    private var mac: MacLink? = null
    private var links = 0
    private var recorder: Recorder? = null
    private var startId = 0

    fun pair(new: Pairing) {
        prefs.edit().putString("host", new.host).putInt("port", new.port).putString("code", new.code).apply()
        pairing = new
        disconnect()
        connect()
    }

    fun use(new: Mode) {
        if (phase != Phase.READY) return
        mode = new
        prefs.edit().putString("mode", new.name).apply()
    }

    /** Stays connected while the app is on screen, so a tap starts right away. */
    fun connect() {
        micProblem = null  // it may have been put right while the app was off the screen
        val pairing = pairing ?: return
        if (mac != null) return
        val current = ++links
        link = Link.Connecting
        mac = MacLink(pairing) { main.post { if (current == links) heard(it) } }
    }

    /** If a dictation is going, the Mac finishes it with what it has heard. */
    fun disconnect() {
        links++
        mac?.close()
        mac = null
        reset()
    }

    /** Whether a tap would start a recording, which needs the microphone. */
    val tapRecords: Boolean
        get() {
            val connected = link as? Link.Connected ?: return false
            return phase == Phase.READY && (mode == Mode.MICROPHONE || connected.mode == MacMode.IDLE)
        }

    /** To transcribe, what clicking the bubble on the Mac does: starts a dictation, or finishes the one that's going. As the microphone, on or off, whatever the Mac is doing. */
    fun tap() {
        val mac = mac ?: return
        val connected = link as? Link.Connected ?: return
        when (phase) {
            Phase.RECORDING -> {
                phase = Phase.ENDING
                recorder?.stop()
            }
            Phase.ENDING -> Unit
            Phase.READY -> if (tapRecords) record(mac) else if (connected.mode == MacMode.BUSY) mac.finish()  // it was started elsewhere
        }
    }

    private fun record(mac: MacLink) {
        val new = Recorder.open(mode)
        micProblem = if (new == null) MicProblem.UNAVAILABLE else null
        if (new == null) return
        startId = startId % 255 + 1
        val microphone = mode == Mode.MICROPHONE
        tried = mode
        if (microphone) mac.stream(startId) else mac.start(startId)
        // By way of the main thread, so nothing from a recording that was reset reaches the next one.
        new.start(
            onChunk = { pcm, loudness ->
                main.post {
                    if (recorder === new) {
                        mac.audio(pcm)
                        level = loudness
                    }
                }
            },
            onEnd = { main.post { if (recorder === new) if (microphone) mac.stopStream() else mac.finish() } },
        )
        recorder = new
        phase = Phase.RECORDING
    }

    private fun heard(new: Link) {
        link = new
        // The Mac can end it too: with the shortcut, a click, Esc or an error. Or it never began, because the Mac was busy.
        val going = if (mode == Mode.MICROPHONE) MacMode.STREAMING else MacMode.LISTENING
        val heard = new is Link.Connected && (new.startId != startId || new.mode == going)
        if (phase != Phase.READY && !heard) reset()
    }

    private fun reset() {
        recorder?.abort()
        recorder = null
        phase = Phase.READY
        level = 0f
    }

    private fun load(): Pairing? {
        val host = prefs.getString("host", null) ?: return null
        val code = prefs.getString("code", null) ?: return null
        return Pairing(host, prefs.getInt("port", Pairing.DEFAULT_PORT), code)
    }

    override fun onCleared() = disconnect()
}
