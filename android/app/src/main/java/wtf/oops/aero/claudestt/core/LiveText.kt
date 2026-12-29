package wtf.oops.aero.claudestt.core

/** What it takes to write into another app's text box. */
interface Cursor {
    /** The [length] characters right before the cursor, or fewer at the start. Null if that can't be told right now: it's not the right text box, something is selected, or the app doesn't answer. */
    fun before(length: Int): String?

    /** Deletes [delete] characters before the cursor, then writes [insert] there. May return false, with nothing changed, if the cursor doesn't seem to be where it was at [before]. */
    fun replace(delete: Int, insert: String): Boolean
}

/**
 * One dictation, written into a text box while it's still being said. Each transcript is the whole text so far and may revise earlier words, so only what's different is replaced.
 *
 * Before every change it checks that its own words are still right before the cursor. Once something else is there, because the message was sent or the cursor moved, it never touches the box again.
 */
class LiveText(private val cursor: Cursor) {
    private var written = ""
    private var lost = false

    /** There are words of this dictation in the box, or were. */
    val started: Boolean get() = written.isNotEmpty()

    /** Makes the box say [text], or returns false if it can't. */
    fun write(text: String): Boolean {
        if (text == written) return !lost || !started
        if (lost) return false
        val before = cursor.before(written.length) ?: return false
        if (before.plain() != written.plain()) {
            lost = true
            return false
        }
        val same = written.commonPrefixWith(text).length
        if (!cursor.replace(written.length - same, text.substring(same))) return false
        written = text
        return true
    }

    /** Web editors keep some spaces as non-breaking ones. */
    private fun String.plain() = replace('\u00A0', ' ')
}

/** The [length] characters before the cursor, from what an app says about the text around it, which can be anything. Null if something is selected, or if it makes no sense. */
fun beforeCursor(around: CharSequence, start: Int, end: Int, length: Int): String? =
    if (start == end && start in 0..around.length) around.substring(0, start).takeLast(length) else null

/** Where the cursor is in the whole text, going by the same answer and the [offset] in it. -1 if the app doesn't say. */
fun cursorAt(offset: Int, around: CharSequence, start: Int, end: Int): Int =
    if (offset >= 0 && beforeCursor(around, start, end, 0) != null) offset + start else -1

/** The last [length] characters of a text that's longer, from the start of a word if there is one nearby. */
fun newest(text: String, length: Int): String {
    if (text.length <= length) return text
    val end = text.takeLast(length)
    val word = end.indexOf(' ') + 1
    return "…" + if (word in 1..20) end.substring(word) else if (end[0].isLowSurrogate()) end.substring(1) else end
}
