package dev.muxmote.ui

import dev.muxmote.data.Host
import dev.muxmote.data.Opened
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
  fun switchingKeepsTheOrder() {
    val sessions = listOf(Opened("pc", "a"), Opened("pc", "b"), Opened("pc", "c"))
    assertEquals(sessions, tabOrder(Opened("pc", "c"), sessions))
  }
}
