package dev.muxmote.ui

import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import dev.muxmote.data.Opened
import dev.muxmote.data.Shortcut
import dev.muxmote.remote.CommandFailed
import dev.muxmote.remote.awaitRow
import dev.muxmote.remote.LocalShell
import dev.muxmote.remote.Shell
import dev.muxmote.remote.Tmux
import dev.muxmote.remote.killServer
import dev.muxmote.remote.killSession
import dev.muxmote.remote.run
import dev.muxmote.remote.sizePinned
import dev.muxmote.remote.quote
import dev.muxmote.remote.startSession
import dev.muxmote.remote.target
import dev.muxmote.remote.windowSize
import dev.muxmote.term.Line
import dev.muxmote.term.PaneState
import dev.muxmote.term.Run
import java.io.IOException
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TerminalModelTest {
  private val local = LocalShell()
  private val time = VirtualTime()
  private val session = "agent one"
  private val tab = Opened("host", session)

  /** Runs before each tmux command; tests use it to delay or fail commands. */
  private var before: suspend (String) -> Unit = {}
  /** Runs after each tmux command has reached tmux, as when the reply is still on its way. */
  private var after: suspend (String) -> Unit = {}
  private val started = mutableListOf<String>()
  private val done = mutableListOf<String>()
  private val tmux =
    Tmux(
      Shell { command, stdin ->
        started += command
        before(command)
        local.run(command, stdin).also {
          done += command
          after(command)
        }
      }
    )

  private var load = { PaneState() }
  private var saved: PaneState? = null
  private val appScope = CoroutineScope(time.dispatcher + SupervisorJob())
  private val screenScope = CoroutineScope(time.dispatcher + SupervisorJob())
  private val locks = SessionLocks()
  private val lock = locks[tab.hostId, session]
  private val windows = PhoneWindows(locks, appScope)
  private val draft = Drafts()[tab]
  private val model = newModel()

  /** Another model on the same session, as after a tab switch and back or a recreated activity. */
  private fun newModel() = TerminalModel(tmux, tab, lock, { load() }, { saved = it }, appScope, windows, emptyList(), draft).apply { resize(Grid(30, 10)) }

  private fun submit(text: String) {
    draft.field.setTextAndPlaceCursorAtEnd(text)
    model.submitDraft {}
  }

  private fun texts() = model.lines.map { it.text }

  private fun count(command: String) = done.count { command in it }

  private fun captures() = done.count { "capture-pane" in it && "MAX=0" !in it }

  /** What the screen does on resume. It sizes the window only when its layout changes, see [setUp]. */
  private fun resume() = screenScope.launch { model.poll() }

  /** What the app does when it leaves the foreground. */
  private fun leaveApp(poll: Job) {
    poll.cancel()
    windows.handBack()
  }

  /** Resumes and waits until the phone-sized pane is shown and no command is in flight. */
  private suspend fun resumeAndSync() = resume().also { time.until { texts().size == 10 && started.size == done.size } }

  @Before
  fun setUp() = runBlocking {
    local.startSession(session)
  }

  @After
  fun tearDown() = runBlocking {
    screenScope.cancel()
    appScope.cancel()
    local.killServer()
  }

  @Test
  fun showsCachedLinesThenRemote() = runBlocking {
    load = { PaneState(screen = listOf(Line(listOf(Run("from cache"))))) }
    val remote = CompletableDeferred<Unit>()
    before = { if ("capture-pane" in it) remote.await() }
    resume()
    time.until { texts() == listOf("from cache") }
    remote.complete(Unit)
    time.until { "from cache" !in texts() }
    assertEquals(10, texts().size)
  }

  @Test
  fun resizeSetsTheWindowSize() = runBlocking {
    resumeAndSync()
    assertEquals("30x10", local.windowSize(session))
  }

  @Test
  fun submittedTextShowsUpBeforeTheNextPoll() = runBlocking {
    resumeAndSync()
    val polls = captures()
    submit("echo hi-$((6*7))")
    time.until(upTo = time.now + POLL_MS - 1) { "hi-42" in texts() }
    assertEquals(polls + 1, captures())
  }

  @Test
  fun desktopDraftCanBeEditedAndReplaced() = runBlocking {
    desktopDraft()
    resumeAndSync()
    assertEquals("echo desktop", draft.field.text.toString())
    submit("echo phone")
    time.until(upTo = time.now + POLL_MS) { texts().any { it.startsWith("phone") } || model.error != null }
    assertNull(model.error)
    assertEquals("", draft.field.text.toString())
    assertFalse(texts().any { "desktop" in it })
  }

  @Test
  fun earlySendReplacesDesktopDraftEvenBeforeTheFirstPoll() = runBlocking {
    desktopDraft()
    submit("echo phone")
    time.until(upTo = time.now + POLL_MS) { !draft.sending }
    assertNull(model.error)
    local.awaitRow(session, "❯ echo phone")
  }

  @Test
  fun pollingDoesNotOverwritePhoneEdits() = runBlocking {
    desktopDraft()
    resumeAndSync()
    draft.field.setTextAndPlaceCursorAtEnd("phone edits")
    local.run("tmux send-keys -t ${target(session)} End \\; send-keys -t ${target(session)} -l ' more'")
    time.until(upTo = time.now + POLL_MS) { "❯ echo desktop more" in texts() }
    assertEquals("phone edits", draft.field.text.toString())
  }

  @Test
  fun deletingImportedDraftClearsItWithoutPressingEnter() = runBlocking {
    desktopDraft()
    resumeAndSync()
    submit("")
    time.until(upTo = time.now + POLL_MS) { texts().none { "desktop" in it } || model.error != null }
    assertNull(model.error)
    assertEquals(1, texts().count { it == "❯" })
  }

  @Test
  fun changingPanesDoesNotSendAnImportedDraftToTheNewPane() = runBlocking {
    desktopDraft()
    resumeAndSync()
    local.run("tmux new-window -t ${target(session)}")
    submit("echo phone")
    time.until { !draft.sending }
    assertEquals("The terminal prompt is no longer active", model.error)
    assertEquals("echo phone", draft.field.text.toString())
    assertEquals(0, count("send-keys"))
  }

  /** Readline with the same screen layout and single-line editing keys as Claude's input field. */
  private suspend fun desktopDraft() {
    val rule = "─".repeat(29)
    val prompt = "$rule\\n\\[\\e7\\e[B\\r$rule\\e8\\]❯ "
    val command = "PS1=${quote(prompt)} INPUTRC=/dev/null HISTFILE=/dev/null exec -a claude bash --noprofile --norc -i"
    local.run("tmux respawn-pane -k -t ${target(session)} ${quote("bash -c " + quote(command))}")
    local.awaitRow(session, "❯")
    local.run("tmux send-keys -t ${target(session)} -l 'echo desktop' \\; send-keys -t ${target(session)} Left Left")
    local.awaitRow(session, "❯ echo desktop")
  }

  @Test
  fun shortcutSendsEveryKey() = runBlocking {
    resumeAndSync()
    model.keys(Shortcut("kk", "e c h o Space k k Enter"))
    time.until(upTo = time.now + POLL_MS - 1) { "kk" in texts() }
  }

  @Test
  fun switchingTabsSavesTheScrollbackAndKeepsThePhoneSize() = runBlocking {
    resumeAndSync().cancel()
    time.until { saved != null && !lock.isLocked }
    assertEquals(model.lines, saved!!.lines)
    assertTrue(local.sizePinned(session))
    assertEquals(0, count("window-size"))
  }

  @Test
  fun leavingTheAppRestoresTheWindowAndSavesTheScrollback() = runBlocking {
    val poll = resumeAndSync()
    assertTrue(local.sizePinned(session))
    leaveApp(poll)
    time.until { saved != null && !local.sizePinned(session) }
    assertEquals(model.lines, saved!!.lines)
  }

  @Test
  fun leavingWhileTheResizeIsInFlightRestoresTheWindow() = runBlocking {
    val resized = CompletableDeferred<Unit>()
    after = {
      if ("resize-window" in it) {
        resized.complete(Unit)
        awaitCancellation()
      }
    }
    val poll = resume()
    time.until { resized.isCompleted }
    leaveApp(poll)
    time.until { saved != null && !lock.isLocked }
    assertFalse(local.sizePinned(session))
  }

  @Test
  fun leavingAfterThePcSwitchesWindowsRestoresTheResizedOne() = runBlocking {
    val poll = resumeAndSync()
    local.run("tmux new-window -t ${target(session)}")
    leaveApp(poll)
    time.until { saved != null && !lock.isLocked }
    assertFalse(local.sizePinned(session, "0"))
  }

  @Test
  fun failedRestoreRetriesOnTheNextLeave() = runBlocking {
    var failures = 1
    before = { if ("window-size" in it && failures-- > 0) throw IOException("link down") }
    leaveApp(resumeAndSync())
    time.until { saved != null && !lock.isLocked }
    assertTrue(local.sizePinned(session))
    windows.handBack()
    time.until { !local.sizePinned(session) }
  }

  @Test
  fun closedWindowIsNotRetried() = runBlocking {
    val poll = resumeAndSync()
    local.run("tmux new-window -t ${target(session)} \\; kill-window -t ${quote("=$session:0")}")
    leaveApp(poll)
    time.until { saved != null && !lock.isLocked }
    windows.handBack()
    time.until { !lock.isLocked }
    assertEquals(1, started.count { "window-size" in it })
  }

  @Test
  fun remoteErrorShowsUntilTheNextSuccess() = runBlocking {
    resumeAndSync()
    var failures = 1
    before = { if ("capture-pane" in it && failures-- > 0) throw IOException("link down") }
    time.until(upTo = time.now + POLL_MS) { model.error == "link down" }
    time.until(upTo = time.now + POLL_MS) { model.error == null }
  }

  @Test
  fun sendErrorStaysUntilTheNextSuccessfulSend() = runBlocking {
    resumeAndSync()
    before = { if ("send-keys" in it) throw CommandFailed(1, "not a key") }
    model.keys(Shortcut("x", "Escape"))
    val polls = captures()
    time.until(upTo = time.now + 2 * POLL_MS) { captures() >= polls + 2 }
    assertEquals("not a key", model.error)
    before = {}
    model.keys(Shortcut("x", "Escape"))
    time.until(upTo = time.now + POLL_MS) { model.error == null }
  }

  @Test
  fun uploadReturnsTheRemotePath() = runBlocking {
    val path = model.upload(byteArrayOf(1))!!
    local.run("rm $path")
    assertTrue(path.startsWith("/tmp/muxmote/"))
  }

  @Test
  fun failedUploadShowsAnError() = runBlocking {
    before = { if ("muxmote/" in it) throw IOException("link down") }
    assertNull(model.upload(byteArrayOf(1)))
    assertEquals("link down", model.error)
  }

  @Test
  fun killedSessionEndsPollingWithoutAnError() = runBlocking {
    val poll = resumeAndSync()
    local.startSession("other")
    local.killSession(session)
    time.until(upTo = time.now + POLL_MS) { model.error != null || poll.isCompleted }
    assertTrue("An ended session should close", poll.isCompleted)
    assertNull(model.error)
    time.until { saved != null && !lock.isLocked }
    windows.handBack()
    time.until { !lock.isLocked }
    assertEquals(0, count("window-size"))
  }

  @Test
  fun lastSessionEndingClosesWithoutAnError() = runBlocking {
    val poll = resumeAndSync()
    local.killSession(session)
    time.until(upTo = time.now + POLL_MS) { model.error != null || poll.isCompleted }
    assertTrue("The last session should close too", poll.isCompleted)
    assertNull(model.error)
  }

  @Test
  fun openingAnAlreadyEndedSessionClosesWithoutAnError() = runBlocking {
    local.killSession(session)
    val poll = resume()
    time.until(upTo = time.now + POLL_MS) { model.error != null || poll.isCompleted }
    assertTrue("A stale saved session should close", poll.isCompleted)
    assertNull(model.error)
  }

  @Test
  fun connectionFailureKeepsTheSessionOpen() = runBlocking {
    val poll = resumeAndSync()
    before = { throw IOException("link down") }
    time.until(upTo = time.now + POLL_MS) { model.error != null }
    assertEquals("link down", model.error)
    assertTrue(poll.isActive)
  }

  @Test
  fun capturesOnlyAtPhoneSize() = runBlocking {
    val widths = mutableListOf<String>()
    before = { if ("capture-pane" in it) widths += local.windowSize(session) }
    leaveApp(resumeAndSync())
    time.until { count("window-size") == 1 }
    val polls = captures()
    resume()
    time.until { captures() > polls }
    assertEquals(listOf("30x10"), widths.distinct())
  }

  @Test
  fun quickResumeKeepsThePhoneSize() = runBlocking {
    before = { if ("window-size" in it) delay(500) }
    leaveApp(resumeAndSync())
    resume()
    time.until(upTo = time.now + POLL_MS) { count("window-size") == 1 && count("resize-window") == 2 }
    assertTrue(local.sizePinned(session))
  }

  @Test
  fun leavingWhileLoadingTheCacheLeavesTheWindowAlone() = runBlocking {
    val loading = CountDownLatch(1)
    load = {
      loading.await()
      PaneState()
    }
    val poll = resume()
    val t = System.currentTimeMillis()
    time.until { System.currentTimeMillis() > t + 300 }
    leaveApp(poll)
    loading.countDown()
    time.until { !lock.isLocked }
    assertEquals(0, count("resize-window"))
    assertEquals(0, count("window-size"))
  }

  @Test
  fun resizeErrorStaysVisible() = runBlocking {
    before = { if ("resize-window" in it) throw CommandFailed(1, "unknown command: resize-window") }
    resume()
    time.until(upTo = time.now + POLL_MS) { captures() >= 2 }
    assertNotNull(model.error)
  }

  @Test
  fun savesEvenWhenRestoringFails() = runBlocking {
    before = { if ("window-size" in it) throw IOException("gone") }
    leaveApp(resumeAndSync())
    time.until { saved != null }
  }

  @Test
  fun newModelWaitsForThePreviousHandBack() = runBlocking {
    before = { if ("window-size" in it) delay(500) }
    leaveApp(resumeAndSync())
    var cached: PaneState? = null
    load = { (saved ?: PaneState()).also { cached = it } }
    val next = newModel()
    screenScope.launch { next.poll() }
    time.until(upTo = time.now + 2 * POLL_MS) { count("window-size") == 1 && count("resize-window") == 2 && next.lines.size == 10 }
    assertTrue(local.sizePinned(session))
    assertEquals(model.lines, cached!!.lines)
  }

  @Test
  fun sendsArriveInCallOrder() = runBlocking {
    resumeAndSync()
    // cat echoes the typed line, then prints it.
    submit("exec cat")
    time.until { !draft.sending }
    before = { if ("'k'" in it) delay(50) }
    repeat(5) {
      model.keys(Shortcut("k", "k $it"))
      submit("p$it")
      time.until(upTo = time.now + AFTER_INPUT_MS) { !draft.sending }
    }
    val typed = Regex("k\\dp\\d")
    time.until(upTo = time.now + 2 * POLL_MS) { texts().count { typed.matches(it) } == 10 }
    assertEquals(List(5) { "k${it}p$it" }.flatMap { listOf(it, it) }, texts().filter { typed.matches(it) })
    assertNull(model.error)
  }

  @Test
  fun savesBeforeRestoring() = runBlocking {
    var savedFirst: Boolean? = null
    before = { if ("window-size" in it) savedFirst = saved != null }
    leaveApp(resumeAndSync())
    time.until { savedFirst != null }
    assertEquals(true, savedFirst)
  }
}
