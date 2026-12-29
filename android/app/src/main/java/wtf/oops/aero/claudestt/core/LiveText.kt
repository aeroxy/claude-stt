package wtf.oops.aero.claudestt.core

/** What it takes to write into another app's text box. */
interface Cursor {
    /** The [length] characters right before the cursor, or fewer at the start. Null if the app doesn't say, or if something is selected. */
    fun before(length: Int): String?

    /** Deletes [delete] characters before the cursor, then writes [insert] there. */
    fun replace(delete: Int, insert: String)
}

/**
 * One dictation, written into a text box while it's still being said. Each transcript is the whole text so far and may revise earlier words, so only what's different is replaced.
 *
 * Before every change it checks that its own words are still right before the cursor. Once they aren't, because the message was sent or the cursor moved, it never touches the box again.
 */
class LiveText(private val cursor: Cursor) {
    private var written = ""
    private var lost = false

    /** There are words of this dictation in the box, or were. */
    val started: Boolean get() = written.isNotEmpty()

    /** Makes the box say [text], or returns false if it can't. */
    fun write(text: String): Boolean {
        if (text == written) return true
        if (lost || cursor.before(written.length) != written) {
            lost = true
            return false
        }
        val same = written.commonPrefixWith(text).length
        cursor.replace(written.length - same, text.substring(same))
        written = text
        return true
    }
}
