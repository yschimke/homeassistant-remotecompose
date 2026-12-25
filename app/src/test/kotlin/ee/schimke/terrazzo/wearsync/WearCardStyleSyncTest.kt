package ee.schimke.terrazzo.wearsync

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.CardDesignOverrides
import ee.schimke.ha.design.CardDesignScope
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.pin.MobilePinnedCard
import ee.schimke.terrazzo.core.pin.MobilePinnedSection
import ee.schimke.terrazzo.core.pin.PinnedCardData
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import kotlin.test.assertEquals
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val WearCardStyleSyncTest by testSuite {
  test("explicit card style wins over type and clearing restores inheritance") {
    val type =
      CardDesignOverrides()
        .with(CardDesignScope.CardType, card, CardDesignOverride(cardStyle = "braun"))
    val own = type.with(CardDesignScope.Card, card, CardDesignOverride(cardStyle = "lcd"))
    assertEquals("lcd", style(own))
    assertEquals("braun", style(own.with(CardDesignScope.Card, card, null)))
    assertEquals("", style(CardDesignOverrides()))
  }

  test("variant only override still inherits the types style") {
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.CardType, card, CardDesignOverride(cardStyle = "console"))
        .with(CardDesignScope.Card, card, CardDesignOverride(variant = "compact"))
    assertEquals("console", style(overrides))
    assertEquals(
      "",
      style(
        CardDesignOverrides()
          .with(CardDesignScope.Card, card, CardDesignOverride(variant = "compact")),
      ),
    )
  }

  test("malformed pinned config keeps the watch default") {
    val broken = pin.copy(card = pin.card.copy(rawJson = "invalid"))
    assertEquals(
      "",
      listOf(broken).toWearPinnedCards(CardDesignOverrides()).cards.single().card.cardStyleOverride,
    )
  }

  test("style override is an additive wire field") {
    val summary = CardSummary(type = "sensor", rawJson = raw, cardStyleOverride = "lcd")
    assertEquals(summary, decodeProto<CardSummary>(encodeProto(summary)))
    assertEquals("sensor", decodeProto<OldCardSummary>(encodeProto(summary))?.type)
    assertEquals(
      "",
      decodeProto<CardSummary>(encodeProto(OldCardSummary(type = "sensor")))?.cardStyleOverride,
    )
  }

  test("sections and dashboards carry and clear the same override as pins") {
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.CardType, card, CardDesignOverride(cardStyle = "lcd"))
    val section =
      MobilePinnedSection("section", "demo", "home", "view", 0, "Room", listOf(pin.card))
    val synced = listOf(section).toWearPinnedSections(overrides, updatedAtMs = 1)
    assertEquals("lcd", synced.sections.single().cards.single().cardStyleOverride)
    assertEquals(
      synced,
      decodeProto<ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet>(encodeProto(synced)),
    )
    val dashboardCard = CardSummary(type = "sensor", rawJson = raw).withStyleOverride(overrides)
    assertEquals("lcd", dashboardCard.cardStyleOverride)
    assertEquals("", dashboardCard.withStyleOverride(CardDesignOverrides()).cardStyleOverride)
    assertEquals(
      "",
      listOf(section)
        .toWearPinnedSections(CardDesignOverrides())
        .sections
        .single()
        .cards
        .single()
        .cardStyleOverride,
    )
  }
}

@Serializable
private data class OldCardSummary(
  val type: String = "",
  val title: String = "",
  val primaryEntityId: String = "",
  val rawJson: String = "",
)

private val raw = """{"type":"sensor","entity":"sensor.temperature"}"""

private val card = Json.decodeFromString(CardConfig.serializer(), raw)

private val pin =
  MobilePinnedCard(
    key = "temperature",
    baseUrl = "demo",
    dashboardUrlPath = "home",
    card = PinnedCardData(type = "sensor", rawJson = raw),
  )

private fun style(overrides: CardDesignOverrides) =
  listOf(pin).toWearPinnedCards(overrides, updatedAtMs = 1).cards.single().card.cardStyleOverride
