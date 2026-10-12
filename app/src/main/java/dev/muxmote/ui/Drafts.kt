package dev.muxmote.ui

import androidx.compose.foundation.text.input.TextFieldState
import dev.muxmote.data.Opened

/** Each session's unsent input. It lives as long as the process, so it survives tab switches and the app going to the background. */
class Drafts {
  private val drafts = mutableMapOf<Opened, TextFieldState>()

  operator fun get(tab: Opened) = drafts.getOrPut(tab) { TextFieldState() }
}
