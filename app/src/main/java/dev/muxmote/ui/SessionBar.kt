package dev.muxmote.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.ScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.muxmote.data.Host
import dev.muxmote.data.Opened
import dev.muxmote.remote.hostTag

/** Saved tabs first, new sessions after them, plus [current] while its host is still loading. */
internal fun tabOrder(current: Opened?, sessions: List<Opened>, saved: List<Opened> = emptyList()): List<Opened> {
  val available = (sessions + listOfNotNull(current)).distinct()
  return (saved.filter { it in available } + available).distinct()
}

/** Session names, shortened, with the host's tag on names that more than one host has. */
internal fun tabLabels(tabs: List<Opened>, hosts: List<Host>) =
  tabs.map { tab ->
    val clash = tabs.count { it.session == tab.session } > 1
    val host = hosts.find { it.id == tab.hostId }
    val name = abbreviated(tab.session)
    if (clash && host != null) "$name(${hostTag(host.address)})" else name
  }

/** Uses six characters, reserving room for trailing digits, e.g. `gemma_4_737` → `gem737`. */
private fun abbreviated(name: String): String {
  if (name.length <= 6) return name
  val digits = name.takeLastWhile { it.isDigit() }
  return name.take((6 - digits.length).coerceAtLeast(0)) + digits
}

/**
 * The session tabs, with settings on the right. An amber dot marks a tab whose answer to a prompt from the phone finished while the user was away.
 * A red dot before settings means some machines failed to load; tapping it says why.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionBar(tabs: List<Opened>, hosts: List<Host>, failures: List<Pair<Host, String>>, done: List<Opened>, current: Opened?, scroll: ScrollState, onSwitch: (Opened) -> Unit, onReorder: (List<Opened>) -> Unit, onSettings: () -> Unit) {
  var showFailures by remember { mutableStateOf(false) }
  TopAppBar(
    title = { SessionTabs(tabs, hosts, done, current, scroll, onSwitch, onReorder) },
    actions = {
      if (failures.isNotEmpty()) IconButton(onClick = { showFailures = true }) { StatusDot(MaterialTheme.colorScheme.error) }
      IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings") }
    },
    colors = barColors(),
  )
  if (showFailures && failures.isNotEmpty()) FailuresDialog(failures) { showFailures = false }
}

@Composable
private fun FailuresDialog(failures: List<Pair<Host, String>>, onClose: () -> Unit) {
  AlertDialog(
    onDismissRequest = onClose,
    title = { Text("Unreachable machines") },
    text = {
      Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        failures.forEach { (host, message) ->
          Column {
            Text(host.name, fontWeight = FontWeight.SemiBold)
            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
          }
        }
      }
    },
    confirmButton = { TextButton(onClick = onClose) { Text("OK") } },
  )
}
