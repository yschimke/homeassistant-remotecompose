@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.v2.runComposeUiTest
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.client.cache.OfflineCacheStorage
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.AdaptedColor
import ee.schimke.ha.design.adapter.AdaptedEntity
import ee.schimke.ha.design.adapter.AdaptedPoint
import ee.schimke.ha.design.adapter.AdaptedShape
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.designs.AdaptedCardDesigner
import ee.schimke.ha.model.CardConfig
import java.nio.file.Files
import java.util.Base64
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** A custom card no converter draws, in the whole app against a fake Home Assistant. */
val CustomCardTest by testSuite {
  test("only a custom card without a converter is one a home may draw") {
    assertTrue(isUnknownCustomCard(card, sharedConverters))
    for (known in listOf("tile", "custom:ha-bambulab-print_status-card", "no-such-card")) {
      assertFalse(isUnknownCustomCard(CardConfig(known), sharedConverters), known)
    }
  }

  test("a design is previewed before it is used") {
    val store = OfflineCacheStorage(Files.createTempDirectory("custom-card").toFile())
    val chosen = """{"cards":{"${cardFingerprint(card)}":"custom-card:test"}}"""
    val answers = answers(selections = "{}").toMutableMap()
    FakeHomeAssistant(answers).use { home ->
      runComposeUiTest {
        open(home, store)
        awaitText("Terrazzo can draw this card")
        assertFalse(shows("Hall"), "nothing is drawn before it is approved")

        onNode(hasText("Preview")).performClick()
        awaitText("Not drawn: cameras (2).")
        awaitText("Hall")
        assertFalse("terrazzo/design_selections/set" in home.sent)
        // The choice is read back as saved.
        answers["terrazzo/design_selections/get"] = chosen

        onNode(hasText("Use this design") and hasClickAction()).performClick()
        waitUntil(timeoutMillis = 10_000) { !shows("Terrazzo can draw this card") }
        awaitText("Hall")
        assertContains(home.sent, "terrazzo/design_selections/set")
      }
      assertEquals(
        "custom-card:test",
        store.customCards(home.baseUrl).get(cardFingerprint(card) + "-light")?.id,
      )
    }
  }

  test("a design turned down leaves the card as it was") {
    FakeHomeAssistant(answers(selections = "{}")).use { home ->
      runComposeUiTest {
        open(home)
        awaitText("Terrazzo can draw this card")
        onNode(hasText("Preview")).performClick()
        awaitText("Hall")
        onNode(hasText("Not now")).performClick()
        waitUntil(timeoutMillis = 10_000) { !shows("Hall") }
        awaitText("Terrazzo can draw this card")
        assertFalse("terrazzo/design_selections/set" in home.sent)
      }
    }
  }

  test("a choice Home Assistant refuses is said, and changes nothing") {
    val answers = answers(selections = "{}") - "terrazzo/design_selections/set"
    FakeHomeAssistant(answers, mapOf("terrazzo/design_selections/set" to "failed")).use { home ->
      runComposeUiTest {
        open(home)
        awaitText("Terrazzo can draw this card")
        onNode(hasText("Preview")).performClick()
        awaitText("Hall")
        onNode(hasText("Use this design") and hasClickAction()).performClick()
        awaitText("Home Assistant couldn't save your choice. Check the connection and try again.")
      }
    }
  }

  test("an approved design is drawn with no question") {
    val chosen = """{"${cardFingerprint(card)}":"custom-card:test"}"""
    FakeHomeAssistant(answers(selections = chosen)).use { home ->
      runComposeUiTest {
        open(home)
        awaitText("Hall")
        assertFalse(shows("Terrazzo can draw this card"))
      }
    }
  }

  test("the home's AI is asked for a design only after saying what that means") {
    val build = "terrazzo/custom_cards/build"
    val answers = answers(selections = "{}").toMutableMap()
    val design = answers.getValue(build)
    answers[build] = """{"available":false,"can_write":true}"""
    answers["terrazzo/custom_cards/writing"] = """{"state":"idle"}"""
    answers["terrazzo/custom_cards/write"] = """{"state":"writing","step":"Drawing it"}"""
    FakeHomeAssistant(answers).use { home ->
      runComposeUiTest {
        open(home)
        awaitText("Terrazzo can't draw this card yet")
        onNode(hasText("Ask your AI")).performClick()
        awaitText("uses your AI provider's credit")
        assertFalse("terrazzo/custom_cards/write" in home.sent)

        answers["terrazzo/custom_cards/writing"] = """{"state":"failed","error":"Out of credit."}"""
        onNode(hasText("Ask your AI") and hasClickAction() and hasAnyAncestor(isDialog()))
          .performClick()
        awaitText("Out of credit.")
        assertContains(home.sent, "terrazzo/custom_cards/write")

        answers["terrazzo/custom_cards/writing"] = """{"state":"writing","step":"Drawing it"}"""
        onNode(hasText("Try again")).performClick()
        onNode(hasText("Ask your AI") and hasClickAction()).performClick()
        awaitText("Working out how to draw this card. Drawing it")

        answers["terrazzo/custom_cards/writing"] = """{"state":"done"}"""
        answers[build] = design.replaceFirst("{", """{"can_write":true,""")
        awaitText("Terrazzo can draw this card")
        onNode(hasText("Preview")).performClick()
        awaitText("check it against the real card")
        awaitText("Draw it again")
      }
    }
  }

  test("a home without the add-on is never asked for a design") {
    val none = answers(selections = "{}", capabilities = """{"design_selections":1}""")
    FakeHomeAssistant(none).use { home ->
      runComposeUiTest {
        open(home)
        waitUntil(timeoutMillis = 10_000) { home.sent.count { it == "terrazzo/info" } >= 2 }
        waitForIdle()
        assertFalse("terrazzo/custom_cards/build" in home.sent)
        assertFalse(shows("Terrazzo can draw this card"))
      }
    }
  }
}

private fun ComposeUiTest.open(home: FakeHomeAssistant, store: OfflineCacheStorage? = null) {
  setContent {
    TerrazzoMultiplatformApp(
      hostedConfig = HaConfig(home.baseUrl, ""),
      hostedAccessToken = { "token" },
      offlineCache = store,
    )
  }
}

private fun ComposeUiTest.shows(text: String) =
  onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

private fun ComposeUiTest.awaitText(text: String) =
  waitUntil("shows \"$text\"", timeoutMillis = 10_000) { shows(text) }

private val card =
  CardConfig(
    "custom:plan-card",
    buildJsonObject {
      put("type", "custom:plan-card")
      put("floor", "ground")
    },
  )

private val adapted =
  AdaptedCard(
    cardType = card.type,
    title = null,
    height = 500f,
    entities = listOf(AdaptedEntity("light.hall", toggles = true)),
    shapes =
      listOf(
        AdaptedShape.Label(
          at = AdaptedPoint(500f, 100f),
          maxWidth = 400f,
          text = "Hall",
          values = emptyList(),
          color = AdaptedColor.Theme(AdaptedColor.Role.Text),
        ),
        AdaptedShape.Marker(
          at = AdaptedPoint(500f, 300f),
          icon = "mdi:lightbulb",
          name = "Hall light",
          slot = 0,
          showsState = false,
          on = AdaptedColor.Theme(AdaptedColor.Role.Active),
          off = AdaptedColor.Theme(AdaptedColor.Role.Muted),
        ),
      ),
  )

private val document: ByteArray by lazy { AdaptedCardDesigner.build(adapted) }

private fun answers(
  selections: String,
  capabilities: String =
    """{"design_selections":1,"design_server":{"available":true},"custom_cards":1}""",
): Map<String, String> =
  mapOf(
    "terrazzo/info" to
      """{"protocol":1,"min_client":1,"version":"1.0.0","capabilities":$capabilities}""",
    "terrazzo/design_server" to """{"available":true}""",
    "terrazzo/design_selections/get" to """{"cards":$selections}""",
    "terrazzo/design_selections/set" to "{}",
    "lovelace/config" to """{"title":"Home","views":[{"title":"Plan","cards":[${card.raw}]}]}""",
    "get_states" to
      """[{"entity_id":"light.hall","state":"on","attributes":{"friendly_name":"Hall light"}}]""",
    "terrazzo/custom_cards/build" to
      buildJsonObject {
        put("available", true)
        put("design_id", "custom-card:test")
        put("sha256", Sha256.hex(document))
        put("playback", adapted.playbackCard().raw)
        put("left_out", buildJsonObject { put("cameras", 2) })
        put("design", Base64.getEncoder().encodeToString(document))
      }
        .toString(),
  )
