package dev.muxmote.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.muxmote.data.Host
import dev.muxmote.data.Opened
import kotlin.math.abs
import kotlinx.coroutines.isActive

private data class TabDrag(val from: Int, val start: Float, val center: Float, val pointer: Float)

/**
 * Long-press opens the tab's menu, and dragging past the touch slop closes it and reorders; ordinary swipes still scroll the bar. The
 * order commits only on release. The menu opens on the press because a release in place is consumed by the tab's click.
 */
@Composable
internal fun SessionTabs(
  tabs: List<Opened>,
  hosts: List<Host>,
  done: List<Opened>,
  current: Opened?,
  scroll: ScrollState,
  onSwitch: (Opened) -> Unit,
  onReorder: (List<Opened>) -> Unit,
  onKill: (Opened) -> Unit,
) {
  val bounds = remember(tabs) { mutableStateMapOf<Int, Rect>() }
  var drag by remember(tabs) { mutableStateOf<TabDrag?>(null) }
  var viewport by remember { mutableStateOf(Rect.Zero) }
  var menu by remember { mutableStateOf<Opened?>(null) }
  val reorder by rememberUpdatedState(onReorder)
  val density = LocalDensity.current
  val edge = with(density) { 32.dp.toPx() }
  val step = with(density) { 8.dp.toPx() }
  val gap = with(density) { 4.dp.toPx() }
  val slop = LocalViewConfiguration.current.touchSlop
  val haptics = LocalHapticFeedback.current
  fun targetFor(active: TabDrag) = dragTarget(
    active.from, active.center,
    tabs.indices.map { bounds[it]?.center?.x ?: Float.POSITIVE_INFINITY },
  )
  fun move(from: Int, to: Int) {
    if (from != to) reorder(tabs.moved(from, to))
  }
  val target = drag?.let(::targetFor)

  // Keep scrolling at either edge even if the finger is held still.
  LaunchedEffect(drag != null) {
    while (isActive && drag != null) {
      withFrameNanos { }
      val active = drag ?: break
      val edgeSize = edge.coerceAtMost(viewport.width / 2)
      if (edgeSize <= 0f) continue
      val amount = when {
        active.pointer < viewport.left + edgeSize -> -step * ((viewport.left + edgeSize - active.pointer) / edgeSize).coerceIn(0f, 1f)
        active.pointer > viewport.right - edgeSize -> step * ((active.pointer - viewport.right + edgeSize) / edgeSize).coerceIn(0f, 1f)
        else -> 0f
      }
      if (amount != 0f) scroll.scrollBy(amount)
    }
  }

  Box(Modifier.onGloballyPositioned { viewport = it.boundsInRoot() }) {
    Row(Modifier.horizontalScroll(scroll), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
      tabs.zip(tabLabels(tabs, hosts)).forEachIndexed { i, (tab, label) ->
        key(tab) {
          val active = drag
          val selected = tab == current
          val shift = when {
            active == null -> 0f
            i == active.from -> active.center - (bounds[i]?.center?.x ?: active.center)
            target != null && i > active.from && i <= target -> -(bounds[active.from]?.width ?: 0f) - gap
            target != null && i < active.from && i >= target -> (bounds[active.from]?.width ?: 0f) + gap
            else -> 0f
          }
          Box(Modifier.zIndex(if (active?.from == i) 1f else 0f).onGloballyPositioned {
            val position = it.positionInRoot()
            bounds[i] = Rect(position.x, position.y, position.x + it.size.width, position.y + it.size.height)
          }.pointerInput(tabs, i) {
            detectDragGesturesAfterLongPress(
              onDragStart = { position ->
                haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                bounds[i]?.let { drag = TabDrag(i, it.center.x, it.center.x, it.left + position.x) }
                menu = tab
              },
              onDragCancel = { drag = null },
              onDragEnd = {
                drag?.let {
                  val to = targetFor(it)
                  drag = null
                  move(it.from, to)
                }
              },
              onDrag = { change, amount ->
                change.consume()
                drag = drag?.let { it.copy(center = it.center + amount.x, pointer = it.pointer + amount.x) }?.also { if (abs(it.center - it.start) >= slop) menu = null }
              },
            )
          }) {
            Surface(
              onClick = { onSwitch(tab) },
              enabled = !selected && active == null,
              shape = CircleShape,
              color = when {
                selected -> MaterialTheme.colorScheme.primaryContainer
                active?.from == i -> MaterialTheme.colorScheme.surfaceContainerHigh
                else -> Color.Transparent
              },
              contentColor = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.graphicsLayer { translationX = shift }.semantics {
                customActions = buildList {
                  if (i > 0) add(CustomAccessibilityAction("Move left") { move(i, i - 1); true })
                  if (i < tabs.lastIndex) add(CustomAccessibilityAction("Move right") { move(i, i + 1); true })
                  add(CustomAccessibilityAction("Kill session") { onKill(tab); true })
                }
              },
            ) {
              Row(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                if (tab in done) StatusDot(MaterialTheme.colorScheme.primary)
                Text(label, style = MaterialTheme.typography.labelLarge, fontFamily = FontFamily.Monospace, fontWeight = if (selected) FontWeight.Bold else null, maxLines = 1)
              }
            }
            DropdownMenu(expanded = menu == tab, onDismissRequest = { menu = null }) {
              DropdownMenuItem(text = { Text("Kill session") }, onClick = {
                menu = null
                onKill(tab)
              })
            }
          }
        }
      }
    }
  }
}
