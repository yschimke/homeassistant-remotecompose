package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.CardDesignScope
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

val CardDesignOverrideStoreTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    testFixture {
      object {
        val dir: File = createTempDirectory("overrides").toFile()

        val file = File(dir, "overrides.json")

        fun cleanUp() = dir.deleteRecursively().let {}
      }
    }
      .closeWith { cleanUp() }
      .asContextForEach {
        test("a chosen design is kept across restarts") {
          val chosen = CardDesignOverride(cardStyle = "lcd", designId = "user:boiler-dial")
          CardDesignOverrideStore(file).set(CardDesignScope.Card, card, chosen)
          assertEquals(chosen, CardDesignOverrideStore(file).overrides.value.forCard(card))
        }

        test("a background skin install preserves the latest style and variant") {
          val store = CardDesignOverrideStore(file)
          store.set(
            CardDesignScope.Card,
            card,
            CardDesignOverride(cardStyle = "lcd", variant = "compact"),
          )
          store.setDesign(cardFingerprint(card), "user:installed")
          assertEquals(
            CardDesignOverride(cardStyle = "lcd", variant = "compact", designId = "user:installed"),
            CardDesignOverrideStore(file).overrides.value.forCard(card),
          )
        }

        test("a file from before design ids still loads") {
          file.writeText("""{"byCard":{"${cardFingerprint(card)}":{"cardStyle":"lcd"}}}""")
          assertEquals(
            CardDesignOverride(cardStyle = "lcd"),
            CardDesignOverrideStore(file).overrides.value.forCard(card),
          )
        }

        test("shared selection overrides the design without persisting another users choice") {
          val store = CardDesignOverrideStore(file)
          val owner = Any()
          store.set(
            CardDesignScope.Card,
            card,
            CardDesignOverride(cardStyle = "lcd", designId = "user:local"),
          )
          store.beginShared(owner)
          store.setShared(owner, mapOf(cardFingerprint(card) to "user:shared"))
          assertEquals(
            CardDesignOverride(cardStyle = "lcd", designId = "user:shared"),
            store.overrides.value.forCard(card),
          )
          store.setDesign(cardFingerprint(card), "user:new-local")
          assertEquals("user:shared", store.overrides.value.forCard(card)?.designId)
          store.setPublishedShared(owner, cardFingerprint(card), "user:published")
          assertEquals("user:published", store.overrides.value.forCard(card)?.designId)
          assertEquals(
            "user:new-local",
            CardDesignOverrideStore(file).overrides.value.forCard(card)?.designId,
          )
          store.endShared(owner)
          assertEquals("user:new-local", store.overrides.value.forCard(card)?.designId)
        }

        test("an old session cannot overwrite or clear the new users choices") {
          val store = CardDesignOverrideStore(file)
          val old = Any()
          val current = Any()
          store.beginShared(old)
          store.beginShared(current)
          store.setShared(current, mapOf(cardFingerprint(card) to "user:new"))
          store.setShared(old, mapOf(cardFingerprint(card) to "user:old"))
          store.setPublishedShared(old, cardFingerprint(card), "user:old-published")
          store.endShared(old)
          assertEquals("user:new", store.overrides.value.forCard(card)?.designId)
        }
      }
  }

private val card =
  CardConfig(
    type = "tile",
    raw =
      buildJsonObject {
        put("type", JsonPrimitive("tile"))
        put("entity", JsonPrimitive("sensor.flow_temperature"))
      },
  )
