package wtf.oops.aero.claudestt.ui

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View.MeasureSpec
import android.view.WindowManager
import android.view.WindowManager.LayoutParams
import android.widget.TextView
import androidx.annotation.RequiresApi
import androidx.compose.ui.graphics.toArgb
import wtf.oops.aero.claudestt.core.newest

/** A window over other apps, placed from the top left corner of the whole screen, bars and all. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal fun overlay(width: Int, height: Int, flags: Int = 0) =
    LayoutParams(width, height, LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, LayoutParams.FLAG_NOT_FOCUSABLE or flags, PixelFormat.TRANSLUCENT).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        fitInsetsTypes = 0
        layoutInDisplayCutoutMode = LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
    }

/** What the bubble has to say, beside it for a few seconds. Not a toast, because Android drops those from an app that isn't in front and may not send notifications. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class Balloon(context: Context, private val windowManager: WindowManager) {
    private val density = context.resources.displayMetrics.density
    private val main = Handler(Looper.getMainLooper())
    private val params = overlay(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, LayoutParams.FLAG_NOT_TOUCHABLE)
    private var shown = false
    private var previewed: Any? = null
    private val view = TextView(context).apply {
        textSize = 14f
        setTextColor(Paper.toArgb())
        setPadding(dp(13), dp(9), dp(13), dp(9))
        background = GradientDrawable().apply {
            setColor(0xF21A1917.toInt())
            cornerRadius = dp(14).toFloat()
        }
    }

    private fun dp(value: Int) = (value * density).toInt()

    /** A message, for a few seconds. */
    fun show(text: String, bubble: Rect, area: Rect) {
        hide()
        view.accessibilityPaneTitle = text  // has a screen reader read it out, as it would a toast
        put(text, bubble, area)
        main.postDelayed(::hide, 4_000)
    }

    /** The words as they come, the newest of them, until it's hidden. */
    fun preview(text: String, bubble: Rect, area: Rect) {
        val words = newest(text, PREVIEW)
        val now = Triple(words, bubble, area)
        if (now == previewed) return
        main.removeCallbacksAndMessages(null)
        view.accessibilityPaneTitle = null
        put(words, bubble, area)
        previewed = now
    }

    /** On whichever side of the bubble has more room. */
    private fun put(text: String, bubble: Rect, area: Rect) {
        val onLeft = bubble.centerX() > area.centerX()
        view.text = text
        view.maxWidth = minOf(dp(240), if (onLeft) bubble.left - area.left else area.right - bubble.right)
        view.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)
        params.x = if (onLeft) bubble.left - view.measuredWidth else bubble.right
        params.y = (bubble.centerY() - view.measuredHeight / 2).coerceAtMost(area.bottom - view.measuredHeight).coerceAtLeast(area.top)
        if (shown) windowManager.updateViewLayout(view, params) else windowManager.addView(view, params)
        shown = true
    }

    fun hide() {
        main.removeCallbacksAndMessages(null)
        if (shown) windowManager.removeView(view)
        shown = false
        previewed = null
    }

    private companion object {
        /** About six lines, like the balloon on the Mac. */
        const val PREVIEW = 160
    }
}
