package dev.muxmote.ui

import dev.muxmote.data.Opened
import dev.muxmote.remote.Tmux
import java.util.logging.Logger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock

/**
 * Windows sized to the phone. They keep that size until the app leaves the foreground: each resize makes Claude Code
 * repaint its last message at the new width, and the old copy stays in the scrollback.
 */
class PhoneWindows(private val locks: SessionLocks, private val scope: CoroutineScope) {
  private val sized = mutableMapOf<Opened, Tmux>()

  @Synchronized
  fun add(tab: Opened, tmux: Tmux) {
    sized[tab] = tmux
  }

  @Synchronized
  fun remove(tab: Opened) {
    sized.remove(tab)
  }

  /** Gives every window back to the PC. Each waits for its session's poll to end and queues before the next one. */
  fun handBack() {
    val windows = synchronized(this) { sized.toMap().also { sized.clear() } }
    for ((tab, tmux) in windows)
      scope.launch(start = CoroutineStart.UNDISPATCHED) {
        locks[tab.hostId, tab.session].withLock { remote { tmux.restoreSize(tab.session) } }?.let { Logger.getLogger("muxmote").warning("Restoring ${tab.session}: $it") }
      }
  }
}
