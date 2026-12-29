package wtf.oops.aero.claudestt.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.compose.ui.graphics.toArgb
import wtf.oops.aero.claudestt.R
import kotlin.math.PI
import kotlin.math.hypot

/** The app's big button at a quarter of its size, to float over other apps. A plain View, because Compose needs an activity around it. */
@SuppressLint("ViewConstructor")
class BubbleView(context: Context, private val onTap: () -> Unit, private val onHold: () -> Unit, private val onDrag: (dx: Int, dy: Int) -> Unit, private val onDrop: () -> Unit) : View(context) {
    enum class State { IDLE, LISTENING, FINISHING }

    var state = State.IDLE
        set(new) {
            field = new
            shownLevel = 0f
            level = 0f
            contentDescription = context.getString(
                when (new) {
                    State.IDLE -> R.string.ready
                    State.LISTENING -> R.string.listening_hint
                    State.FINISHING -> R.string.finishing
                },
            )
            invalidate()
        }

    /** How loud it is, 0 to 1. */
    var level = 0f

    private var shownLevel = 0f
    private val bot = context.getDrawable(R.drawable.ic_bot)!!
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Tile.toArgb()
        setShadowLayer(14f, 0f, 5f, 0x59000000)
    }
    private val rim = stroke(Color.argb(36, 255, 255, 255), 4f)
    private val outline = stroke(Orange.toArgb(), LINE)
    private val runner = stroke(Orange.toArgb(), LINE).apply { strokeCap = Paint.Cap.ROUND }

    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var held = false
    /** A finger is on it, and may yet turn out to tap or to hold. */
    var touched = false
        private set
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    /** Only once it's let go, so that a drag can still start late. The buzz says that it's long enough. */
    private val hold = Runnable {
        held = true
        if (state != State.IDLE) performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    init {
        isClickable = true
        state = State.IDLE
    }

    private fun stroke(color: Int, width: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = width
    }

    /** In the big button's dp: a tile of 176 in 256, so that the outline has room to grow. */
    override fun onDraw(canvas: Canvas) {
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(width / 256f, height / 256f)
        canvas.drawRoundRect(-88f, -88f, 88f, 88f, 40f, 40f, tile)
        canvas.drawRoundRect(-86f, -86f, 86f, 86f, 38f, 38f, rim)
        bot.setBounds(-72, -52, 72, 52)
        bot.draw(canvas)
        when (state) {
            State.IDLE -> return
            State.LISTENING -> {
                shownLevel += (level - shownLevel) * 0.3f
                val scale = 1 + 0.24f * shownLevel
                val side = OUTLINE * scale
                canvas.drawRoundRect(-side, -side, side, side, CORNER * scale, CORNER * scale, outline)
            }
            State.FINISHING -> {
                val length = 8 * (OUTLINE - CORNER) + 2 * PI.toFloat() * CORNER
                val turn = SystemClock.uptimeMillis() % LAP_MS / LAP_MS.toFloat()
                runner.pathEffect = DashPathEffect(floatArrayOf(length / 4, length * 3 / 4), (1 - turn) * length)
                canvas.drawRoundRect(-OUTLINE, -OUTLINE, OUTLINE, OUTLINE, CORNER, CORNER, runner)
            }
        }
        postInvalidateOnAnimation()
    }

    @SuppressLint("ClickableViewAccessibility")  // performClick is called
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.rawX
                downY = event.rawY
                lastX = downX
                lastY = downY
                touched = true
                dragging = false
                held = false
                if (state != State.IDLE) postDelayed(hold, HOLD_MS)
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(event.rawX - downX, event.rawY - downY) > slop) {
                    dragging = true
                    touched = false
                    removeCallbacks(hold)
                }
                if (dragging) {
                    val dx = (event.rawX - lastX).toInt()
                    val dy = (event.rawY - lastY).toInt()
                    lastX += dx
                    lastY += dy
                    onDrag(dx, dy)
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(hold)
                if (dragging) onDrop() else if (held) onHold() else performClick()
                dragging = false
                touched = false
            }
            MotionEvent.ACTION_CANCEL -> letGo()
        }
        return true
    }

    private fun letGo() {
        removeCallbacks(hold)
        if (dragging) onDrop()
        dragging = false
        touched = false
    }

    /** The bubble can vanish from under a finger, and Android doesn't say so in onTouchEvent. */
    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        letGo()
    }

    override fun performClick(): Boolean {
        super.performClick()
        onTap()
        return true
    }

    companion object {
        /** A tile of 44, like the bubble on the Mac, which puts the bot's pixels on whole dp. */
        const val SIDE_DP = 64

        private const val OUTLINE = 97f
        private const val CORNER = 49f
        private const val LINE = 8f
        private const val LAP_MS = 1200L
        /** Longer than Android's own long press: a slow tap must not throw a dictation away. */
        private const val HOLD_MS = 900L
    }
}
