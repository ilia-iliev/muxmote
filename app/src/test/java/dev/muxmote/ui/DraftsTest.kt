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
    drafts[a].field.setTextAndPlaceCursorAtEnd("half typed")
    assertEquals("half typed", drafts[a].field.text.toString())
  }

  @Test
  fun eachSessionHasItsOwnDraft() {
    val drafts = Drafts()
    drafts[a].field.setTextAndPlaceCursorAtEnd("for a")
    assertEquals("", drafts[b].field.text.toString())
  }
}
