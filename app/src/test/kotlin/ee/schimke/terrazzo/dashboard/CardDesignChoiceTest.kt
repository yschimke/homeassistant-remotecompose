package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.CardDesignOverrides
import ee.schimke.ha.design.CardDesignScope
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignQuery
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonPrimitive

/** What a design choice downloads from the manifest, and which author it prefers. */
val CardDesignChoiceTest by testSuite {
  test("a home assistants own server replaces the configured one but never turns designs on") {
    val choice =
      CardDesignChoice("https://ha.coo.ee/designs/v1", ThemeStyle.TerrazzoHome, HaUberTheme.Classic)
    val home = choice.withPrivateServer("https://home.example/")
    assertEquals("https://home.example/api/terrazzo/designs/designs/v1", home.serverUrl)
    assertEquals("https://home.example/", home.homeAssistant)
    assertEquals(choice, choice.withPrivateServer(""))
    // Designs switched off stay off.
    val off = choice.copy(serverUrl = "")
    assertEquals(off, off.withPrivateServer("https://home.example"))
  }

  test("classic downloads its palette in both modes") {
    val choice =
      CardDesignChoice("https://designs.test", ThemeStyle.TerrazzoHome, HaUberTheme.Classic)
    assertTrue(choice.wants(entry(DesignKey.bakedTheme("TerrazzoHome", dark = false))))
    assertTrue(choice.wants(entry(DesignKey.bakedTheme("TerrazzoHome", dark = true))))
    assertFalse(choice.wants(entry(DesignKey.bakedTheme("Material3", dark = false))))
    assertFalse(choice.wants(entry(DesignKey.styledTheme("console", dark = true))))
  }

  test("a card style downloads only its own modes") {
    val console =
      CardDesignChoice("https://designs.test", ThemeStyle.Material3, HaUberTheme.Console)
    assertEquals(1, console.queries.size)
    assertTrue(console.wants(entry(DesignKey.styledTheme("console", dark = true))))
    assertFalse(console.wants(entry(DesignKey.bakedTheme("Material3", dark = true))))
  }

  test("an installed card style is kept current too") {
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        cardStyles = setOf("lcd"),
      )
    assertTrue(choice.wants(entry(DesignKey.bakedTheme("Material3", dark = false))))
    assertTrue(choice.wants(entry(DesignKey.styledTheme("lcd", dark = false))))
    assertFalse(choice.wants(entry(DesignKey.styledTheme("console", dark = true))))
    assertEquals(
      listOf(DesignKey.styledTheme("lcd", dark = false), DesignKey.styledTheme("lcd", dark = true)),
      choice.themesOf(HaUberTheme.Lcd),
    )
  }

  test("a variant and author keep the defaults to fall back on") {
    val theme = DesignKey.bakedTheme("Material3", dark = false)
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        variant = "modern",
        author = "github:someone",
      )
    assertTrue(choice.wants(entry(theme, variant = "modern", author = "github:someone")))
    assertTrue(choice.wants(entry(theme)))
    assertFalse(choice.wants(entry(theme, author = "github:other")))
    assertEquals(
      listOf(DesignQuery(author = "github:someone"), DesignQuery(author = "terrazzo")),
      choice.prefer,
    )
    // With no author picked, only the built-in designs.
    val builtIn = choice.copy(author = "")
    assertFalse(builtIn.wants(entry(theme, author = "github:someone")))
    assertEquals(listOf(DesignQuery(author = "terrazzo")), builtIn.prefer)
  }

  test("overrides also download their styles and variants") {
    val card =
      ee.schimke.ha.model.CardConfig(
        type = "tile",
        raw = kotlinx.serialization.json.buildJsonObject { put("type", JsonPrimitive("tile")) },
      )
    val overrides =
      CardDesignOverrides()
        .with(CardDesignScope.Card, card, CardDesignOverride(cardStyle = "console"))
        .with(CardDesignScope.CardType, card, CardDesignOverride(variant = "garage"))
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        overrides = overrides,
      )
    assertTrue(choice.wants(entry(DesignKey.styledTheme("console", dark = true))))
    assertTrue(choice.wants(entry(DesignKey.bakedTheme("Material3", dark = false))))
    assertTrue(choice.wants(entry(DesignKey.bakedTheme("Material3", dark = false), "garage")))
    assertFalse(choice.wants(entry(DesignKey.styledTheme("lcd", dark = false))))
  }

  test("an empty server is off") {
    assertFalse(CardDesignChoice("", ThemeStyle.Material3, HaUberTheme.Classic).enabled)
  }

  test("an installed skin downloads whole in the dashboards themes") {
    val card =
      ee.schimke.ha.model.CardConfig(
        type = "tile",
        raw = kotlinx.serialization.json.buildJsonObject { put("type", JsonPrimitive("tile")) },
      )
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        overrides =
          CardDesignOverrides()
            .with(CardDesignScope.Card, card, CardDesignOverride(designId = "user:printer")),
        skins = setOf("user:printer"),
      )
    val theme = DesignKey.bakedTheme("Material3", dark = false)
    // Any variant or author of the installed skin, though neither is in the choice.
    assertTrue(
      choice.wants(entry(theme, "printer", "github:octocat").copy(designId = "user:printer")),
    )
    assertFalse(choice.wants(entry(theme, "printer", "github:octocat").copy(designId = "user:x")))
    // Only in the themes the dashboard draws.
    assertFalse(
      choice.wants(
        entry(DesignKey.styledTheme("lcd", dark = false), "printer", "github:octocat")
          .copy(designId = "user:printer"),
      ),
    )
    assertEquals(setOf("user:printer"), choice.designIds)
  }

  test("an installed skin comes as Classic draws it too for a card style it may lack") {
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.TerrazzoHome,
        HaUberTheme.Minimalist,
        skins = setOf("user:printer"),
      )
    val classic = entry(DesignKey.bakedTheme("TerrazzoHome", dark = false), author = "github:x")
    val skin = classic.copy(designId = "user:printer")
    assertTrue(choice.wants(skin))
    assertTrue(choice.queriesFor(setOf("user:printer")).any { it.matches(skin) })
    // Only the skin: none of the library's Classic designs, nor another palette's.
    assertFalse(choice.wants(entry(DesignKey.bakedTheme("TerrazzoHome", dark = false))))
    assertFalse(
      choice.wants(
        skin.copy(key = skin.key.copy(theme = DesignKey.bakedTheme("Material3", dark = false))),
      ),
    )
  }

  test("a skin that is not installed is never downloaded though a card chose it") {
    val card =
      ee.schimke.ha.model.CardConfig(
        type = "tile",
        raw = kotlinx.serialization.json.buildJsonObject { put("type", JsonPrimitive("tile")) },
      )
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        overrides =
          CardDesignOverrides()
            .with(CardDesignScope.Card, card, CardDesignOverride(designId = "user:printer")),
      )
    val theme = DesignKey.bakedTheme("Material3", dark = false)
    assertFalse(
      choice.wants(entry(theme, "printer", "github:octocat").copy(designId = "user:printer")),
    )
    assertEquals(emptySet(), choice.designIds)
  }

  test("a library skin is always installed") {
    val card =
      ee.schimke.ha.model.CardConfig(
        type = "tile",
        raw = kotlinx.serialization.json.buildJsonObject { put("type", JsonPrimitive("tile")) },
      )
    val choice =
      CardDesignChoice(
        "https://designs.test",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        overrides =
          CardDesignOverrides()
            .with(CardDesignScope.Card, card, CardDesignOverride(designId = "library:tile")),
      )
    assertEquals(setOf("library:tile"), choice.designIds)
    assertTrue(Skins.isInstalled("library:tile", emptySet()))
    assertFalse(Skins.isInstalled("user:printer", emptySet()))
    assertTrue(Skins.isInstalled("user:printer", setOf("user:printer")))
  }

  test("a chosen design wins over the device and generic designs") {
    val (bytes, used) = serverDesignFor(key, designs, "default", printer, designId = "user:fork")
    assertEquals(forkForPrinter.toList(), bytes?.toList())
    assertEquals("mine", used.variant)
    // Its generic entry for a card on another device.
    assertEquals(
      fork.toList(),
      serverDesignFor(key, designs, "default", null, designId = "user:fork").first?.toList(),
    )
  }

  test("without a choice or with a missing one the order is unchanged") {
    assertEquals(
      forPrinter.toList(),
      serverDesignFor(key, designs, "default", printer).first?.toList(),
    )
    assertEquals(generic.toList(), serverDesignFor(key, designs, "default", null).first?.toList())
    // A chosen design that is gone (revoked, not fetched) or lacks the key falls through.
    assertEquals(
      forPrinter.toList(),
      serverDesignFor(key, designs, "default", printer, designId = "user:gone").first?.toList(),
    )
    val otherKey = key.copy(shape = "domain=switch")
    assertEquals(
      null to otherKey,
      serverDesignFor(otherKey, designs, "default", printer, designId = "user:fork"),
    )
  }
}

private fun entry(theme: String, variant: String = "default", author: String = "terrazzo") =
  DesignEntry(
    key =
      DesignKey(
        cardType = "tile",
        variant = variant,
        surface = DesignSurface.MobileApp,
        rcApiLevel = 8,
        shape = "domain=light",
        theme = theme,
      ),
    sha256 = "00",
    bytes = 1,
    slots = 1,
    author = author,
  )

private fun CardDesignChoice.wants(entry: DesignEntry) = queries.any { it.matches(entry) }

private val key = entry(DesignKey.bakedTheme("Material3", dark = false)).key

private val printer = ee.schimke.ha.design.DeviceInfo(integration = "bambu_lab", model = "X1C")

private val generic = byteArrayOf(1)

private val forPrinter = byteArrayOf(2)

private val fork = byteArrayOf(3)

private val forkForPrinter = byteArrayOf(4)

private val designs =
  CardDesigns(
    byKey = mapOf(key to generic),
    deviceByKey =
      mapOf(
        key to listOf(ee.schimke.ha.design.DeviceMatch(integration = "bambu_lab") to forPrinter),
      ),
    byDesign =
      ee.schimke.ha.client.design.DesignsById(
        mapOf(
          "user:fork" to
            listOf(
              ee.schimke.ha.client.design.DesignedBlob(key.copy(variant = "mine"), null, fork),
              ee.schimke.ha.client.design.DesignedBlob(
                key.copy(variant = "mine"),
                ee.schimke.ha.design.DeviceMatch(model = "X1*"),
                forkForPrinter,
              ),
            ),
        ),
      ),
  )
