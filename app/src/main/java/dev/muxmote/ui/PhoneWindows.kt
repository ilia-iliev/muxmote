package dev.muxmote.ui

import dev.muxmote.data.Opened
import dev.muxmote.remote.CommandFailed
import dev.muxmote.remote.Tmux
import java.util.logging.Logger
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/** A window of [tab] by its tmux id, so it's still found after the PC switches the session to another window. */
private data class Window(val tab: Opened, val id: String)

/**
 * Windows sized to the phone. They keep that size until the app leaves the foreground: each resize makes Claude Code
 * repaint its last message at the new width, and the old copy stays in the scrollback.
 */
class PhoneWindows(private val locks: SessionLocks, private val scope: CoroutineScope) {
  private val sized = mutableMapOf<Window, Tmux>()
  private val log = Logger.getLogger("muxmote")

  @Synchronized
  fun add(tab: Opened, window: String, tmux: Tmux) {
    sized[Window(tab, window)] = tmux
  }

  @Synchronized
  fun remove(tab: Opened) {
    sized.keys.removeAll { it.tab == tab }
  }

  /** Gives every window back to the PC. Each waits for its session's poll to end and queues before the next one. */
  fun handBack() {
    val windows = synchronized(this) { sized.toMap().also { sized.clear() } }
    for ((window, tmux) in windows)
      scope.launch(start = CoroutineStart.UNDISPATCHED) { locks[window.tab.hostId, window.tab.session].withLock { restore(window, tmux) } }
  }

  /** tmux refuses a window that's gone, so only other failures, such as a dropped link, are retried on the next hand-back. */
  private suspend fun restore(window: Window, tmux: Tmux) {
    try {
      tmux.restoreSize(window.id)
    } catch (e: CancellationException) {
      throw e
    } catch (e: CommandFailed) {
      log.warning("Restoring ${window.tab.session}: ${e.message}")
    } catch (e: Exception) {
      log.warning("Restoring ${window.tab.session}, retrying on the next leave: ${e.message}")
      synchronized(this) { sized.putIfAbsent(window, tmux) }
    }
  }
}
