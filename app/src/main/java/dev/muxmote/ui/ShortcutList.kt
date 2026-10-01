package dev.muxmote.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.muxmote.data.Shortcut
import kotlinx.coroutines.isActive

/** Cross a neighbour's centre before moving into its slot. */
internal fun dragTarget(from: Int, center: Float, centers: List<Float>): Int {
  var target = from
  while (target < centers.lastIndex && center > centers[target + 1]) target++
  while (target > 0 && center < centers[target - 1]) target--
  return target
}

internal fun <T> List<T>.moved(from: Int, to: Int): List<T> =
  toMutableList().also { it.add(to, it.removeAt(from)) }

private data class ShortcutDrag(val from: Int, val center: Float, val pointer: Float)

/** Keep the source slots fixed during a drag, then persist the new order on release. */
@Composable
internal fun ShortcutList(
  shortcuts: List<Shortcut>,
  scroll: LazyListState,
  viewport: Rect,
  onEdit: (Int) -> Unit,
  onMove: (Int, Int) -> Unit,
) {
  val bounds = remember(shortcuts) { mutableStateMapOf<Int, Rect>() }
  var drag by remember(shortcuts) { mutableStateOf<ShortcutDrag?>(null) }
  val move by rememberUpdatedState(onMove)
  val viewportNow by rememberUpdatedState(viewport)
  val density = LocalDensity.current
  val edge = with(density) { 64.dp.toPx() }
  val step = with(density) { 12.dp.toPx() }
  val divider = with(density) { 1.dp.toPx() }
  fun targetFor(current: ShortcutDrag) = dragTarget(
    current.from, current.center,
    shortcuts.indices.map { bounds[it]?.center?.y ?: Float.POSITIVE_INFINITY },
  )
  val target = drag?.let(::targetFor)

  // A held handle scrolls at the screen edges, even when the finger stops moving.
  LaunchedEffect(drag != null) {
    while (isActive && drag != null) {
      withFrameNanos { }
      val current = drag ?: break
      val view = viewportNow
      val amount = when {
        current.pointer < view.top + edge -> -step * ((view.top + edge - current.pointer) / edge).coerceIn(0f, 1f)
        current.pointer > view.bottom - edge -> step * ((current.pointer - view.bottom + edge) / edge).coerceIn(0f, 1f)
        else -> 0f
      }
      if (amount != 0f) scroll.scrollBy(amount)
    }
  }

  shortcuts.forEachIndexed { i, shortcut ->
    if (i > 0) Hairline()
    val active = drag
    val shift = when {
      active == null -> 0f
      i == active.from -> active.center - (bounds[i]?.center?.y ?: active.center)
      target != null && i > active.from && i <= target -> -(bounds[active.from]?.height ?: 0f) - divider
      target != null && i < active.from && i >= target -> (bounds[active.from]?.height ?: 0f) + divider
      else -> 0f
    }
    Box(Modifier.zIndex(if (active?.from == i) 1f else 0f).onGloballyPositioned {
      val position = it.positionInRoot()
      bounds[i] = Rect(position.x, position.y, position.x + it.size.width, position.y + it.size.height)
    }) {
      ListItem(
        headlineContent = { Text(shortcut.label, fontWeight = FontWeight.Medium) },
        supportingContent = { Text(shortcut.keys, fontFamily = FontFamily.Monospace) },
        trailingContent = {
          var handleTop by remember { mutableStateOf(0f) }
          val color = MaterialTheme.colorScheme.onSurfaceVariant
          Canvas(
            Modifier.size(48.dp)
              .onGloballyPositioned { handleTop = it.boundsInRoot().top }
              .semantics {
                contentDescription = "Drag to reorder ${shortcut.label}"
                customActions = buildList {
                  if (i > 0) add(CustomAccessibilityAction("Move up") { move(i, i - 1); true })
                  if (i < shortcuts.lastIndex) add(CustomAccessibilityAction("Move down") { move(i, i + 1); true })
                }
              }
              .pointerInput(shortcuts, i) {
                detectDragGestures(
                  onDragStart = { position ->
                    bounds[i]?.let { drag = ShortcutDrag(i, it.center.y, handleTop + position.y) }
                  },
                  onDragCancel = { drag = null },
                  onDragEnd = {
                    drag?.let { current ->
                      val to = targetFor(current)
                      drag = null
                      if (current.from != to) move(current.from, to)
                    }
                  },
                  onDrag = { change, amount ->
                    change.consume()
                    drag = drag?.let { it.copy(center = it.center + amount.y, pointer = it.pointer + amount.y) }
                  },
                )
              },
          ) {
            for (x in listOf(-3.dp.toPx(), 3.dp.toPx())) {
              for (y in listOf(-6.dp.toPx(), 0f, 6.dp.toPx())) {
                drawCircle(color, 1.5.dp.toPx(), Offset(center.x + x, center.y + y))
              }
            }
          }
        },
        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.graphicsLayer {
          translationY = shift
          shadowElevation = if (active?.from == i) 8.dp.toPx() else 0f
        }.clickable(enabled = active == null) { onEdit(i) },
      )
    }
  }
}
