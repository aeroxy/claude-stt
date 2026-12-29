package wtf.oops.aero.claudestt.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextTest {
    private class Box(var text: String = "", var at: Int = text.length) : Cursor {
        var deleted = 0
        var tells = true
        /** The second look at the cursor doesn't confirm the first. */
        var unsure = false

        override fun before(length: Int) = if (tells) text.substring(maxOf(0, at - length), at) else null

        override fun replace(delete: Int, insert: String): Boolean {
            if (unsure) return false
            text = text.removeRange(at - delete, at).let { it.substring(0, at - delete) + insert + it.substring(at - delete) }
            at += insert.length - delete
            deleted += delete
            return true
        }
    }

    @Test
    fun `adds the words as they come, where the cursor is`() {
        val box = Box("Dear Bob, . Bye", at = 10)
        val live = LiveText(box)
        for (text in listOf("can", "can you", "can you take a look")) assertTrue(live.write(text))
        assertEquals("Dear Bob, can you take a look. Bye", box.text)
        assertEquals("nothing had to be rewritten", 0, box.deleted)
    }

    @Test
    fun `rewrites only from where the transcript was revised`() {
        val box = Box("> ")
        val live = LiveText(box)
        live.write("the kotlin version. But two people")
        assertTrue(live.write("the kotlin version, but 2 people."))
        assertEquals("> the kotlin version, but 2 people.", box.text)
        assertEquals(". But two people".length, box.deleted)
    }

    @Test
    fun `doesn't cut an emoji in half`() {
        val box = Box()
        val live = LiveText(box)
        live.write("ok \uD83D\uDE00")
        live.write("ok \uD83D\uDE01")
        assertEquals("ok \uD83D\uDE01", box.text)
        assertEquals("both halves", 2, box.deleted)
    }

    @Test
    fun `leaves the box alone for good once its words aren't before the cursor`() {
        val changes = mapOf<String, (Box) -> Unit>(
            "sent" to { it.text = ""; it.at = 0 },
            "cursor moved" to { it.at = 2 },
            "typed" to { it.replace(0, "x") },
            "another box" to { it.text = "something else entirely"; it.at = it.text.length },
        )
        for ((what, change) in changes) {
            val box = Box()
            val live = LiveText(box)
            live.write("hello wor")
            change(box)
            val left = box.text
            assertFalse(what, live.write("hello world"))
            assertEquals(what, left, box.text)
            // Even if it looks right again, someone else has been at it.
            box.text = "hello wor"
            box.at = box.text.length
            assertFalse(what, live.write("hello world"))
            assertTrue(what, live.started)
        }
    }

    @Test
    fun `changes nothing if the cursor moves at the last moment, and leaves the box alone once other words are before it`() {
        val box = Box()
        val live = LiveText(box)
        live.write("hello wor")
        box.unsure = true
        assertFalse(live.write("hello there"))
        box.unsure = false
        box.at = 2
        assertFalse(live.write("hello there"))
        box.at = box.text.length
        assertFalse(live.write("hello there"))
        assertEquals("hello wor", box.text)
    }

    @Test
    fun `tries again with the next words if the cursor couldn't be confirmed`() {
        val box = Box()
        val live = LiveText(box)
        live.write("hello wor")
        box.unsure = true
        assertFalse(live.write("hello there"))
        box.unsure = false
        assertTrue(live.write("hello there, Bob"))
        assertEquals("hello there, Bob", box.text)
    }

    @Test
    fun `is content if the last transcript was already written`() {
        val box = Box()
        val live = LiveText(box)
        live.write("hello")
        box.replace(5, "")  // sent before the dictation ended
        assertTrue(live.write("hello"))
        assertEquals("", box.text)
    }

    @Test
    fun `doesn't call it written once the box was lost, even if the words are the same again`() {
        val box = Box()
        val live = LiveText(box)
        live.write("hello")
        box.replace(5, "")
        assertFalse(live.write("hello there"))
        assertFalse(live.write("hello"))
    }

    @Test
    fun `goes on where it stopped if the app just didn't answer for a moment`() {
        val box = Box()
        val live = LiveText(box)
        live.write("one")
        box.tells = false
        assertFalse(live.write("one two"))
        box.tells = true
        assertTrue(live.write("one two three"))
        assertEquals("one two three", box.text)
    }

    @Test
    fun `writes nothing where the app doesn't say what's there`() {
        val box = Box().apply { tells = false }
        val live = LiveText(box)
        assertFalse(live.write("hello"))
        assertEquals("", box.text)
        assertFalse(live.started)
        assertTrue("there is nothing to take back", live.write(""))
    }

    @Test
    fun `takes a web editor's non-breaking spaces for spaces`() {
        val box = Box()
        val live = LiveText(box)
        live.write("one two")
        box.text = "one\u00A0two"
        assertTrue(live.write("one two\u00A0three"))
        box.text = box.text.replace('\u00A0', ' ')
        assertTrue(live.write("one two\u00A0three four"))
    }

    @Test
    fun `makes sense of what an app says about its cursor, or doesn't try`() {
        assertEquals("two", beforeCursor("one two", 7, 7, 3))
        assertEquals("one", beforeCursor("one two", 3, 3, 10))
        assertEquals("", beforeCursor("", 0, 0, 5))
        assertEquals("something is selected", null, beforeCursor("one two", 0, 3, 3))
        for (nowhere in listOf(-1, 8, 1000)) assertEquals("$nowhere", null, beforeCursor("one two", nowhere, nowhere, 3))
    }

    @Test
    fun `knows where the cursor is only if the app says so and nothing is selected`() {
        assertEquals(107, cursorAt(100, "one two", 7, 7))
        assertEquals("the second look, which asks for no text", 107, cursorAt(107, "", 0, 0))
        assertEquals("no offset", -1, cursorAt(-1, "one two", 7, 7))
        assertEquals("something is selected from there on", -1, cursorAt(107, "one", 0, 3))
        assertEquals("nonsense that adds up", -1, cursorAt(108, "", -1, -1))
    }

    @Test
    fun `shortens a long text from the front`() {
        assertEquals("short", newest("short", 10))
        assertEquals("…two three", newest("one two three", 11))
        assertEquals("no word starts nearby", "…" + "字".repeat(26) + " API", newest("字".repeat(50) + " API", 30))
        assertEquals("not half an emoji", "…\uD83D\uDE00", newest("\uD83D\uDE00\uD83D\uDE00", 3))
    }

    @Test
    fun `takes everything back`() {
        val box = Box("before ")
        val live = LiveText(box)
        live.write("some words")
        assertTrue(live.write(""))
        assertEquals("before ", box.text)
    }
}
