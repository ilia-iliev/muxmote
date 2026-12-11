package dev.muxmote.remote

import dev.muxmote.term.Ansi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PaneInputTest {
  private val rule = "─────────────────────────────"

  private fun input(command: String, x: Int, y: Int, vararg rows: String, visible: Boolean = true) =
    paneInput("%1", command, x, y, visible, Ansi.parse(rows.toList()))

  @Test
  fun piReadsOnBothSidesOfItsDrawnCursor() {
    val input = input("pi", 4, 2, "Agent response", rule, "edit\u001b[7m \u001b[0mthis", "  next line", rule, "status", visible = false)
    assertEquals("edit this\n  next line", input?.text)
  }

  @Test
  fun piReadsDraftBelowWorkingIndicator() {
    val working = "\u001b[38;2;151;118;229m── ⠹\u001b[39m \u001b[38;2;151;118;229mWorking ─────────────────"
    val input = input("pi", 9, 3, rule, "Agent response", working, "\u001b[39mtest test\u001b[7m \u001b[0m", rule, "status", visible = false)
    assertEquals("test test", input?.text)
  }

  @Test
  fun claudePlaceholderIsNotInput() {
    assertEquals("", input("claude", 2, 1, rule, "❯ \u001b[2mTry writing a test\u001b[0m", rule)?.text)
  }

  @Test
  fun codexReadsContinuationRowsButNotTheFooter() {
    val input = input("codex", 7, 0, "› first", "", "  second", "", "  Model · cwd", "  ? for shortcuts")
    assertEquals("first\n\nsecond", input?.text)
  }

  @Test
  fun skipsHiddenAndCollapsedInput() {
    assertNull(input("claude", 4, 1, rule, "❯ [Pasted text #1 +3 lines]", rule))
    assertNull(input("pi", 4, 2, rule, "───── ↑ 3 more ─────", "text", rule))
    assertNull(input("pi", 4, 2, rule, "── ⠹ Working ─ ↑ 3 more ─────", "text", rule))
    assertNull(input("claude", 4, 1, rule, "❯ text", rule, visible = false))
    assertNull(input("sh", 4, 1, rule, "❯ text", rule))
  }
}
