package ee.schimke.ha.rc

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rcplayer.protocol.RcAccessibilitySemantics
import ee.schimke.composeai.rcplayer.protocol.RcClickModifier
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcOperation
import ee.schimke.composeai.rcplayer.protocol.RcPaddingModifier
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ProvideCardChrome
import ee.schimke.ha.rc.components.ProvideFlowLayoutSupport
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment

/**
 * A card's tap targets say what they are in the document itself: each click is written with the
 * button role, and a target with nothing inside to name it (an icon-only stepper, a picture, a
 * picture element) carries its own description. The creation API's `clickable` writes neither
 * unless asked, so an unnamed target reaches a screen reader as an unlabelled element.
 */
val CardTapTargetSemanticsTest by testSuite {
  robolectricTestSuite<CardTapTargetSemanticsTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h900dp-mdpi"
      },
  )
  robolectricTestSuite<CardTapTargetSemanticsTestContent2>(
    "API 35, 420dpi",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h900dp-420dpi"
      },
  )
}

internal class CardTapTargetSemanticsTestContent :
  RobolectricTestSuiteContent({
    testFixture { TapTargets() } asContextForEach
      {
        test("every tap target is written as a button") {
          val cards =
            listOf(
              lightCard,
              pictureElements,
              """{"type":"tile","entity":"sensor.living_room"}""",
              """{"type":"entities","title":"Living Room",
            "entities":["light.living_room_lamp","sensor.living_room"]}""",
              """{"type":"button","entity":"light.living_room_lamp"}""",
              """{"type":"picture-entity","entity":"camera.printer"}""",
            )
          for (json in cards) {
            val targets = targets(card(json)).map { it.first }
            assertTrue(targets.isNotEmpty(), "a tap target in $json")
            assertTrue(targets.all { it.isButton }, "every click has the button role in $json")
          }
        }

        // The knob alone shows on or off; a sensor's row draws its state as text already.
        test("a row with a switch says its state") {
          val rows =
            targets(
              card(
                """{"type":"entities","entities":["light.living_room_lamp","sensor.living_room"]}""",
              ),
            )
          assertEquals(listOf(true, false), rows.map { it.first.saysState })
        }

        test("a toggling tile has a named target for its icon") {
          val lamp = """"type":"tile","entity":"light.living_room_lamp""""
          assertEquals(listOf(null, "Toggle Lamp"), labels(card("{$lamp}")))
          // A tile that only opens details, or has its own tap, is one target.
          assertEquals(
            listOf<String?>(null),
            labels(card("""{"type":"tile","entity":"sensor.living_room"}""")),
          )
          assertEquals(
            listOf<String?>(null),
            labels(card("""{$lamp,"tap_action":{"action":"toggle"}}""")),
          )
          assertEquals(
            listOf<String?>(null),
            labels(card("""{$lamp,"icon_tap_action":{"action":"more-info"}}""")),
          )
        }

        test("light card steppers are named") {
          val labels = labels(card(lightCard))
          assertTrue("Decrease" in labels && "Increase" in labels, "stepper targets, of $labels")
        }

        test("a picture with its name hidden is named on its target") {
          val hidden =
            labels(
              card(
                """{"type":"picture-entity","entity":"camera.printer",
            "show_name":false,"show_state":false}""",
              ),
            )
          assertEquals(listOf<String?>("P2S camera"), hidden)
          // Its name strip says it otherwise, and the target doesn't say it again.
          val shown = labels(card("""{"type":"picture-entity","entity":"camera.printer"}"""))
          assertEquals(listOf<String?>(null), shown)
        }

        test("picture element targets are named and do not include their position") {
          val targets = targets(card(pictureElements))
          assertEquals(listOf("element", "element", null), targets.map { it.first.label })
          // An icon's position is the padding of a box around it. On the target itself, the tap
          // reached from the card's corner to the icon.
          val icons = targets.take(2)
          assertTrue(
            icons.all { (_, modifiers) -> modifiers.none { it is RcPaddingModifier } },
            "a state icon's tap target has no padding of its own",
          )
        }

        test("picture element icons are full touch targets") {
          val card = card(pictureElements)
          val theme = haThemeFor(ThemeStyle.TerrazzoHome, false)
          compose.setContent {
            Box(Modifier.width(381.dp)) {
              CachedCardPreview(
                cacheKey = "tap-target-semantics",
                profile = androidXExperimentalWrap,
                card = card,
                snapshot = snapshot,
              ) {
                ProvideCardRegistry(registry) {
                  ProvideHaTheme(theme) {
                    RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
                  }
                }
              }
            }
          }
          compose.waitForIdle()
          val root = compose.onRoot().fetchSemanticsNode()
          val density = root.layoutInfo.density.density
          val icons =
            generateSequence(listOf(root)) { level ->
                level.flatMap(SemanticsNode::children).ifEmpty { null }
              }
              .flatten()
              .filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
              .filter {
                it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("element")
              }
              .map { it.size.width / density to it.size.height / density }
              .toList()
          assertEquals(2, icons.size, "named state-icon targets")
          assertTrue(icons.all { (w, h) -> w >= 47.5f && h >= 47.5f }, "48dp targets, of $icons")
        }

        // An element's place is a share of the card, so a Wear slot narrower than a dashboard has
        // them all: `WearPictureElementsLarge`'s card, in the content area of each host's Large
        // container (`WearWidgetHost`).
        test("wear targets stay on the pixel card") {
          assertTargetsOnCard(wearPictureElements, 200, 108)
        }

        test("wear targets stay on the galaxy card") {
          assertTargetsOnCard(wearPictureElements, 160, 136)
        }

        /**
         * An icon whose target would reach past the card's edge keeps the part of it on the card.
         */
        test("a target at the cards edge is cut to the card") {
          val nearEdge =
            """{"type":"picture-elements","image":"/local/floorplan.png","elements":[
        {"type":"state-icon","entity":"light.kitchen","style":{"left":"88%","top":"40%"}}]}"""
          val targets = assertTargetsOnCard(nearEdge, 200, 108)
          assertTrue(targets.single().width < 47.5f, "cut at the edge, of $targets")
        }
      }
  })

internal class CardTapTargetSemanticsTestContent2 :
  RobolectricTestSuiteContent({
    testFixture { TapTargets() } asContextForEach
      {
        test("wear targets stay on the card at a fractional density") {
          assertTargetsOnCard(wearPictureElements, 200, 108)
        }
      }
  })

/** One tap target as the document writes it. */
private class Target(val semantics: List<RcAccessibilitySemantics>, val label: String?) {
  val isButton
    get() = semantics.any { it.role == RcAccessibilitySemantics.ROLE_BUTTON }

  val saysState
    get() = semantics.any { it.textId != 0 }
}

private fun state(id: String, state: String, vararg attrs: Pair<String, JsonElement>) =
  EntityState(id, state, JsonObject(attrs.toMap()))

private fun name(name: String) = "friendly_name" to JsonPrimitive(name)

private val snapshot by lazy {
  HaSnapshot(
    states =
      listOf(
          state(
            "light.kitchen",
            "on",
            name("Kitchen"),
            "brightness" to JsonPrimitive(153),
            "supported_color_modes" to JsonArray(listOf(JsonPrimitive("brightness"))),
          ),
          state("light.living_room_lamp", "on", name("Lamp")),
          state("cover.living_room_blinds", "open", name("Blinds")),
          state("camera.printer", "idle", name("P2S camera")),
          state(
            "sensor.living_room",
            "21.4",
            name("Living Room"),
            "unit_of_measurement" to JsonPrimitive("°C"),
          ),
        )
        .associateBy { it.entityId },
  )
}

private fun card(json: String): CardConfig {
  val raw = Json.parseToJsonElement(json).jsonObject
  return CardConfig((raw["type"] as JsonPrimitive).content, raw)
}

/** A component's modifiers: what follows [from] up to where its content starts. */
private fun List<RcOperation>.modifiersFrom(from: Int): List<RcOperation> =
  drop(from).takeWhile { it !is RcLayoutContent }

private val lightCard = """{"type":"light","entity":"light.kitchen"}"""

private val pictureElements =
  """{"type":"picture-elements","image":"/local/floorplan.png",
      "elements":[
        {"type":"state-icon","entity":"light.living_room_lamp","style":{"left":"22%","top":"30%"}},
        {"type":"state-icon","entity":"cover.living_room_blinds","style":{"left":"68%","top":"22%"}},
        {"type":"service-button","title":"All off",
         "tap_action":{"action":"call-service","service":"light.turn_off",
                       "target":{"entity_id":"light.living_room_lamp"}}}
      ]}"""

private val wearPictureElements =
  """{"type":"picture-elements","image":"/local/floorplan.png","elements":[
      {"type":"state-icon","entity":"light.kitchen","style":{"left":"25%","top":"40%"}},
      {"type":"state-icon","entity":"lock.front_door","style":{"left":"60%","top":"30%"}},
      {"type":"state-icon","entity":"switch.coffee_maker","style":{"left":"75%","top":"70%"}}]}"""

/** What each test starts with, on either screen. */
private class TapTargets : JUnit4RulesContext() {
  val compose = rule(createComposeRule())

  val registry = defaultRegistry()

  /** The components of [card]'s captured document that carry a click, in document order. */
  fun targets(card: CardConfig): List<Pair<Target, List<RcOperation>>> {
    val bytes = runBlocking {
      captureCardDocument(
          context = RuntimeEnvironment.getApplication(),
          widthPx = 381,
          heightPx = 320,
          registry = registry,
          card = card,
          snapshot = snapshot,
          forceRefresh = true,
        )
        .bytes
    }
    val operations = RcDocumentCodec.decode(bytes, RcWireLimits()).operations
    val text = operations.filterIsInstance<RcTextData>().associate { it.id to it.text }
    return operations.indices
      .filter { operations[it] is RcClickModifier }
      .map { click ->
        // Back to the layout op that opens the component the click belongs to.
        val start =
          (click downTo 0).first { operations[it]::class.simpleName.orEmpty().endsWith("Layout") }
        val modifiers = operations.modifiersFrom(start)
        val semantics = modifiers.filterIsInstance<RcAccessibilitySemantics>()
        val label = semantics.firstNotNullOfOrNull { s ->
          s.contentDescriptionId.takeUnless { it == 0 }?.let(text::get)
        }
        Target(semantics, label) to modifiers
      }
  }

  fun labels(card: CardConfig): List<String?> = targets(card).map { it.first.label }

  /**
   * Plays [json] as a Wear slot draws it, in a container whose content area is [widthDp] ×
   * [heightDp], and checks its tap targets: one for each tappable element whose place is on the
   * card, none of them empty or reaching outside the container. Returns them, in dp.
   */
  fun assertTargetsOnCard(json: String, widthDp: Int, heightDp: Int): List<Rect> {
    val card = card(json)
    val theme = haThemeFor(ThemeStyle.TerrazzoHome, true)
    val padding = 8
    compose.setContent {
      Box(
        Modifier.size((widthDp + 2 * padding).dp, (heightDp + 2 * padding).dp).testTag("card"),
      ) {
        CachedCardPreview(
          cacheKey = "wear-targets-$widthDp-$heightDp-${json.hashCode()}",
          profile = wearWidgets,
          card = card,
          snapshot = snapshot,
        ) {
          ProvideCardRegistry(registry) {
            ProvideHaTheme(theme) {
              ProvideCardSizeMode(CardSizeMode.Fixed) {
                ProvideCardChrome(enabled = false) {
                  ProvideFixedCanvasAxis(BreakpointAxis.Height) {
                    ProvideFlowLayoutSupport(enabled = false, compactEntities = true) {
                      RemoteBox(
                        modifier = RemoteModifier.fillMaxSize().padding(padding.rdp, padding.rdp),
                      ) {
                        RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
                      }
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
    compose.waitForIdle()
    val container = compose.onNodeWithTag("card").fetchSemanticsNode()
    val density = container.layoutInfo.density.density
    // Where the node is laid out, not `boundsInRoot`, which is already cut to what shows.
    fun SemanticsNode.laidOut() =
      Rect(positionInRoot / density, Size(size.width / density, size.height / density))
    val bounds = container.laidOut()
    val targets =
      generateSequence(listOf(container)) { level ->
          level.flatMap(SemanticsNode::children).ifEmpty { null }
        }
        .flatten()
        .filter { it.config.getOrNull(SemanticsActions.OnClick) != null }
        .map { it.laidOut() }
        .toList()
    assertEquals(
      (card.raw["elements"] as JsonArray).size,
      targets.size,
      "a target for each tappable element: $targets",
    )
    for (target in targets) {
      assertTrue(target.width > 0f && target.height > 0f, "a target with room, of $targets")
      assertTrue(
        target.left >= bounds.left - 0.5f &&
          target.top >= bounds.top - 0.5f &&
          target.right <= bounds.right + 0.5f &&
          target.bottom <= bounds.bottom + 0.5f,
        "$target inside the container $bounds",
      )
    }
    return targets
  }
}
