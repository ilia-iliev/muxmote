package dev.muxmote.remote

import dev.muxmote.term.Ansi
import dev.muxmote.term.Line
import dev.muxmote.term.MAX_HISTORY
import kotlinx.coroutines.delay

// Non-interactive shells often miss user-installed binaries.
private const val PATH_PREFIX = "PATH=\"\$HOME/.local/bin:/opt/homebrew/bin:/usr/local/bin:\$PATH\"\n"
// -u keeps non-ASCII session names intact when the remote shell runs in the C locale.
private const val TMUX = "tmux -u"
// Without a UTF-8 locale tmux prints tabs as "_"; session names can't contain ':', and the command goes last.
private const val SESSION_FORMAT = "#{session_name}:#{session_windows}:#{session_attached}:#{session_activity}:#{pane_current_command}"
private val SNAPSHOT_SCRIPT = Tmux::class.java.getResource("/snapshot.sh")!!.readText()
private val FILES_SCRIPT = Tmux::class.java.getResource("/files.sh")!!.readText()
// Enough for most repositories, few enough to filter on every keystroke.
private const val MAX_FILES = 20_000

/** The session's current window, matched by exact name. */
internal fun target(session: String) = quote("=$session:")

/** Paths relative to a pane's working directory. [changed] are the ones with uncommitted changes. */
data class RemoteFiles(val changed: List<String>, val all: List<String>)

data class TmuxSession(val name: String, val windows: Int, val attached: Boolean, val activity: Long, val command: String)

/**
 * One sync of a pane. [history] is the newest part of the scrollback, [screen] the visible rows. [alternate] is true while a
 * full-screen app has the alternate screen, and then [history] is empty.
 */
data class Snapshot(
  val hash: String,
  val historySize: Int,
  val historyLimit: Int,
  val width: Int,
  val alternate: Boolean,
  val history: List<Line>,
  val screen: List<Line>,
  val input: PaneInput?,
) {
  /** True when [history] holds as much of the scrollback as a sync keeps. */
  val complete: Boolean
    get() = history.size >= minOf(historySize, MAX_HISTORY)
}

class Tmux(private val shell: Shell) {
  suspend fun sessions(): List<TmuxSession> {
    val out =
      try {
        sh("$TMUX list-sessions -F ${quote(SESSION_FORMAT)}")
      } catch (e: CommandFailed) {
        if ("no server running" in e.stderr || "error connecting to" in e.stderr) return emptyList()
        throw e
      }
    return out.lines().filter { it.isNotBlank() }.map { parseSession(it) }.sortedByDescending { it.activity }
  }

  /**
   * The id of the session's current window, such as `@3`. It stays with the window when the PC switches to another one.
   * display alone prints a blank line for a missing session, so has-session makes it fail.
   */
  suspend fun windowId(session: String): String {
    val t = target(session)
    return sh("$TMUX has-session -t $t \\; display -p -t $t '#{window_id}'").trim()
  }

  /** Sizes the window with id [window]. Also blanks the space the attached clients show around it, which tmux fills with dots. */
  suspend fun resize(window: String, cols: Int, rows: Int) {
    val t = quote(window)
    sh("$TMUX resize-window -t $t -x $cols -y $rows \\; set-option -w -t $t fill-character ' '")
  }

  /** Starts a detached session in [directory] (blank means home, a leading `~` is expanded) and returns its name. */
  suspend fun newSession(directory: String): String {
    val dir =
      when {
        directory.isEmpty() -> ""
        directory.startsWith("~") -> "\"\$HOME\"" + quote(directory.drop(1))
        else -> quote(directory)
      }
    return sh("cd $dir && $TMUX new-session -d -P -F '#{session_name}' -c \"\$PWD\"").trim()
  }

  /** Ends the session with every window and process in it. */
  suspend fun kill(session: String) {
    sh("$TMUX kill-session -t ${target(session)}")
  }

  /** Hands the size of the window with id [window] back to the attached clients. */
  suspend fun restoreSize(window: String) {
    val t = quote(window)
    sh("$TMUX set-option -wu -t $t window-size \\; set-option -wu -t $t fill-character")
  }

  /** Fetches at least [rows] of history. Returns null when the pane is unchanged since the sync that produced [previousHash]. */
  suspend fun snapshot(session: String, knownHistory: Int, previousHash: String, rows: Int) =
    capture(target(session), knownHistory, previousHash, rows, MAX_HISTORY)

  private suspend fun capture(t: String, knownHistory: Int, previousHash: String, rows: Int, max: Int): Snapshot? {
    val vars = "T=$t KNOWN=$knownHistory PREV=${quote(previousHash)} ROWS=$rows MAX=$max\n"
    return parseSnapshot(sh(vars + SNAPSHOT_SCRIPT))
  }

  /** A checksum of the visible rows, for telling whether the pane is still changing. */
  suspend fun screenHash(session: String) = sh("s=\$($TMUX capture-pane -p -t ${target(session)}) && printf %s \"\$s\" | cksum")

  /** Replaces a recognizable draft, pastes [text] with bracketed paste, then presses Enter. */
  suspend fun submit(session: String, text: String, replacing: PaneInput? = null) {
    val target = target(session)
    // The first poll may not have reached the phone yet. Check the current pane before pasting.
    val current = if (replacing != null || text.isNotEmpty()) prompt(target) else null
    if (replacing != null) {
      check(current != null && current.pane == replacing.pane && current.command == replacing.command) { "The terminal prompt is no longer active" }
    }
    val t = current?.let { quote(it.pane) } ?: target
    if (current != null) {
      if (current.text != text && current.text.isNotEmpty()) clearPrompt(t, current)
      // Removing an imported draft should not accept a suggestion on the now empty prompt.
      if (text.isEmpty()) return
    }
    // Submit an unchanged draft in place: the client's buffer may have whitespace tmux couldn't see.
    val payload = if (current?.text == text) "" else text
    // A buffer per command, so overlapping submits don't paste each other's text.
    val b = "muxmote-\$\$"
    val paste = "$TMUX load-buffer -b $b - && $TMUX paste-buffer -p -d -b $b -t $t && "
    sh((if (payload.isEmpty()) "" else paste) + "$TMUX send-keys -t $t Enter", payload)
  }

  private suspend fun prompt(t: String) = capture(t, 0, "", 0, 0)?.input

  private suspend fun clearPrompt(t: String, current: PaneInput) {
    sendKeys(t, current.clearKeys())
    // Don't paste or press Enter if a custom key binding didn't clear the old draft.
    repeat(4) {
      val cleared = prompt(t)
      if (cleared?.command == current.command && cleared.text.isEmpty()) return
      delay(50)
    }
    error("Couldn't clear the terminal draft")
  }

  /** Sends tmux key names such as `Escape`, `C-d` or `PPage`. */
  suspend fun keys(session: String, keys: List<String>) = sendKeys(target(session), keys)

  private suspend fun sendKeys(t: String, keys: List<String>) {
    sh("$TMUX send-keys -t $t -- " + keys.joinToString(" ") { quote(it) })
  }

  /** Writes [png] to a new file only the remote user can read and returns its path. */
  suspend fun upload(png: ByteArray): String {
    // noclobber refuses an existing file, even one someone else planted in the shared directory.
    val f = "/tmp/muxmote/\$(date +%Y%m%d-%H%M%S)-\$\$.png"
    return sh("umask 077; set -C; mkdir -p /tmp/muxmote && f=$f && cat > \"\$f\" && printf %s \"\$f\"", png)
  }

  /** The files under the working directory of the session's pane. */
  suspend fun files(session: String): RemoteFiles {
    val rows = sh("T=${target(session)} MAX=$MAX_FILES\n" + FILES_SCRIPT).lines()
    val blank = rows.indexOf("")
    return RemoteFiles(rows.take(blank), rows.drop(blank + 1).filter { it.isNotEmpty() })
  }

  private suspend fun sh(script: String, stdin: String = "") = sh(script, stdin.encodeToByteArray())

  private suspend fun sh(script: String, stdin: ByteArray) = shell.run("sh -c " + quote(PATH_PREFIX + script), stdin)

  private fun parseSession(row: String): TmuxSession {
    val f = row.split(':', limit = 5)
    return TmuxSession(f[0], f[1].toInt(), f[2] != "0", f[3].toLong(), f.getOrElse(4) { "" })
  }

  private fun parseSnapshot(out: String): Snapshot? {
    val rows = out.removeSuffix("\n").split('\n')
    if (rows[0] == "=") return null
    val requested = rows[0].substringBefore(' ').toInt()
    val hash = rows[0].substringAfter(' ')
    val meta = rows[1].split(' ', limit = 11)
    val (historySize, historyLimit, height, width, alternate) = meta.take(5).map { it.toInt() }
    val historyRows = minOf(historySize, requested)
    // Command substitution strips trailing blank rows, so pad them back.
    val captured = rows.drop(2) + List(maxOf(0, historyRows + height - (rows.size - 2))) { "" }
    val lines = Ansi.parse(captured)
    val screen = lines.drop(historyRows).take(height)
    val input = if (meta[9] == "0") paneInput(meta[5], meta[10], meta[6].toInt(), meta[7].toInt(), meta[8] == "1", screen) else null
    return Snapshot(hash, historySize, historyLimit, width, alternate == 1, lines.take(historyRows), screen, input)
  }
}
