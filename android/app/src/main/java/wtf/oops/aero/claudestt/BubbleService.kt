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
import android.content.res.Configuration
import android.graphics.PointF
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import wtf.oops.aero.claudestt.core.Transcriber
import wtf.oops.aero.claudestt.core.Transcriber.Problem
import wtf.oops.aero.claudestt.core.takesProse
import wtf.oops.aero.claudestt.ui.Balloon
import wtf.oops.aero.claudestt.ui.BubbleView
import wtf.oops.aero.claudestt.ui.overlay
import kotlin.math.roundToInt

/**
 * The bot over other apps, while the cursor is in a text box. A tap starts a dictation, another puts what was said where the cursor is.
 *
 * It's an accessibility service because only those may float over other apps, type into them and use the microphone meanwhile, all with a single switch. It types through the same connection a keyboard gets, next to the real keyboard. Everything here runs on the main thread, except where it says otherwise.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
class BubbleService : AccessibilityService() {
    private val main = Handler(Looper.getMainLooper())
    private val settings by lazy { BubbleSettings(this) }

    private val windowManager by lazy { getSystemService(WindowManager::class.java) }
    private val bubble by lazy { BubbleView(this, onTap = ::tap, onHold = ::cancel, onDrag = ::drag, onDrop = ::drop) }
    private var balloon: Balloon? = null
    private val side by lazy { (BubbleView.SIDE_DP * resources.displayMetrics.density).roundToInt() }
    private val place by lazy { overlay(side, side) }

    private var connected = false
    private var shown = false
    /** The cursor is in a text box that the bubble is for. */
    private var typing = false
    /** Counts the text boxes the cursor has been in. */
    private var box = 0
    /** The one it was in when the dictation was started, or finished. */
    private var target = 0

    private var recorder: Recorder? = null
    private var transcriber: Transcriber? = null
    /** Counts dictations, so that nothing late from one that's over reaches the next. */
    private var dictation = 0

    private val update = Runnable {
        val wanted = connected && settings.server != null && (typing || transcriber != null)
        if (wanted == shown) return@Runnable
        shown = wanted
        if (wanted) {
            settle()
            windowManager.addView(bubble, place)
        } else {
            windowManager.removeView(bubble)
        }
    }

    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (transcriber != null && bubble.state == BubbleView.State.LISTENING) tap()
        }
    }

    override fun onServiceConnected() {
        connected = true
        registerReceiver(screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), RECEIVER_NOT_EXPORTED)
        main.post(update)
    }

    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            // Some apps only say "restarting" when the cursor goes to another text box. Better the clipboard than the wrong chat, so while the text is on its way that counts too.
            if (!restarting || (transcriber != null && bubble.state == BubbleView.State.FINISHING)) box++
            at(attribute)
        }

        override fun onFinishInput() {
            super.onFinishInput()
            at(null)
        }
    }

    /** Apps often leave a text box only to enter it again right away, which shouldn't make the bubble blink. */
    private fun at(attribute: EditorInfo?) {
        typing = attribute != null && attribute.packageName != packageName && takesProse(attribute.inputType)
        main.removeCallbacks(update)
        main.postDelayed(update, if (typing) 0 else 300)
    }

    private fun tap() {
        when (bubble.state) {
            BubbleView.State.IDLE -> start()
            BubbleView.State.LISTENING -> {
                target = box
                bubble.state = BubbleView.State.FINISHING
                recorder?.stop()
            }
            BubbleView.State.FINISHING -> Unit
        }
    }

    private fun start() {
        val server = settings.server ?: return update.run()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return say(getString(R.string.mic_not_allowed))
        val mic = Recorder.open(Mode.TRANSCRIBE) ?: return say(getString(R.string.mic_unavailable))
        val current = ++dictation
        fun ifCurrent(action: () -> Unit) = main.post { if (current == dictation) action() }
        val stt = server.transcribe { text, problem -> ifCurrent { ended(text, problem) } }
        balloon?.hide()
        target = box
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
        if (bubble.held) {  // perhaps to throw it away, which letting go will tell
            val current = dictation
            main.postDelayed({ if (current == dictation) ended(text, problem) }, 100)
            return
        }
        reset()
        val copied = text.isNotEmpty() && !put(text)
        val messages = listOfNotNull(
            if (copied) getString(R.string.copied) else null,
            when {
                problem == Problem.Broken && text.isNotEmpty() -> getString(R.string.server_cut_off)
                problem != null -> describe(problem)
                text.isEmpty() -> getString(R.string.heard_nothing)
                else -> null
            },
        )
        if (messages.isNotEmpty()) say(messages.joinToString(" "))
    }

    /** Where the cursor is, or on the clipboard if that's no longer the same text box. */
    private fun put(text: String): Boolean {
        val here = inputMethod?.currentInputConnection
        if (typing && box == target && here != null) {
            here.commitText(text, 1, null)
            return true
        }
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.app_name), text))
        return false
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

    /** What the bubble may cover: the screen without its bars and cutouts. */
    private fun area(): Rect {
        val screen = windowManager.currentWindowMetrics
        val bars = screen.windowInsets.getInsetsIgnoringVisibility(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
        return Rect(screen.bounds).apply { inset(bars) }
    }

    /** Puts the bubble where it was dropped last, on this screen and this way up. */
    private fun settle() {
        val area = area()
        val at = settings.place
        place.x = area.left + ((area.width() - side) * at.x).roundToInt()
        place.y = area.top + ((area.height() - side) * at.y).roundToInt()
    }

    private fun drag(dx: Int, dy: Int) {
        val area = area()
        place.x = (place.x + dx).coerceAtMost(area.right - side).coerceAtLeast(area.left)
        place.y = (place.y + dy).coerceAtMost(area.bottom - side).coerceAtLeast(area.top)
        if (shown) windowManager.updateViewLayout(bubble, place)
        balloon?.hide()
    }

    private fun drop() {
        val area = area()
        settings.place = PointF((place.x - area.left) / (area.width() - side).toFloat(), (place.y - area.top) / (area.height() - side).toFloat())
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        balloon?.hide()
        if (!shown) return
        settle()
        windowManager.updateViewLayout(bubble, place)
    }

    private fun say(text: String) {
        val balloon = balloon ?: Balloon(this, windowManager).also { balloon = it }
        balloon.show(text, Rect(place.x, place.y, place.x + side, place.y + side), area())
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (connected) unregisterReceiver(screenOff)
        connected = false
        if (transcriber != null) {
            transcriber?.cancel()
            reset()
        }
        balloon?.hide()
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

internal fun Context.describe(problem: Problem): String = when (problem) {
    Problem.Unreachable -> getString(R.string.server_unreachable)
    is Problem.Refused -> getString(if (problem.status >= 500) R.string.server_trouble else R.string.server_refused, problem.status)
    Problem.Broken -> getString(R.string.server_broken)
}
