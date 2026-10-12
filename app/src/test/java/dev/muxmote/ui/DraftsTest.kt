package dev.muxmote.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import dev.muxmote.data.Opened
import org.junit.Assert.assertEquals
import org.junit.Test

class DraftsTest {
  private val a = Opened("h1", "a")
  private val b = Opened("h1", "b")

  @Test
  fun aSessionGetsItsDraftBack() {
    val drafts = Drafts()
    drafts[a].setTextAndPlaceCursorAtEnd("half typed")
    assertEquals("half typed", drafts[a].text.toString())
  }

  @Test
  fun eachSessionHasItsOwnDraft() {
    val drafts = Drafts()
    drafts[a].setTextAndPlaceCursorAtEnd("for a")
    assertEquals("", drafts[b].text.toString())
  }
}
