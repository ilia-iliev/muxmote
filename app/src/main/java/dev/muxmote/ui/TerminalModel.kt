package dev.muxmote.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.muxmote.data.Opened
import dev.muxmote.data.Shortcut
import dev.muxmote.remote.PaneMirror
import dev.muxmote.remote.Tmux
import dev.muxmote.term.Line
import dev.muxmote.term.PaneState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

const val POLL_MS = 1_000L
const val AFTER_INPUT_MS = 150L

data class Grid(val cols: Int, val rows: Int)

/** The window size after the layout changes to [cols]x[rows]. The keyboard keeps the rows it covers, so opening it doesn't reflow the agent. */
fun Grid.resized(cols: Int, rows: Int, imeVisible: Boolean) = Grid(cols, if (imeVisible) this.rows else rows)

/** One lock per host and session, shared by every [TerminalModel] of that session. */
class SessionLocks {
  private val locks = mutableMapOf<Pair<String, String>, Mutex>()

  @Synchronized operator fun get(hostId: String, session: String) = locks.getOrPut(hostId to session) { Mutex() }
}

/** Index of the newest row with text. */
val List<Line>.lastText
  get() = indexOfLast { it.text.isNotBlank() }

/**
 * First row to show while following output in [rows] visible rows: the top of the [screenRows]-high pane,
 * moved down only as far as needed to keep the last text row in view when the keyboard covers the rest.
 */
fun followTop(lines: List<Line>, screenRows: Int, rows: Int) =
  minOf(lines.size - rows, maxOf(lines.size - screenRows, lines.lastText - rows + 1)).coerceAtLeast(0)

/**
 * One tmux session on the terminal screen: mirrors its pane, sizes its window to the phone and sends input.
 * [scope] outlives the screen, so input still gets sent and the scrollback saved after the user leaves.
 * The window keeps the phone size until [windows] hands it back.
 */
class TerminalModel(
  private val tmux: Tmux,
  private val tab: Opened,
  /**
   * Held from a poll's start until its scrollback is saved. Shared with later models of the session and with [windows],
   * so a resize can't land before a restore, nor a cache load before the save.
   */
  private val busy: Mutex,
  private val load: () -> PaneState,
  private val save: (PaneState) -> Unit,
  private val scope: CoroutineScope,
  private val windows: PhoneWindows,
  /** Shown until the cache loads, so a session in memory draws on the first frame. */
  initial: List<Line>,
  private val draft: Draft,
) {
  private val session = tab.session
  private val wake = Channel<Unit>(Channel.CONFLATED)
  private val sends = Mutex()
  private var mirror: PaneMirror? = null
  private var size: Grid? = null
  private var applied: Grid? = null
  private var ended = false
  var lines by mutableStateOf(initial)
    private set
  private var pollError by mutableStateOf<String?>(null)
  private var sendError by mutableStateOf<String?>(null)
  /** A failed send stays until a send succeeds; polls running right after it would otherwise hide it. */
  val error
    get() = sendError ?: pollError

  /** Mirrors until cancelled or the session ends, then stores the scrollback. */
  suspend fun poll() {
    busy.lock()
    try {
      val mirror = mirror ?: loadMirror()
      while (!ended) {
        // Capturing before the resize would mix PC-width rows into the phone-width scrollback.
        val error = size?.let { sync(mirror, it) }
        if (error != null && sessionEnded()) {
          ended = true
          windows.remove(tab)
          pollError = null
          sendError = null
          return
        }
        pollError = error
        withTimeoutOrNull(POLL_MS) { wake.receive() }
      }
    } finally {
      applied = null
      scope.launch {
        try {
          mirror?.let { withContext(Dispatchers.IO) { save(it.state) } }
        } finally {
          busy.unlock()
        }
      }
    }
  }

  /** Sizes the window to [cols]x[rows] from the next poll on. */
  fun resize(size: Grid) {
    this.size = size
    wake.trySend(Unit)
  }

  fun submitDraft(onSent: () -> Unit) {
    if (draft.sending) return
    val text = draft.field.text.toString()
    val replacing = draft.replacing
    draft.sending = true
    send {
      try {
        tmux.submit(session, text, replacing)
        draft.sent(text)
      } finally {
        draft.sending = false
      }
    }
    onSent()
  }

  fun keys(shortcut: Shortcut) = send { tmux.keys(session, shortcut.keys.split(' ').filter { it.isNotBlank() }) }

  /** Copies [png] to the host and returns its path there, or null after showing the error. */
  suspend fun upload(png: ByteArray) = fetch { tmux.upload(png) }

  /** Starts a session in [directory] and returns its name, or null after showing the error. */
  suspend fun newSession(directory: String) = fetch { tmux.newSession(directory) }

  /** The files around the pane's working directory, or null after showing the error. */
  suspend fun files() = fetch { tmux.files(session) }

  private suspend fun <T> fetch(block: suspend () -> T): T? {
    var result: T? = null
    sendError = remote { result = block() }
    return result
  }

  private suspend fun sync(mirror: PaneMirror, size: Grid): String? = sends.withLock {
    val resizeError = remote { fit(size) }
    remote {
      if (mirror.sync()) lines = mirror.state.lines
      draft.sync(mirror.input)
    } ?: resizeError
  }

  /** A capture failure alone isn't enough: a network or command error must not close the tab. */
  private suspend fun sessionEnded(): Boolean {
    var missing = false
    remote { missing = tmux.sessions().none { it.name == session } }
    return missing
  }

  private suspend fun fit(size: Grid) {
    if (size == applied) return
    val window = tmux.windowId(session)
    // Added first: leaving the app cancels the poll before the reply arrives, and tmux has resized by then.
    windows.add(tab, window, tmux)
    tmux.resize(window, size.cols, size.rows)
    applied = size
  }

  /** Starts right away and queues on [sends], so keys and submits reach tmux in the order they were pressed. */
  private fun send(block: suspend () -> Unit) =
    scope.launch(start = CoroutineStart.UNDISPATCHED) {
      sends.withLock { sendError = remote(block) }
      delay(AFTER_INPUT_MS)
      wake.trySend(Unit)
    }

  private suspend fun loadMirror(): PaneMirror {
    val cached = withContext(Dispatchers.IO) { load() }
    lines = cached.lines
    return PaneMirror(tmux, session, cached).also { mirror = it }
  }
}
