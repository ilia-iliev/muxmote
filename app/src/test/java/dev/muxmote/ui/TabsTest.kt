package dev.muxmote.ui

import dev.muxmote.data.Host
import dev.muxmote.data.Opened
import dev.muxmote.data.MemoryStore
import dev.muxmote.data.Settings
import org.junit.Assert.assertEquals
import org.junit.Test

class TabsTest {
  private val hosts = listOf(Host("pc", "100.64.0.86", "me", "pc"), Host("mac", "100.64.0.100", "me", "mac"))

  @Test
  fun onlyClashingNamesGetTheHostTag() {
    val tabs = listOf(Opened("pc", "muxmote"), Opened("mac", "muxmote"), Opened("mac", "rsna_knee"))
    assertEquals(listOf("muxmot(86)", "muxmot(100)", "rsna_k"), tabLabels(tabs, hosts))
  }

  @Test
  fun longNamesKeepTrailingDigitsWithinSixCharacters() {
    val names = listOf("gemma_4_737", "gemma28888b", "rsna_knee_1", "rsnaa_knee_1", "gemma4_developer_1")
    val tabs = names.map { Opened("pc", it) }
    assertEquals(listOf("gem737", "gemma2", "rsna_1", "rsnaa1", "gemma1"), tabLabels(tabs, hosts))
  }

  @Test
  fun shortNamesStayUnchanged() {
    val names = listOf("short", "", "ab123", "123456")
    assertEquals(names, tabLabels(names.map { Opened("pc", it) }, hosts))
  }

  @Test
  fun trailingDigitsCanUseTheWholeBudget() {
    val tabs = listOf(Opened("pc", "agent123456"))
    assertEquals(listOf("123456"), tabLabels(tabs, hosts))
  }

  @Test
  fun savedOrderSurvivesRefreshAndAppRestart() {
    val store = MemoryStore()
    val settings = Settings(store)
    val sessions = listOf(Opened("pc", "a"), Opened("mac", "a"), Opened("pc", "c"))
    settings.tabOrder.value = sessions.moved(2, 0)
    val saved = Settings(store).tabOrder.value
    assertEquals(listOf(sessions[2], sessions[0], sessions[1]), tabOrder(sessions[1], sessions, saved))
  }

  @Test
  fun missingTabsAreIgnoredAndNewTabsAreAppended() {
    val a = Opened("pc", "a")
    val b = Opened("pc", "b")
    val c = Opened("pc", "c")
    val ended = Opened("pc", "ended")
    assertEquals(listOf(b, a, c), tabOrder(null, listOf(a, b, c), listOf(b, ended, a, b)))
  }

  @Test
  fun savedCurrentTabKeepsItsSlotWhileItsHostLoads() {
    val a = Opened("pc", "a")
    val b = Opened("mac", "b")
    assertEquals(listOf(b, a), tabOrder(b, listOf(a), listOf(b, a)))
  }

  @Test
  fun switchingKeepsTheOrder() {
    val sessions = listOf(Opened("pc", "a"), Opened("pc", "b"), Opened("pc", "c"))
    assertEquals(sessions, tabOrder(Opened("pc", "c"), sessions))
  }
}
