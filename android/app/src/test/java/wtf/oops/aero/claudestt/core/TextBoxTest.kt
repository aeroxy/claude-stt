package wtf.oops.aero.claudestt.core

import android.text.InputType.*
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextBoxTest {
    @Test
    fun `is for writing`() {
        for (variation in listOf(TYPE_TEXT_VARIATION_NORMAL, TYPE_TEXT_VARIATION_SHORT_MESSAGE, TYPE_TEXT_VARIATION_WEB_EDIT_TEXT, TYPE_TEXT_VARIATION_EMAIL_SUBJECT)) {
            assertTrue("$variation", takesProse(TYPE_CLASS_TEXT or variation or TYPE_TEXT_FLAG_MULTI_LINE or TYPE_TEXT_FLAG_CAP_SENTENCES))
        }
    }

    @Test
    fun `is never for a password`() {
        for (variation in listOf(TYPE_TEXT_VARIATION_PASSWORD, TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            assertFalse("$variation", takesProse(TYPE_CLASS_TEXT or variation or TYPE_TEXT_FLAG_NO_SUGGESTIONS))
        }
        assertFalse(takesProse(TYPE_CLASS_NUMBER or TYPE_NUMBER_VARIATION_PASSWORD))
    }

    @Test
    fun `isn't written into live where the app completes the words`() {
        assertTrue(takesLiveText(TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE))
        for (type in listOf(TYPE_TEXT_VARIATION_URI, TYPE_TEXT_FLAG_AUTO_COMPLETE, TYPE_TEXT_VARIATION_PASSWORD)) assertFalse("$type", takesLiveText(TYPE_CLASS_TEXT or type))
    }

    @Test
    fun `is not for numbers, dates or what isn't a text box`() {
        for (type in listOf(TYPE_NULL, TYPE_CLASS_NUMBER, TYPE_CLASS_PHONE, TYPE_CLASS_DATETIME)) assertFalse("$type", takesProse(type))
    }
}
