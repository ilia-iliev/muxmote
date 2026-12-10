package dev.muxmote.ui

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.muxmote.data.Opened
import dev.muxmote.remote.PaneInput

/** Each session's unsent input. It lives as long as the process, so it survives tab switches and the app going to the background. */
class Drafts {
  private val drafts = mutableMapOf<Opened, Draft>()

  operator fun get(tab: Opened) = drafts.getOrPut(tab) { Draft() }
}

class Draft {
  val field = TextFieldState()
  internal var sending by mutableStateOf(false)
  private var mirrored: PaneInput? = null
  private var latest: PaneInput? = null

  internal val replacing
    get() = mirrored?.takeIf { it.text.isNotEmpty() } ?: latest?.takeIf { it.text.isNotEmpty() }

  internal fun isMirrored(text: String) = text == mirrored?.text

  internal fun sync(input: PaneInput?) {
    if (sending) return
    latest = input
    val text = field.text.toString()
    // Keep phone edits, and don't interpret an unrecognized screen as an empty prompt.
    if (text != mirrored?.text.orEmpty() || input == null) return
    mirrored = input
    if (text != input.text) field.setTextAndPlaceCursorAtEnd(input.text)
  }

  internal fun sent(text: String) {
    mirrored = null
    latest = null
    if (field.text.toString() == text) field.clearText()
  }
}
