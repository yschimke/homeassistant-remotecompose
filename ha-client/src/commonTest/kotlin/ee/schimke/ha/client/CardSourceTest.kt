package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardBytes
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardGenerator
import ee.schimke.ha.model.CardKey
import ee.schimke.ha.model.CardRender
import ee.schimke.ha.model.CardSize
import ee.schimke.ha.model.CardSource
import ee.schimke.ha.model.ClientProfile
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.serialization.json.JsonObject

/**
 * The chain has only a handful of behaviours but each one is the load- bearing assumption for
 * "generator choice is invisible to the user".
 *
 * - first-supports-and-produces wins;
 * - first-supports-but-returns-null falls through;
 * - !supports() skips without I/O;
 * - all-null → Unsupported (never throw).
 *
 * Priority is honoured by sorting at construction time, not at every render — a fake with a low
 * number must execute before one with a high number regardless of insertion order.
 */
val CardSourceTest by testSuite {
  test("render picks lowest priority that produces") {
    val firstBytes = CardBytes(byteArrayOf(1), 320, 160)
    val secondBytes = CardBytes(byteArrayOf(2), 320, 160)
    val source =
      CardSource(
        listOf(
          fake("second", priority = 100, result = secondBytes),
          fake("first", priority = 0, result = firstBytes),
        ),
      )
    val result = source.render(key, card, snapshot, size, ClientProfile.Phone)
    assertIs<CardRender.Bytes>(result)
    assertEquals("first", result.generator)
    assertEquals(firstBytes, result.card)
  }

  test("render falls through when higher priority returns null") {
    val secondBytes = CardBytes(byteArrayOf(2), 320, 160)
    val source =
      CardSource(
        listOf(
          fake("addon", priority = 0, result = null),
          fake("local", priority = 100, result = secondBytes),
        ),
      )
    val result = source.render(key, card, snapshot, size, ClientProfile.Phone)
    assertIs<CardRender.Bytes>(result)
    assertEquals("local", result.generator)
  }

  test("render skips generators that dont support") {
    val callRecord = mutableListOf<String>()
    val notSupporting =
      object : CardGenerator {
        override val name: String = "no-support"
        override val priority: Int = 0

        override fun supports(card: CardConfig, profile: ClientProfile): Boolean = false

        override suspend fun generate(
          key: CardKey,
          card: CardConfig,
          snapshot: HaSnapshot,
          size: CardSize,
          profile: ClientProfile,
        ): CardBytes? {
          callRecord += "no-support"
          return null
        }
      }
    val supporting =
      fake("local", priority = 100, result = CardBytes(byteArrayOf(7), 1, 1)) {
        callRecord += "local"
      }
    val source = CardSource(listOf(notSupporting, supporting))
    val result = source.render(key, card, snapshot, size, ClientProfile.Phone)
    assertIs<CardRender.Bytes>(result)
    assertEquals(listOf("local"), callRecord)
  }

  test("render returns unsupported when no generator produces") {
    val source =
      CardSource(
        listOf(
          fake("addon", priority = 0, result = null),
          fake("local", priority = 100, result = null),
        ),
      )
    val result = source.render(key, card, snapshot, size, ClientProfile.Phone)
    assertIs<CardRender.Unsupported>(result)
    assertEquals("tile", result.cardType)
  }

  test("render returns unsupported when chain empty") {
    val source = CardSource(emptyList())
    val result = source.render(key, card, snapshot, size, ClientProfile.Phone)
    assertIs<CardRender.Unsupported>(result)
  }

  test("generators are sorted by priority at construction") {
    val source =
      CardSource(
        listOf(
          fake("c", priority = 100, result = null),
          fake("a", priority = 0, result = null),
          fake("b", priority = 50, result = null),
        ),
      )
    assertEquals(listOf("a", "b", "c"), source.generators.map { it.name })
  }
}

private val key =
  CardKey(dashboardUrlPath = "lovelace", viewPath = "home", cardIndex = 0, type = "tile")

private val card = CardConfig(type = "tile", raw = JsonObject(emptyMap()))

private val snapshot = HaSnapshot()

private val size = CardSize(widthPx = 320, heightPx = 160)

private fun fake(
  name: String,
  priority: Int,
  result: CardBytes?,
  onGenerate: () -> Unit = {},
): CardGenerator =
  object : CardGenerator {
    override val name: String = name
    override val priority: Int = priority

    override fun supports(card: CardConfig, profile: ClientProfile): Boolean = true

    override suspend fun generate(
      key: CardKey,
      card: CardConfig,
      snapshot: HaSnapshot,
      size: CardSize,
      profile: ClientProfile,
    ): CardBytes? {
      onGenerate()
      return result
    }
  }
