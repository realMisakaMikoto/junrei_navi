package cn.anitabi.navigator.ui.home.layers

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.saveable.SaverScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is left of the typed text when the field is composed again. */
class SearchFieldTest {
    @Test
    fun comingBackToTheSearchBringsBackItsTextWithoutTheKeyboard() {
        val typed = SearchInput("opening-1", TextFieldState("Synthetic"))
        assertTrue(typed.isNew)

        val back = typed.composedAgain("opening-1")!!
        assertEquals("Synthetic", back.text.text.toString())
        assertFalse(back.isNew)
        // Leaving it once more, for the next result, changes nothing.
        assertEquals("Synthetic", back.composedAgain("opening-1")!!.text.text.toString())
    }

    @Test
    fun aNewOpeningOfTheSearchDoesNotBringBackTheLastText() {
        val typed = SearchInput("opening-1", TextFieldState("Synthetic"))
        assertNull(typed.composedAgain("opening-2"))
        assertNull(SearchInput(null, TextFieldState("Synthetic")).composedAgain("opening-1"))
    }

    @Test
    fun aRestartOfTheAppBringsBackTheTextOnce() {
        // The app does not know after a restart which opening it was, so the first one counts.
        val back = SearchInput("opening-1", TextFieldState("Synthetic")).composedAgain(null)!!
        assertEquals("Synthetic", back.text.text.toString())
        assertFalse(back.isNew)
        assertEquals("Synthetic", back.composedAgain(null)!!.text.text.toString())
        assertNull(back.composedAgain("opening-2"))
    }

    private fun SearchInput.composedAgain(opening: String?): SearchInput? {
        val everythingFits = SaverScope { true }
        val saved = with(searchInputSaver(this.opening)) { everythingFits.save(this@composedAgain) }
        return searchInputSaver(opening).restore(saved!!)
    }
}
