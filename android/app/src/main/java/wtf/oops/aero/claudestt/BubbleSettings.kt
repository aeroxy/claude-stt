package wtf.oops.aero.claudestt

import android.content.Context
import android.graphics.Point
import wtf.oops.aero.claudestt.core.VoiceServer

/** What the bubble needs to know, kept on this phone. */
class BubbleSettings(context: Context) {
    private val prefs = context.getSharedPreferences("bubble", Context.MODE_PRIVATE)

    /** Without one there is no bubble. */
    var server: VoiceServer?
        get() = VoiceServer.of(prefs.getString("address", null).orEmpty(), prefs.getString("key", null).orEmpty())
        set(new) = prefs.edit().putString("address", new?.address).putString("key", new?.key).apply()

    /** Where it was dropped last, from the top left of the screen. */
    var place: Point?
        get() = if (prefs.contains("x")) Point(prefs.getInt("x", 0), prefs.getInt("y", 0)) else null
        set(new) {
            if (new != null) prefs.edit().putInt("x", new.x).putInt("y", new.y).apply()
        }
}
