package wtf.oops.aero.claudestt

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.graphics.Point
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import android.widget.Toast
import androidx.annotation.RequiresApi
import okhttp3.OkHttpClient
import wtf.oops.aero.claudestt.core.Transcriber
import wtf.oops.aero.claudestt.core.Transcriber.Problem
import wtf.oops.aero.claudestt.ui.BubbleView

/**
 * The bot over other apps, while the cursor is in a text box. A tap starts a dictation, another puts what was said where the cursor is.
 *
 * It's an accessibility service because only those may float over other apps, type into them and use the microphone meanwhile, all with a single switch. It types through the same connection a keyboard gets, next to the real keyboard. Everything here runs on the main thread, except where it says otherwise.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class BubbleService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val settings by lazy { BubbleSettings(this) }
    // A gateway sends strangers to another website. Following would hide that the key is wrong.
    private val client by lazy { OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build() }

    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val bubble by lazy { BubbleView(this, onTap = ::tap, onHold = ::cancel, onDrag = ::drag, onDrop = ::drop) }
    private val place by lazy {
        val side = (BubbleView.SIDE_DP * resources.displayMetrics.density).toInt()
        val screen = windowManager.currentWindowMetrics.bounds
        val at = settings.place ?: Point(screen.width() - side, screen.height() * 2 / 5)
        WindowManager.LayoutParams(side, side, at.x, at.y, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT)
            .apply { gravity = Gravity.TOP or Gravity.LEFT }
    }

    private var connected = false
    private var shown = false
    /** The cursor is in a text box that the bubble is for. */
    private var typing = false

    private var recorder: Recorder? = null
    private var transcriber: Transcriber? = null
    /** Counts dictations, so that nothing late from one that's over reaches the next. */
    private var dictation = 0

    private val update = Runnable {
        val wanted = connected && settings.server != null && (typing || transcriber != null)
        if (wanted == shown) return@Runnable
        shown = wanted
        if (wanted) windowManager.addView(bubble, place) else windowManager.removeView(bubble)
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (bubble.state == BubbleView.State.LISTENING) tap()
        }
    }

    override fun onServiceConnected() {
        connected = true
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF))
        main.post(update)
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            at(attribute)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            at(null)
        }
    }

    /** Apps often leave a text box only to enter it again right away, which shouldn't make the bubble blink. */
    private fun at(box: EditorInfo?) {
        typing = box != null && box.packageName != packageName && takesProse(box.inputType)
        main.removeCallbacks(update)
        main.postDelayed(update, if (typing) 0 else 300)
    }

    private fun takesProse(type: Int): Boolean {
        if (type and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
        return when (type and InputType.TYPE_MASK_VARIATION) {
            InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
            else -> true
        }
    }

    private fun tap() {
        when (bubble.state) {
            BubbleView.State.IDLE -> start()
            BubbleView.State.LISTENING -> {
                bubble.state = BubbleView.State.FINISHING
                recorder?.stop()
            }
            BubbleView.State.FINISHING -> Unit
        }
    }

    private fun start() {
        val server = settings.server ?: return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return say(getString(R.string.mic_not_allowed))
        val mic = Recorder.open(Mode.TRANSCRIBE) ?: return say(getString(R.string.mic_unavailable))
        val current = ++dictation
        fun ifCurrent(action: () -> Unit) = main.post { if (current == dictation) action() }
        val stt = Transcriber(client, server.socket, server.key) { text, problem -> ifCurrent { ended(text, problem) } }
        recorder = mic
        transcriber = stt
        bubble.state = BubbleView.State.LISTENING
        bubble.keepScreenOn = true
        // Both on the recording thread.
        mic.start(
            onChunk = { pcm, loudness ->
                stt.audio(pcm)
                ifCurrent { bubble.level = loudness }
            },
            onEnd = {
                stt.finish()
                ifCurrent {
                    bubble.state = BubbleView.State.FINISHING  // also when the microphone was taken away
                    main.postDelayed({ if (current == dictation) stt.giveUp() }, PATIENCE_MS)
                }
            },
        )
    }

    private fun ended(text: String, problem: Problem?) {
        reset()
        if (text.isNotEmpty()) put(text)
        when (problem) {
            null -> if (text.isEmpty()) say(getString(R.string.heard_nothing))
            Problem.Unreachable -> say(getString(R.string.server_unreachable))
            is Problem.Refused -> say(getString(R.string.server_refused, problem.status))
            Problem.Broken -> say(getString(R.string.server_broken))
        }
    }

    private fun put(text: String) {
        val box = inputMethod?.currentInputConnection
        if (typing && box != null) {
            box.commitText(text, 1, null)
        } else {
            getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
            say(getString(R.string.copied))
        }
    }

    private fun cancel() {
        if (transcriber == null) return
        transcriber?.cancel()
        reset()
        say(getString(R.string.cancelled))
    }

    private fun reset() {
        dictation++
        recorder?.abort()
        recorder = null
        transcriber = null
        bubble.state = BubbleView.State.IDLE
        bubble.keepScreenOn = false
        main.post(update)
    }

    private fun drag(dx: Int, dy: Int) {
        val screen = windowManager.currentWindowMetrics.bounds
        place.x = (place.x + dx).coerceIn(0, screen.width() - place.width)
        place.y = (place.y + dy).coerceIn(0, screen.height() - place.height)
        if (shown) windowManager.updateViewLayout(bubble, place)
    }

    private fun drop() {
        settings.place = Point(place.x, place.y)
    }

    private fun say(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected) unregisterReceiver(screenOff)
        connected = false
        transcriber?.cancel()
        reset()
        update.run()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit

    override fun onInterrupt() = Unit

    private companion object {
        /** For the last words to come back. */
        const val PATIENCE_MS = 8_000L
    }
}
