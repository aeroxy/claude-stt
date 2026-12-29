package wtf.oops.aero.claudestt.core

import android.text.InputType

/** Whether a text box with this input type is one to dictate into: not for numbers and the like, and never for a password. */
fun takesProse(inputType: Int): Boolean {
    if (inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return false
    return when (inputType and InputType.TYPE_MASK_VARIATION) {
        InputType.TYPE_TEXT_VARIATION_PASSWORD, InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD -> false
        else -> true
    }
}

/** Whether it can be written into while the words are still coming. Not where the app completes what's typed, such as a browser's address bar, because that changes the words. */
fun takesLiveText(inputType: Int): Boolean =
    takesProse(inputType) && inputType and InputType.TYPE_TEXT_FLAG_AUTO_COMPLETE == 0 && inputType and InputType.TYPE_MASK_VARIATION != InputType.TYPE_TEXT_VARIATION_URI
