package dev.muxmote.ui

import dev.muxmote.data.Settings
import dev.muxmote.data.Shortcut
import dev.muxmote.data.MemoryStore
import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutDragTest {
  private val centers = listOf(40f, 120f, 200f, 280f)

  @Test
  fun staysInPlaceUntilTheNextCenterIsCrossed() {
    assertEquals(1, dragTarget(1, 199f, centers))
    assertEquals(1, dragTarget(1, 200f, centers))
    assertEquals(2, dragTarget(1, 201f, centers))
  }

  @Test
  fun canDragInBothDirectionsAcrossSeveralRows() {
    assertEquals(3, dragTarget(0, 290f, centers))
    assertEquals(0, dragTarget(3, 30f, centers))
  }

  @Test
  fun clampsAtEitherEnd() {
    assertEquals(0, dragTarget(1, -1000f, centers))
    assertEquals(3, dragTarget(1, 1000f, centers))
    assertEquals(0, dragTarget(0, 1000f, listOf(40f)))
  }

  @Test
  fun scrollingTheSlotsChangesTheTargetWithoutMovingTheFinger() {
    assertEquals(1, dragTarget(0, 150f, centers))
    assertEquals(2, dragTarget(0, 150f, centers.map { it - 80f }))
  }

  @Test
  fun moveKeepsTheOtherShortcutsInOrderAndDoesNotChangeTheSource() {
    val source = listOf("Esc", "Tab", "Up", "Down")
    assertEquals(listOf("Tab", "Up", "Down", "Esc"), source.moved(0, 3))
    assertEquals(listOf("Down", "Esc", "Tab", "Up"), source.moved(3, 0))
    assertEquals(listOf("Esc", "Tab", "Up", "Down"), source)
    assertEquals(source, source.moved(1, 1))
  }

  @Test
  fun orderPersistsAndDuplicateShortcutsStayDistinctByPosition() {
    val store = MemoryStore()
    val settings = Settings(store)
    val duplicate = Shortcut("Esc", "Escape")
    val tab = Shortcut("Tab", "Tab")
    settings.shortcuts.value = listOf(duplicate, duplicate, tab)
    settings.shortcuts.value = settings.shortcuts.value.moved(1, 2)
    assertEquals(listOf(duplicate, tab, duplicate), Settings(store).shortcuts.value)
  }
}
