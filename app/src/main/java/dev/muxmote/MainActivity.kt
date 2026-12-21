package dev.muxmote

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import dev.muxmote.data.Opened
import dev.muxmote.theme.MuxmoteTheme
import dev.muxmote.ui.ConceptsScreen
import dev.muxmote.ui.Finished
import dev.muxmote.ui.SessionBar
import dev.muxmote.ui.SessionsModel
import dev.muxmote.ui.SessionsScreen
import dev.muxmote.ui.SettingsScreen
import dev.muxmote.ui.TailscaleOverlay
import dev.muxmote.ui.TerminalScreen
import dev.muxmote.ui.isResumed
import dev.muxmote.ui.tabOrder
import kotlinx.serialization.json.Json

/** Keeps the open session across activity recreation and process death. */
val OpenedSaver = Saver<Opened?, String>({ it?.let { Json.encodeToString(Opened.serializer(), it) } }, { Json.decodeFromString(Opened.serializer(), it) })

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    // The theme is always dark, so the bar icons stay light whatever the system mode.
    enableEdgeToEdge(SystemBarStyle.dark(Color.TRANSPARENT), SystemBarStyle.dark(Color.TRANSPARENT))
    super.onCreate(savedInstanceState)
    val app = application as MuxmoteApp
    setContent { MuxmoteTheme { App(app) } }
  }

  override fun onStart() {
    super.onStart()
    (application as MuxmoteApp).reconnect()
  }
}

@Composable
private fun App(app: MuxmoteApp) {
  val hosts by app.settings.hosts.flow.collectAsState()
  val savedTabOrder by app.settings.tabOrder.flow.collectAsState()
  val tailscaleUp by app.tailscale.connected.collectAsState()
  val resumed = isResumed()
  val scope = rememberCoroutineScope()
  // Outside the keyed screen, so switching sessions doesn't scroll the tabs back.
  val tabScroll = rememberScrollState()
  val sessions = remember { SessionsModel(app::tmux, scope) }
  val finished = remember { Finished({ tab -> app.settings.hosts.value.find { it.id == tab.hostId }?.let(app::tmux) }, app.sessionLocks, scope) }
  // Starts on the last session opened; hosts that fail to load add no tabs, and a dot in the bar says why.
  var open by rememberSaveable(stateSaver = OpenedSaver) { mutableStateOf(app.settings.last.value) }
  var settings by rememberSaveable { mutableStateOf(false) }
  var concepts by rememberSaveable { mutableStateOf(false) }
  val host = open?.let { o -> hosts.find { it.id == o.hostId } }
  val current = open?.takeIf { host != null }
  val tabs = tabOrder(current, sessions.opened(hosts), savedTabOrder)

  LaunchedEffect(resumed, hosts, tailscaleUp, current) { if (resumed) sessions.refresh(hosts) }
  // Tab switches keep the phone size; only leaving the app gives the windows back to the PC.
  LaunchedEffect(resumed) { if (!resumed) app.windows.handBack() }
  // With nothing open (first run, or its machine deleted), the first session to load opens.
  val first = tabs.firstOrNull()
  LaunchedEffect(current, first) { if (current == null && first != null) open = first }
  LaunchedEffect(current) { app.settings.last.value = current }
  DisposableEffect(current) {
    current?.let(finished::entered)
    onDispose { current?.let(finished::left) }
  }
  BackHandler(settings) { settings = false }
  fun leave(tab: Opened) {
    if (open == tab) open = sessions.opened(hosts).firstOrNull()
  }
  suspend fun kill(tab: Opened): String? {
    val error = sessions.kill(hosts.first { it.id == tab.hostId }, tab.session)
    if (error == null) {
      app.windows.remove(tab)
      leave(tab)
    }
    return error
  }

  val topBar = @Composable { SessionBar(tabs, hosts, sessions.failures(hosts), finished.done, current, tabScroll, onSwitch = { open = it }, onReorder = { app.settings.tabOrder.value = it }, onKill = ::kill, onConcepts = { concepts = true }, onSettings = { settings = true }) }
  Box {
    when {
      settings -> SettingsScreen(app, onBack = { settings = false })
      concepts && hosts.isNotEmpty() -> ConceptsScreen(app, hosts, host ?: hosts.first(), onBack = { concepts = false })
      // Keyed so switching sessions starts a fresh screen, and the old one saves its scrollback.
      host != null && current != null -> key(host, current) {
        TerminalScreen(app, host, current.session, topBar, onSent = { finished.sent(current) }, onNew = { open = Opened(host.id, it) }, onClosed = {
          sessions.remove(current)
          leave(current)
        })
      }
      else -> SessionsScreen(app, sessions, topBar, onSettings = { settings = true })
    }
    // Settings stay usable, so machines can be edited while offline.
    if (!tailscaleUp && !settings) TailscaleOverlay(onOpen = app.tailscale::openApp)
  }
}
