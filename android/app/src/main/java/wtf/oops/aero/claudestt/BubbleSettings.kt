package wtf.oops.aero.claudestt

import android.content.Context
import android.graphics.PointF
import wtf.oops.aero.claudestt.core.VoiceServer

/** What the bubble needs to know, kept on this phone. */
class BubbleSettings(context: Context) {
    private val prefs = context.getSharedPreferences("bubble", Context.MODE_PRIVATE)

    /** Without one there is no bubble. */
    var server: VoiceServer?
        get() = VoiceServer.of(prefs.getString("address", null).orEmpty(), prefs.getString("key", null).orEmpty())
        set(new) = prefs.edit().putString("address", new?.address).putString("key", new?.key).apply()

    /** Where it was dropped last, from 0 at the left and top to 1 at the right and bottom, which holds whichever way the phone is turned. */
    var place: PointF
        get() = PointF(prefs.getFloat("across", 1f).coerceIn(0f, 1f), prefs.getFloat("down", 0.4f).coerceIn(0f, 1f))
        set(new) = prefs.edit().putFloat("across", new.x).putFloat("down", new.y).apply()
}
