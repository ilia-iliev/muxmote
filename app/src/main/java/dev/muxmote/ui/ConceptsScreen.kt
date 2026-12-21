package dev.muxmote.ui

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.muxmote.MuxmoteApp
import dev.muxmote.data.Host
import dev.muxmote.remote.Concept
import dev.muxmote.remote.Concepts
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val timestamp = DateTimeFormatter.ofPattern("MMM d · HH:mm").withZone(ZoneId.systemDefault())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConceptsScreen(app: MuxmoteApp, hosts: List<Host>, initial: Host, onBack: () -> Unit) {
  var machine by rememberSaveable { mutableStateOf(initial.id) }
  val host = hosts.firstOrNull { it.id == machine } ?: initial
  key(host) {
    val gallery = remember { app.concepts(host) }
    val previews = remember { LruCache<String, ImageBitmap>(24) }
    var items by remember { mutableStateOf<List<Concept>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var project by rememberSaveable { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<Concept?>(null) }
    val grid = rememberLazyGridState()
    val active = isResumed() && selected == null
    LaunchedEffect(active) {
      while (active) {
        error = remote {
          val updated = gallery.refresh()
          // A keyed grid otherwise keeps the old first tile in place and hides new arrivals above it.
          if (items != null && items !== updated && !grid.canScrollBackward) grid.requestScrollToItem(0)
          items = updated
        }
        delay(5000)
      }
    }
    val visible = items.orEmpty().filter { project == null || it.project == project }
    val back: () -> Unit = { if (selected == null) onBack() else selected = null }
    BackHandler(onBack = back)
    Scaffold(topBar = {
      TopAppBar(
        title = { Text(selected?.title ?: "Concepts", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        navigationIcon = { IconButton(onClick = back) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        actions = {
          if (selected == null) {
            if (hosts.size > 1) MachineMenu(host, hosts) { machine = it.id }
            if (visible.isNotEmpty()) TextButton(onClick = { selected = visible.first() }) { Text("Latest") }
          }
        },
        colors = barColors(),
      )
    }) { padding ->
      Column(Modifier.padding(padding).fillMaxSize()) {
        val item = selected
        if (item != null) {
          ConceptViewer(gallery, item)
          return@Column
        }
        error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (items.isNullOrEmpty()) {
          if (error == null) Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (items == null) CircularProgressIndicator()
            else Column(Modifier.padding(24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
              Text("No concepts on ${host.name}", style = MaterialTheme.typography.titleMedium)
              Text("Run concept publish mockup.html on this machine, or ask your agent to publish a concept.")
            }
          }
          return@Column
        }
        val projects = items.orEmpty().map { it.project }.distinct().sorted()
        if (projects.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
          (listOf(null) + projects).forEach { name ->
            FilterChip(selected = project == name, onClick = { project = name; grid.requestScrollToItem(0) }, label = { Text(name ?: "All") })
          }
        }
        LazyVerticalGrid(
          GridCells.Adaptive(150.dp), state = grid, contentPadding = PaddingValues(12.dp),
          horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          items(visible, key = { it.id }) { concept -> ConceptTile(gallery, concept, previews) { selected = concept } }
        }
      }
    }
  }
}

@Composable
private fun MachineMenu(host: Host, hosts: List<Host>, select: (Host) -> Unit) {
  var expanded by remember { mutableStateOf(false) }
  Box {
    TextButton(onClick = { expanded = true }) {
      Text(host.name.take(14))
      Icon(Icons.Filled.ArrowDropDown, "Switch machine")
    }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
      hosts.forEach { other -> DropdownMenuItem(text = { Text(other.name) }, onClick = { expanded = false; select(other) }) }
    }
  }
}

@Composable
private fun ConceptTile(gallery: Concepts, item: Concept, previews: LruCache<String, ImageBitmap>, open: () -> Unit) {
  var image by remember { mutableStateOf(previews.get(item.id)) }
  var error by remember { mutableStateOf<String?>(null) }
  LaunchedEffect(item) {
    if (image == null) error = remote {
      val bytes = gallery.thumbnail(item)
      image = withContext(Dispatchers.Default) {
        val bitmap = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size)) { "Invalid thumbnail" }
        bitmap.asImageBitmap().also { previews.put(item.id, it) }
      }
    }
  }
  val colors = MaterialTheme.colorScheme
  Surface(onClick = open, color = colors.surfaceContainer, shape = MaterialTheme.shapes.large) {
    Column {
      Box(Modifier.fillMaxWidth().aspectRatio(400f / 520).background(colors.surfaceContainerHigh), contentAlignment = Alignment.Center) {
        image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
        error?.let { Text(it, Modifier.padding(8.dp), style = MaterialTheme.typography.bodySmall, color = colors.error) }
      }
      Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Text(item.project, style = MaterialTheme.typography.labelMedium, color = colors.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(item.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(timestamp.format(Instant.ofEpochMilli(item.created)), style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
      }
    }
  }
}
