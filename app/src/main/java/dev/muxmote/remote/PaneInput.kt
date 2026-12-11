package dev.muxmote.remote

import dev.muxmote.term.Attr
import dev.muxmote.term.Line

/** An editable prompt rendered by a supported client. Tmux itself doesn't expose the client's input buffer. */
data class PaneInput(val pane: String, val command: String, val text: String, private val rows: Int) {
  /** Join the lines before the cursor, then kill the remaining lines. Extra keys are no-ops at the buffer edges. */
  internal fun clearKeys() = buildList {
    repeat(rows - 1) { addAll(listOf("C-a", "BSpace")) }
    add("C-a")
    repeat(rows - 1) { addAll(listOf("C-k", "DC")) }
    add("C-k")
  }
}

private val CLAUDE_PROMPT = Regex("^❯[ \u00a0]?")
private val CODEX_PROMPT = Regex("^ *› ?")
// These are references to hidden content, not text we could paste back as-is.
private val COLLAPSED = Regex("\\[(?:Pasted text|Pasted Content|paste|Image) #?\\d", RegexOption.IGNORE_CASE)

internal fun paneInput(pane: String, command: String, x: Int, y: Int, cursorVisible: Boolean, screen: List<Line>): PaneInput? {
  val cursorRow = screen.getOrNull(y) ?: return null
  val input = PromptRows(screen, y)
  val text = when (command) {
    "pi" -> {
      // Pi hides the hardware cursor and draws its own inverted cell in the editor.
      if (!cursorVisible && cursorRow.runs.none { it.style.has(Attr.REVERSE) }) return null
      if (!input.betweenRules(allowStatus = true)) return null
      input.text()
    }
    "claude" -> {
      if (!cursorVisible || !input.betweenRules()) return null
      input.text(CLAUDE_PROMPT, x) ?: return null
    }
    "codex" -> {
      if (!cursorVisible || !input.aboveFooter()) return null
      input.text(CODEX_PROMPT, x) ?: return null
    }
    else -> return null
  }
  if (COLLAPSED.containsMatchIn(text)) return null
  return PaneInput(pane, command, text, input.rows)
}

private class PromptRows(private val screen: List<Line>, private val y: Int) {
  private val lines = screen.map { it.text }
  private var start = y
  private var end = y + 1
  val rows get() = end - start

  fun betweenRules(allowStatus: Boolean = false): Boolean {
    val top = (y - 1 downTo 0).firstOrNull {
      val line = lines[it]
      line.isBorder() || (allowStatus && line.startsWith("── ") && line.endsWith('─'))
    } ?: return false
    val bottom = (y + 1 until lines.size).firstOrNull { lines[it].isBorder() } ?: return false
    start = top + 1
    end = bottom
    // Pi can embed a status in the top border. A line count there means the draft is clipped.
    return !lines[top].isClippedBorder() && lines[bottom].isRule()
  }

  fun aboveFooter(): Boolean {
    start = (y downTo 0).firstOrNull { CODEX_PROMPT.containsMatchIn(lines[it]) } ?: return false
    val footer = lines.indexOfLast { it.isNotBlank() }
    end = (footer - 1 downTo y + 1).firstOrNull { lines[it].isBlank() } ?: return false
    return true
  }

  fun text(): String = lines.subList(start, end).joinToString("\n") { it.trimEnd() }

  fun text(marker: Regex, x: Int): String? {
    val prefix = marker.find(lines[start])?.value ?: return null
    val indent = " ".repeat(prefix.length.coerceAtLeast(2))
    if (y == start && x < indent.length) return null
    if ((start + 1 until end).any { lines[it].isNotBlank() && !lines[it].startsWith(indent) }) return null
    val first = lines[start].removePrefix(prefix)
    // Claude and Codex put a dim suggestion at the cursor when the input is empty.
    if (rows == 1 && x == indent.length && screen[start].runs.lastOrNull()?.style?.has(Attr.DIM) == true) return ""
    return (listOf(first) + lines.subList(start + 1, end).map { it.removePrefix(indent) }).joinToString("\n") { it.trimEnd() }
  }

  private fun String.isRule() = length >= 3 && all { it == '─' }

  private fun String.isBorder() = isRule() || isClippedBorder()

  private fun String.isClippedBorder() = startsWith('─') && endsWith('─') && (" ↑ " in this || " ↓ " in this)
}
