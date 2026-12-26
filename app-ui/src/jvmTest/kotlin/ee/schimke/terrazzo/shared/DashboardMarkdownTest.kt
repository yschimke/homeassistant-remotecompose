package ee.schimke.terrazzo.shared

import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.Markdown
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

val DashboardMarkdownTest by testSuite {
  test("a link shows its text and opens its url") {
    val line = "See [the docs](https://example.com/docs \"Docs\") for more"
    assertEquals("See the docs for more", shown(line).text)
    assertEquals(listOf("https://example.com/docs"), links(line))
  }

  test("a badge link shows its alt text") {
    val line =
      "[![Last commit](https://img.shields.io/github/last-commit/o/r)](https://github.com/o/r) " +
        "![build](https://example.com/badge.svg)"
    assertEquals("Last commit build", shown(line).text)
    assertEquals(listOf("https://github.com/o/r"), links(line))
  }

  test("a home assistant path is text") {
    val line = "[Open P2s detail →](/dashboard-bambu/p2s)"
    assertEquals("Open P2s detail →", shown(line).text)
    assertEquals(emptyList(), links(line))
  }

  test("bold still works around links") {
    val text = shown("**Hub:** [up](https://x.example)")
    assertEquals("Hub: up", text.text)
    assertTrue(text.spanStyles.isNotEmpty())
  }

  test("emphasis and icons are drawn, not their source") {
    val text = shown("<ha-icon icon=\"mdi:home\"></ha-icon> *quiet* and `code`")
    assertFalse("ha-icon" in text.text || "*" in text.text || "`" in text.text, text.text)
    assertTrue(text.spanStyles.any { it.item.fontStyle == FontStyle.Italic })
    assertTrue(text.spanStyles.any { it.item.fontFamily == FontFamily.Monospace })
  }

  test("a missing entity is noticed only once states arrive") {
    val card =
      Json.decodeFromString<CardConfig>("""{"type":"tile","entity":"device_tracker.gone"}""")
    assertFalse(namesMissingEntity(card, HaSnapshot()))
    val loaded = HaSnapshot(states = mapOf("sun.sun" to EntityState("sun.sun", "above_horizon")))
    assertTrue(namesMissingEntity(card, loaded))
    val present =
      HaSnapshot(
        states = mapOf("device_tracker.gone" to EntityState("device_tracker.gone", "home")),
      )
    assertFalse(namesMissingEntity(card, present))
  }
}

private fun links(line: String) =
  shown(line).getLinkAnnotations(0, line.length).map { (it.item as LinkAnnotation.Url).url }

private fun shown(line: String) = markdownText(Markdown.parse(line).single())
