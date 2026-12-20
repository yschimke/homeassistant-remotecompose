@file:Suppress("RestrictedApi")

package ee.schimke.ha.cards

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color as ComposeColor
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.protocol.RcBackgroundModifier
import ee.schimke.composeai.rcplayer.protocol.RcColorConstant
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.remotecompose.json.RemoteComposeJson
import ee.schimke.composeai.uibuilder.export.PropertyValueKinds
import ee.schimke.composeai.uibuilder.export.RemoteDocumentJsonExporter
import ee.schimke.composeai.uibuilder.export.RemoteJsonRecipeBook
import ee.schimke.composeai.uibuilder.export.UiBuilderDocument
import ee.schimke.ha.rc.components.currentRemoteHaTheme
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/**
 * This catalog's Remote JSON recipes (`ui-builder.policy.json`'s `remoteJson`), exported by the UI
 * builder's JSON lane with the book exactly as published and compiled by the released
 * authoring-JSON compiler, against what the real components write: `HaCardStatusChip` captured
 * here, and Remote Material 3's `RemoteText` (Android only) from the committed captures in
 * `docs/evidence/remote-json-recipes/native`. Both are played by the Compose Multiplatform player
 * and compared pixel by pixel (docs/REMOTE_JSON_RECIPES.md records the numbers).
 */
class RemoteJsonRecipeProofTest {
  private val evidence = File("../docs/evidence/remote-json-recipes")

  /** Where the renders of a run land, for the evidence directory. */
  private val out = File("build/remote-json-recipes")

  private val recipes: RemoteJsonRecipeBook =
    RemoteJsonRecipeBook.of(
      Json.parseToJsonElement(File("ui-builder.policy.json").readText()).jsonObject,
    )

  private fun export(document: UiBuilderDocument): RemoteDocumentJsonExporter.Result =
    RemoteDocumentJsonExporter.export(document, recipes)

  private fun compile(document: UiBuilderDocument): ByteArray {
    val result = export(document)
    assertTrue(result is RemoteDocumentJsonExporter.Result.Emitted, "$result")
    return RemoteComposeJson.compile(result.source)
  }

  /** [content] as the catalog's own component writes it, at the fixtures' canvas and [density]. */
  private fun capture(
    density: Int = 1,
    content: @Composable @RemoteComposable () -> Unit,
  ): ByteArray = runBlocking {
    captureCommonRemoteDocument(
      creationDisplayInfo =
        RemoteCreationDisplayInfo(
          FIXTURE_WIDTH_DP * density,
          FIXTURE_HEIGHT_DP * density,
          160 * density,
        ),
      content = content,
    )
  }

  private fun operations(document: ByteArray): List<JsonObject> = buildList {
    fun walk(value: JsonElement) {
      when (value) {
        is JsonObject -> {
          if ("type" in value) add(value)
          value.values.forEach(::walk)
        }
        is JsonArray -> value.forEach(::walk)
        else -> Unit
      }
    }
    walk(RemoteComposeJson.dumpToJsonObject(document)["operations"]!!)
  }

  private fun List<JsonObject>.ofType(type: String) = filter {
    it["type"]?.jsonPrimitive?.contentOrNull == type
  }

  /** Each text's size, weight, family, alignment and flags, in document order. */
  private fun texts(document: ByteArray) =
    operations(document).ofType("CORE_TEXT").map { text ->
      listOf("fontSize", "fontWeight", "fontStyle", "fontFamilyId", "textAlign", "flags").map {
        text[it].toString()
      }
    }

  /**
   * Each text's style properties as the player decodes them: size, weight, colour, line count and
   * overflow, which the document dump does not all show.
   */
  private fun textStyles(document: ByteArray) =
    RcDocumentCodec.decode(document, RcWireLimits()).operations.filterIsInstance<RcCoreText>().map {
      it.properties
    }

  /** Each layout's padding, in document order. */
  private fun paddings(document: ByteArray) =
    operations(document).ofType("PaddingModifierOperation").map { padding ->
      listOf("left", "top", "right", "bottom").map { padding[it].toString() }
    }

  /** The state names a document declares, without their domain. */
  private fun names(document: ByteArray) =
    operations(document).ofType("NamedVariable").map {
      it["varName"]!!.jsonPrimitive.content.substringAfter(':')
    }

  private fun play(
    document: ByteArray,
    values: Map<String, RcNamedValue> = emptyMap(),
    density: Int = 1,
  ): Bitmap {
    val image =
      ImageComposeScene(
          FIXTURE_WIDTH_DP * density,
          FIXTURE_HEIGHT_DP * density,
          Density(density.toFloat()),
        ) {
          Box(Modifier.width(FIXTURE_WIDTH_DP.dp)) {
            RcComposePlayer(
              document,
              namedValues = mutableStateMapOf<String, RcNamedValue>().apply { putAll(values) },
            )
          }
        }
        .use { scene ->
          scene.render()
          scene.render(2_000_000_000L)
        }
    return Bitmap.makeFromImage(image)
  }

  /** How many pixels differ by more than 8/255 in any channel. */
  private fun differing(a: Bitmap, b: Bitmap): Int {
    assertEquals(a.width to a.height, b.width to b.height)
    var count = 0
    for (y in 0 until a.height) for (x in 0 until a.width) {
      val p = a.getColor(x, y)
      val q = b.getColor(x, y)
      val channels =
        listOf(Color::getA, Color::getR, Color::getG, Color::getB).map { abs(it(p) - it(q)) }
      if (channels.max() > 8) count++
    }
    return count
  }

  /**
   * Native above, recipe below, on a dark ground, as `build/remote-json-recipes/<name>.png`, beside
   * both documents (`<name>.native.rc`, `<name>.recipe.rc`).
   */
  private fun record(name: String, native: Bitmap, recipe: Bitmap) {
    val stacked = Bitmap().apply { allocN32Pixels(native.width, native.height * 2) }
    val canvas = org.jetbrains.skia.Canvas(stacked)
    // Dark, as a dashboard card's ground: RemoteText's default ink is white.
    canvas.clear(Color.makeRGB(0x1C, 0x1C, 0x1C))
    canvas.drawImage(Image.makeFromBitmap(native), 0f, 0f)
    canvas.drawImage(Image.makeFromBitmap(recipe), 0f, native.height.toFloat())
    out.mkdirs()
    File(out, "$name.png")
      .writeBytes(Image.makeFromBitmap(stacked).encodeToData(EncodedImageFormat.PNG)!!.bytes)
  }

  private fun assertSamePixels(
    name: String,
    native: ByteArray,
    recipe: ByteArray,
    values: Map<String, RcNamedValue> = emptyMap(),
    tolerance: Int = 0,
    density: Int = 1,
  ) {
    val a = play(native, values, density)
    val b = play(recipe, values, density)
    record(name, a, b)
    File(out, "$name.native.rc").writeBytes(native)
    File(out, "$name.recipe.rc").writeBytes(recipe)
    val count = differing(a, b)
    println("$name: $count of ${a.width * a.height} pixels differ")
    assertTrue(count <= tolerance, "$name: $count pixels differ")
  }

  // ── ha-cards/status-chip ──────────────────────────────────────────────────────────────────────

  @Test
  fun `the status chip writes what HaCardStatusChip writes`() {
    for (on in listOf(true, false)) {
      val native = capture { HaCardStatusChip("Playing", isOn = on) }
      val recipe = compile(statusChipFixture("Playing", isOn = on))
      assertEquals(texts(native), texts(recipe), "isOn = $on")
      assertEquals(paddings(native), paddings(recipe), "isOn = $on")
      assertSamePixels("status-chip-${if (on) "on" else "off"}", native, recipe)
    }
  }

  @Test
  fun `a bound status chip follows the states the entity's chip binds`() {
    val native = capture {
      HaCardStatusChip("Playing", entityId = FIXTURE_ENTITY, isOn = true)
    }
    val recipe = compile(statusChipFixture("Playing", isOn = true, bound = true))
    val bound = listOf("$FIXTURE_ENTITY.is_on", "$FIXTURE_ENTITY.state")
    assertEquals(bound, names(native).filter { it in bound }.sorted())
    assertEquals(bound, names(recipe).filter { it in bound }.sorted())
    val tweens = { d: ByteArray ->
      operations(d).ofType("ColorExpression").count {
        it["mode"]?.jsonPrimitive?.contentOrNull == "TWEEN"
      }
    }
    assertEquals(1, tweens(native))
    assertEquals(tweens(native), tweens(recipe))
    for (on in listOf(true, false)) {
      val values =
        mapOf(
          "$FIXTURE_ENTITY.is_on" to RcNamedValue.Integer(if (on) 1 else 0),
          "$FIXTURE_ENTITY.state" to RcNamedValue.Text(if (on) "Playing" else "Paused"),
        )
      assertSamePixels("status-chip-bound-${if (on) "on" else "off"}", native, recipe, values)
    }
  }

  @Test
  fun `the status chip scales with the document's density`() {
    val native = capture(density = 2) { HaCardStatusChip("Playing", isOn = true) }
    val recipe = compile(statusChipFixture("Playing", isOn = true, density = 2))
    assertEquals(paddings(native), paddings(recipe))
    assertEquals(texts(native), texts(recipe))
  }

  // ── ha-cards/remote-text ─────────────────────────────────────────────────────────────────────

  /** A Remote Material 3 `RemoteText` capture (Android only) from the evidence directory. */
  private fun native(name: String) = File(evidence, "native/$name.rc").readBytes()

  @Test
  fun `the text writes what RemoteText writes`() {
    for ((name, fixture) in
      listOf(
        "text-default" to remoteTextFixture("Sonos Era 100"),
        "text-maxlines" to remoteTextFixture("Sonos Era 100", maxLines = 1),
      )) {
      val native = native(name)
      val recipe = compile(fixture)
      assertEquals(texts(native), texts(recipe), name)
      assertEquals(textStyles(native), textStyles(recipe), name)
      assertSamePixels(name, native, recipe)
    }
  }

  @Test
  fun `a styled text writes what RemoteText writes`() {
    for ((name, fixture) in
      listOf(
        "text-styled" to
          componentFixture(
            "ha-cards/remote-text",
            "text" to literal("string", "Sonos Era 100"),
            "color" to literal("string", "#FFF2EFEA"),
            "fontSize" to literal("float", 18.0),
            "fontWeight" to literal("string", "bold"),
            // As the designs hold it: a whole number written as a float.
            "maxLines" to literal("float", 1.0),
          ),
        "text-medium" to
          componentFixture(
            "ha-cards/remote-text",
            "text" to literal("string", "Kitchen"),
            "fontSize" to literal("float", 13.0),
            "fontWeight" to literal("string", "medium"),
          ),
      )) {
      val native = native(name)
      val recipe = compile(fixture)
      assertEquals(texts(native), texts(recipe), name)
      assertEquals(textStyles(native), textStyles(recipe), name)
      assertSamePixels(name, native, recipe)
    }
  }

  // ── ha-cards/status-chip, by entity and colour ────────────────────────────────────────────────

  @Test
  fun `a status chip bound by entityId writes what HaCardStatusChip(entityId) writes`() {
    val native = capture {
      HaCardStatusChip(
        "Playing",
        entityId = FIXTURE_ENTITY,
        isOn = true,
        activeColor = ComposeColor(0xFF34D17A).rc,
        inactiveColor = ComposeColor(0xFF6B7078).rc,
      )
    }
    val recipe =
      compile(
        componentFixture(
          "ha-cards/status-chip",
          "status" to literal("string", "Playing"),
          "isOn" to literal("bool", true),
          "entityId" to literal("string", FIXTURE_ENTITY),
          "activeColor" to literal("string", "#FF34D17A"),
          "inactiveColor" to literal("string", "#FF6B7078"),
        ),
      )
    val bound = listOf("$FIXTURE_ENTITY.is_on", "$FIXTURE_ENTITY.state")
    assertEquals(bound, names(native).filter { it in bound }.sorted())
    assertEquals(bound, names(recipe).filter { it in bound }.sorted())
    assertEquals(texts(native), texts(recipe))
    assertEquals(paddings(native), paddings(recipe))
    assertSamePixels("status-chip-entity", native, recipe)
    for (on in listOf(true, false)) {
      val values =
        mapOf(
          "$FIXTURE_ENTITY.is_on" to RcNamedValue.Integer(if (on) 1 else 0),
          "$FIXTURE_ENTITY.state" to RcNamedValue.Text(if (on) "Playing" else "Paused"),
        )
      assertSamePixels("status-chip-entity-${if (on) "on" else "off"}", native, recipe, values)
    }
  }

  @Test
  fun `a status chip with no isOn is off, as HaCardStatusChip's default`() {
    val native = capture { HaCardStatusChip("Off") }
    val recipe =
      compile(componentFixture("ha-cards/status-chip", "status" to literal("string", "Off")))
    assertSamePixels("status-chip-default", native, recipe)
  }

  // ── ha-cards/icon ────────────────────────────────────────────────────────────────────────────

  @Test
  fun `every icon key draws HaCardIcon's glyph`() {
    for (key in HaCardIcons.keys + "unknown-key") {
      val native = capture { HaCardIcon(key, color = ComposeColor(0xFF38BDF8).rc) }
      val recipe =
        compile(
          componentFixture(
            "ha-cards/icon",
            "icon" to literal("string", key),
            "color" to literal("string", "#FF38BDF8"),
          ),
        )
      assertSamePixels("icon-$key", native, recipe)
    }
  }

  @Test
  fun `an icon's size and default tint follow HaCardIcon`() {
    for ((name, size) in
      listOf("icon-size-int" to literal("int", 40), "icon-size-float" to literal("float", 40.0))) {
      val native = capture { HaCardIcon("media", sizeDp = 40) }
      val recipe =
        compile(
          componentFixture("ha-cards/icon", "icon" to literal("string", "media"), "sizeDp" to size),
        )
      assertSamePixels(name, native, recipe)
    }
    val native = capture(density = 2) { HaCardIcon("light") }
    val recipe =
      compile(componentFixture("ha-cards/icon", "icon" to literal("string", "light"), density = 2))
    assertSamePixels("icon-density-2", native, recipe, density = 2)
  }

  // ── ha-cards/bar-meter ───────────────────────────────────────────────────────────────────────

  private val barModifiers = listOf(sized("fillMaxWidth"), sized("height", "heightDp" to 8))

  @Test
  fun `a bar meter draws HaCardBarMeter's track and value`() {
    val cases =
      listOf(
        Triple(
          "bar-meter",
          capture {
            HaCardBarMeter(
              45f,
              RemoteModifier.fillMaxWidth().height(8.rdp),
              color = ComposeColor(0xFF38BDF8).rc,
            )
          },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 45.0),
            "min" to literal("float", 0.0),
            "max" to literal("float", 100.0),
            "color" to literal("string", "#FF38BDF8"),
            modifiers = barModifiers,
          ),
        ),
        Triple(
          "bar-meter-range",
          capture {
            HaCardBarMeter(
              130f,
              RemoteModifier.fillMaxWidth().height(8.rdp),
              min = 100f,
              max = 160f,
            )
          },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 130.0),
            "min" to literal("float", 100.0),
            "max" to literal("float", 160.0),
            modifiers = barModifiers,
          ),
        ),
        Triple(
          "bar-meter-clamped",
          capture { HaCardBarMeter(140f, RemoteModifier.fillMaxWidth().height(8.rdp)) },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 140.0),
            modifiers = barModifiers,
          ),
        ),
        // Equal bounds are "the kind's typical scale" to the component: Generic's 0..100.
        Triple(
          "bar-meter-equal-bounds",
          capture {
            HaCardBarMeter(50f, RemoteModifier.fillMaxWidth().height(8.rdp), min = 0f, max = 0f)
          },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 50.0),
            "min" to literal("float", 0.0),
            "max" to literal("float", 0.0),
            modifiers = barModifiers,
          ),
        ),
        Triple(
          "bar-meter-equal-bounds-nonzero",
          capture {
            HaCardBarMeter(30f, RemoteModifier.fillMaxWidth().height(8.rdp), min = 40f, max = 40f)
          },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 30.0),
            "min" to literal("float", 40.0),
            "max" to literal("float", 40.0),
            modifiers = barModifiers,
          ),
        ),
        Triple(
          "bar-meter-equal-bounds-vertical",
          capture {
            HaCardBarMeter(
              50f,
              RemoteModifier.size(8.rdp, 60.rdp),
              min = 0f,
              max = 0f,
              vertical = true,
            )
          },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 50.0),
            "min" to literal("float", 0.0),
            "max" to literal("float", 0.0),
            "vertical" to literal("bool", true),
            modifiers = listOf(sized("size", "widthDp" to 8, "heightDp" to 60)),
          ),
        ),
        // As the designs place it: a width and no height, so the canvas takes what is left.
        Triple(
          "bar-meter-unsized",
          capture { HaCardBarMeter(45f, RemoteModifier.fillMaxWidth()) },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 45.0),
            modifiers = listOf(sized("fillMaxWidth")),
          ),
        ),
        Triple(
          "bar-meter-vertical",
          capture { HaCardBarMeter(45f, RemoteModifier.size(8.rdp, 60.rdp), vertical = true) },
          componentFixture(
            "ha-cards/bar-meter",
            "value" to literal("float", 45.0),
            "vertical" to literal("bool", true),
            modifiers = listOf(sized("size", "widthDp" to 8, "heightDp" to 60)),
          ),
        ),
      )
    for ((name, native, fixture) in cases) assertSamePixels(name, native, compile(fixture))
  }

  @Test
  fun `a bar meter bound by entityId follows the entity's numeric state`() {
    val entity = "input_number.kitchen_speaker_volume"
    val native = capture {
      HaCardBarMeter(45f, RemoteModifier.fillMaxWidth().height(8.rdp), entityId = entity)
    }
    val recipe =
      compile(
        componentFixture(
          "ha-cards/bar-meter",
          "value" to literal("float", 45.0),
          "entityId" to literal("string", entity),
          modifiers = barModifiers,
        ),
      )
    val bound = "$entity.numeric_state"
    assertTrue(bound in names(native))
    assertTrue(bound in names(recipe))
    assertSamePixels("bar-meter-bound", native, recipe)
    assertSamePixels(
      "bar-meter-bound-pushed",
      native,
      recipe,
      mapOf(bound to RcNamedValue.FloatValue(80f)),
    )
    // Equal bounds, bound: the entity's reading on 0..100, as HaReading.live() scales it.
    val nativeEqual = capture {
      HaCardBarMeter(
        45f,
        RemoteModifier.fillMaxWidth().height(8.rdp),
        min = 0f,
        max = 0f,
        entityId = entity,
      )
    }
    val recipeEqual =
      compile(
        componentFixture(
          "ha-cards/bar-meter",
          "value" to literal("float", 45.0),
          "min" to literal("float", 0.0),
          "max" to literal("float", 0.0),
          "entityId" to literal("string", entity),
          modifiers = barModifiers,
        ),
      )
    assertSamePixels("bar-meter-equal-bounds-bound", nativeEqual, recipeEqual)
    assertSamePixels(
      "bar-meter-equal-bounds-bound-pushed",
      nativeEqual,
      recipeEqual,
      mapOf(bound to RcNamedValue.FloatValue(80f)),
    )
  }

  // ── ha-cards/button ──────────────────────────────────────────────────────────────────────────

  /** The host actions a document's taps send: each payload text that names an entity. */
  private fun hostPayloads(document: ByteArray) =
    operations(document)
      .ofType("TextData")
      .mapNotNull { it["text"]?.jsonPrimitive?.contentOrNull }
      .filter { "entityId" in it }
      .sorted()

  @Test
  fun `a button writes what HaCardButton writes`() {
    val cases =
      listOf(
        Triple(
          "button-plain",
          capture { HaCardButton("Play") },
          componentFixture("ha-cards/button", "name" to literal("string", "Play")),
        ),
        Triple(
          "button-more-info",
          capture { HaCardButton("Lamp", entityId = "light.lamp", icon = "light") },
          componentFixture(
            "ha-cards/button",
            "name" to literal("string", "Lamp"),
            "entityId" to literal("string", "light.lamp"),
            "icon" to literal("string", "light"),
          ),
        ),
        Triple(
          "button-toggle",
          capture {
            HaCardButton("Lamp", entityId = "light.lamp", toggleable = true, isOn = false)
          },
          componentFixture(
            "ha-cards/button",
            "name" to literal("string", "Lamp"),
            "entityId" to literal("string", "light.lamp"),
            "toggleable" to literal("bool", true),
            "isOn" to literal("bool", false),
          ),
        ),
        // As the Sonos designs place it: an entity action, no name, the design's own colours.
        Triple(
          "button-entity-action",
          capture {
            HaCardButton(
              "Play / Pause",
              entityId = "input_boolean.kitchen_speaker_playing",
              icon = "media",
              showName = false,
              toggleable = true,
              isOn = true,
              activeColor = ComposeColor(0xFF34D17A).rc,
              inactiveColor = ComposeColor(0xFF2A2D32).rc,
              action = "toggle",
            )
          },
          componentFixture(
            "ha-cards/button",
            "name" to literal("string", "Play / Pause"),
            "entityId" to literal("string", "input_boolean.kitchen_speaker_playing"),
            "icon" to literal("string", "media"),
            "showName" to literal("bool", false),
            "toggleable" to literal("bool", true),
            "isOn" to literal("bool", true),
            "activeColor" to literal("string", "#FF34D17A"),
            "inactiveColor" to literal("string", "#FF2A2D32"),
            "action" to literal("string", "toggle"),
          ),
        ),
      )
    for ((name, native, fixture) in cases) {
      val recipe = compile(fixture)
      assertEquals(hostPayloads(native), hostPayloads(recipe), name)
      assertEquals(texts(native), texts(recipe), name)
      // The card's border is two nested backgrounds (docs/REMOTE_JSON_RECIPES.md): its 12 × 8 dp
      // padding is written as 1 dp, then 11 × 7 dp.
      assertEquals(
        paddings(native).drop(1),
        paddings(recipe).drop(2),
        name,
      )
      assertSamePixels(name, native, recipe, tolerance = BUTTON_CORNERS)
    }
  }

  @Test
  fun `a toggle button follows the entity's on and available states`() {
    val native = capture {
      HaCardButton("Lamp", entityId = "light.lamp", toggleable = true, isOn = false)
    }
    val recipe =
      compile(
        componentFixture(
          "ha-cards/button",
          "name" to literal("string", "Lamp"),
          "entityId" to literal("string", "light.lamp"),
          "toggleable" to literal("bool", true),
          "isOn" to literal("bool", false),
        ),
      )
    val bound = listOf("light.lamp.is_available", "light.lamp.is_on")
    assertEquals(bound, names(native).filter { it in bound }.sorted())
    assertEquals(bound, names(recipe).filter { it in bound }.sorted())
    for ((name, on, available) in
      listOf(Triple("on", 1, 1), Triple("off", 0, 1), Triple("unavailable", 0, 0))) {
      assertSamePixels(
        "button-toggle-$name",
        native,
        recipe,
        mapOf(
          "light.lamp.is_on" to RcNamedValue.Integer(on),
          "light.lamp.is_available" to RcNamedValue.Integer(available),
        ),
        tolerance = BUTTON_CORNERS,
      )
    }
  }

  // ── A real design ─────────────────────────────────────────────────────────────────────────────

  @Test
  fun `a real design exports, compiles and plays`() {
    val result = export(sonosDesign())
    assertTrue(result is RemoteDocumentJsonExporter.Result.Emitted, "$result")
    val document = RemoteComposeJson.compile(result.source)
    val design = sonosDesign().environment
    val width = design["widthDp"]!!.jsonPrimitive.content.toDouble().toInt()
    val height = design["heightDp"]!!.jsonPrimitive.content.toDouble().toInt()
    val density = design["density"]?.jsonPrimitive?.content?.toFloat() ?: 1f
    val image =
      ImageComposeScene((width * density).toInt(), (height * density).toInt(), Density(density)) {
          Box(Modifier.width(width.dp)) { RcComposePlayer(document) }
        }
        .use { scene ->
          scene.render()
          scene.render(2_000_000_000L)
        }
    out.mkdirs()
    File(out, "sonos-era100-card.png")
      .writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
    File(out, "sonos-era100-card.recipe.rc").writeBytes(document)
    // Every ha-cards component the design places is written: its texts, the chip's bound states
    // and each button's tap.
    val written = operations(document)
    val texts = written.ofType("TextData").mapNotNull { it["text"]?.jsonPrimitive?.contentOrNull }
    for (text in listOf("Sonos Era 100", "Kitchen", "Midnight City", "Volume", "45%")) assertTrue(
      text in texts,
      "$text: $texts",
    )
    assertEquals(
      listOf(
        """{"entityId":"input_boolean.kitchen_speaker_playing","action":"toggle"}""",
        // Both volume buttons send this one: the document holds the text once.
        """{"type":"ee.schimke.ha.rc.components.HaAction.MoreInfo","entityId":"input_number.kitchen_speaker_volume"}""",
      ),
      hostPayloads(document).distinct(),
    )
    for (name in
      listOf(
        "media_player.kitchen_speaker_speaker.is_on",
        "media_player.kitchen_speaker_speaker.state",
        "input_number.kitchen_speaker_volume.numeric_state",
        "input_boolean.kitchen_speaker_playing.is_on",
      )) assertTrue(name in names(document), "$name: ${names(document)}")
  }

  // ── Cards, surfaces and readings ──────────────────────────────────────────────────────────────

  private fun s(value: String) = literal("string", value)

  private fun proves(
    name: String,
    native: ByteArray,
    fixture: UiBuilderDocument,
    tolerance: Int = 0,
    values: Map<String, RcNamedValue> = emptyMap(),
    sameTexts: Boolean = true,
  ) {
    val recipe = compile(fixture)
    assertEquals(hostPayloads(native), hostPayloads(recipe), name)
    if (sameTexts) assertEquals(texts(native), texts(recipe), name)
    assertSamePixels(name, native, recipe, values, tolerance)
  }

  @Test
  fun `a heading writes what HaCardHeading writes`() {
    proves(
      "heading-title",
      capture { HaCardHeading("Climate") },
      componentFixture("ha-cards/heading", "title" to s("Climate")),
    )
    proves(
      "heading-subtitle",
      capture { HaCardHeading("Climate", subtitle = true) },
      componentFixture(
        "ha-cards/heading",
        "title" to s("Climate"),
        "subtitle" to literal("bool", true),
      ),
    )
  }

  @Test
  fun `surfaces and sections hold their content as the catalog's components do`() {
    val heading = cardNode("h", "ha-cards/heading", "title" to s("Climate"))
    proves(
      "card-surface",
      capture { HaCardSurface { HaCardHeading("Climate") } },
      treeFixture(cardNode("root", "ha-cards/card-surface", content = listOf("h")), heading),
      tolerance = CARD_CORNERS,
    )
    proves(
      "dashboard-card-surface",
      capture { HaCardSurface { HaCardHeading("Climate") } },
      treeFixture(cardNode("root", "ha-cards/dashboard-card", content = listOf("h")), heading),
      tolerance = CARD_CORNERS,
    )
    proves(
      "dashboard-section",
      capture { HaDashboardSection { HaCardHeading("Climate") } },
      treeFixture(cardNode("root", "ha-cards/dashboard-section", content = listOf("h")), heading),
    )
  }

  @Test
  fun `a dashboard card holding one whole card is that card, and a surface turns its chrome off`() {
    val tile = cardNode("t", "ha-cards/tile", "name" to s("Kitchen"), "state" to s("On"))
    proves(
      "dashboard-card-tile",
      capture { HaCardTile("Kitchen", "On") },
      treeFixture(cardNode("root", "ha-cards/dashboard-card", content = listOf("t")), tile),
      tolerance = CARD_CORNERS,
    )
    proves(
      "card-surface-tile",
      capture { HaCardSurface { HaCardTile("Kitchen", "On") } },
      treeFixture(cardNode("root", "ha-cards/card-surface", content = listOf("t")), tile),
      tolerance = CARD_CORNERS,
    )
    proves(
      "card-surface-nested",
      capture { HaCardSurface { HaCardSurface { HaCardTile("Kitchen", "On") } } },
      treeFixture(
        cardNode("root", "ha-cards/card-surface", content = listOf("inner")),
        cardNode("inner", "ha-cards/card-surface", content = listOf("t")),
        tile,
      ),
      tolerance = CARD_CORNERS,
    )
    proves(
      "card-surface-button",
      capture { HaCardSurface { HaCardButton("Kitchen") } },
      treeFixture(
        cardNode("root", "ha-cards/card-surface", content = listOf("b")),
        cardNode("b", "ha-cards/button", "name" to s("Kitchen")),
      ),
      tolerance = CARD_CORNERS,
    )
  }

  @Test
  fun `a metric writes what HaCardMetric writes`() {
    proves(
      "metric-plain",
      capture { HaCardMetric("Living room", "21.5", unit = "°C") },
      componentFixture(
        "ha-cards/metric",
        "label" to s("Living room"),
        "value" to s("21.5"),
        "unit" to s("°C"),
      ),
    )
    proves(
      "metric-bound",
      capture {
        HaCardMetric("Living room", "21.5", unit = "°C", entityId = "sensor.living_room")
      },
      componentFixture(
        "ha-cards/metric",
        "label" to s("Living room"),
        "value" to s("21.5"),
        "unit" to s("°C"),
        "entityId" to s("sensor.living_room"),
      ),
    )
  }

  @Test
  fun `a tile writes what HaCardTile writes`() {
    proves(
      "tile-plain",
      capture { HaCardTile("Kitchen", "On") },
      componentFixture("ha-cards/tile", "name" to s("Kitchen"), "state" to s("On")),
      tolerance = CARD_CORNERS,
    )
    proves(
      "tile-toggle",
      capture {
        HaCardTile("Kitchen", "On", entityId = "light.kitchen", toggleable = true, isOn = true)
      },
      componentFixture(
        "ha-cards/tile",
        "name" to s("Kitchen"),
        "state" to s("On"),
        "entityId" to s("light.kitchen"),
        "toggleable" to literal("bool", true),
        "isOn" to literal("bool", true),
      ),
      tolerance = CARD_CORNERS,
    )
  }

  @Test
  fun `an entity row writes what HaCardEntityRow writes`() {
    proves(
      "entity-row-plain",
      capture { HaCardEntityRow("Temperature", "21.5 °C", icon = "sensor") },
      componentFixture(
        "ha-cards/entity-row",
        "name" to s("Temperature"),
        "state" to s("21.5 °C"),
        "icon" to s("sensor"),
      ),
    )
    for (on in listOf(true, false)) {
      proves(
        "entity-row-toggle-${if (on) "on" else "off"}",
        capture {
          HaCardEntityRow(
            "Ceiling light",
            if (on) "On" else "Off",
            entityId = "light.living_room",
            toggleable = true,
            isOn = on,
          )
        },
        componentFixture(
          "ha-cards/entity-row",
          "name" to s("Ceiling light"),
          "state" to s(if (on) "On" else "Off"),
          "entityId" to s("light.living_room"),
          "toggleable" to literal("bool", true),
          "isOn" to literal("bool", on),
        ),
        // The component also writes the state text, hidden while the entity is available; the
        // recipe writes only the switch (docs/REMOTE_JSON_RECIPES.md).
        sameTexts = false,
        // The switch's track edge: the component's tween lands one level off the colour itself.
        tolerance = 8,
      )
    }
  }

  @Test
  fun `a gauge writes what HaCardGauge writes`() {
    proves(
      "gauge-plain",
      capture { HaCardGauge("Humidity", 46f, unit = "%") },
      componentFixture(
        "ha-cards/gauge",
        "name" to s("Humidity"),
        "value" to literal("float", 46.0),
        "unit" to s("%"),
      ),
      tolerance = CARD_CORNERS,
    )
    proves(
      "gauge-unitless",
      capture { HaCardGauge("Humidity", 46f) },
      componentFixture(
        "ha-cards/gauge",
        "name" to s("Humidity"),
        "value" to literal("float", 46.0),
      ),
      tolerance = CARD_CORNERS,
    )
    proves(
      "gauge-bound",
      capture {
        HaCardGauge("Humidity", 46f, min = 0f, max = 100f, unit = "%", entityId = "sensor.humidity")
      },
      componentFixture(
        "ha-cards/gauge",
        "name" to s("Humidity"),
        "value" to literal("float", 46.0),
        "min" to literal("float", 0.0),
        "max" to literal("float", 100.0),
        "unit" to s("%"),
        "entityId" to s("sensor.humidity"),
      ),
      tolerance = CARD_CORNERS,
    )
  }

  @Test
  fun `a thermometer writes what HaCardThermometer writes`() {
    for (value in listOf(21.5f, 5f, 28f)) {
      proves(
        "thermometer-$value",
        capture { HaCardThermometer("Living room", value, presentation = "standard") },
        componentFixture(
          "ha-cards/thermometer",
          "name" to s("Living room"),
          "value" to literal("float", value.toDouble()),
          "presentation" to s("standard"),
        ),
      )
    }
    // °F reads HaMeasureKind.Temperature's Fahrenheit scale and stops: cold, comfort and hot.
    for (value in listOf(45f, 68f, 90f)) {
      proves(
        "thermometer-f-$value",
        capture {
          HaCardThermometer("Porch", value, unit = "°F", presentation = "standard")
        },
        componentFixture(
          "ha-cards/thermometer",
          "name" to s("Porch"),
          "value" to literal("float", value.toDouble()),
          "unit" to s("°F"),
          "presentation" to s("standard"),
        ),
      )
    }
    proves(
      "thermometer-bound",
      capture {
        HaCardThermometer(
          "Living room",
          21.5f,
          entityId = "sensor.living_room",
          presentation = "standard",
        )
      },
      componentFixture(
        "ha-cards/thermometer",
        "name" to s("Living room"),
        "value" to literal("float", 21.5),
        "entityId" to s("sensor.living_room"),
        "presentation" to s("standard"),
      ),
    )
  }

  // ── Theme colours ─────────────────────────────────────────────────────────────────────────────

  /** What `remoteJson.colors` declares [token] as: its named colour and `#AARRGGBB` value. */
  private fun declaredColour(token: String): Pair<String, String>? =
    recipes.colors[token]?.let { it.name to it.value }

  /**
   * Each background [document] draws, in order: the named colour it reads (domain dropped) and that
   * colour's value, or null and the literal it writes.
   */
  private fun backgrounds(document: ByteArray): List<Pair<String?, String>> {
    val operations = RcDocumentCodec.decode(document, RcWireLimits()).operations
    val constants = operations.filterIsInstance<RcColorConstant>().associateBy { it.id }
    val names =
      operations
        .filterIsInstance<RcNamedVariable>()
        .filter { it.type == RcNamedVariable.COLOR_TYPE }
        .associate { it.id to it.name.substringAfter(':') }
    fun hex(argb: Int) = "#%08X".format(argb)
    return operations.filterIsInstance<RcBackgroundModifier>().map { background ->
      if (background.usesColorId)
        names[background.colorId] to hex(constants.getValue(background.colorId).argb)
      else {
        fun channel(word: RcFloatWord) = (word.value * 255f).roundToInt()
        null to
          hex(
            (channel(background.alpha) shl 24) or
              (channel(background.red) shl 16) or
              (channel(background.green) shl 8) or
              channel(background.blue),
          )
      }
    }
  }

  /**
   * The colour picker's theme roles (`PropertyValueKinds.CANVAS_COLOR_TOKENS`, the list UI
   * Builder's editor suggests for every colour) as Remote Material 3 writes them: the named
   * `WearM3.<role>` colour of its default scheme, read from `native/theme-colors.rc`, captured by
   * [`RemoteMaterialThemeCaptureTest.kt.txt`](docs/evidence/remote-json-recipes/). The Remote
   * Kotlin export writes `RemoteMaterialTheme.colorScheme.<role>`, so a Wear host re-themes both
   * alike.
   */
  @Test
  fun `every theme role the colour picker offers is the named colour Remote Material 3 writes`() {
    val native =
      backgrounds(File(evidence, "native/theme-colors.rc").readBytes()).associate {
        requireNotNull(it.first) to it.second
      }
    assertEquals(16, native.size, "the capture's roles: $native")
    for (token in PropertyValueKinds.CANVAS_COLOR_TOKENS) {
      val name = "WearM3.$token"
      when {
        token == "transparent" ->
          assertEquals("#00000000", declaredColour(token)?.second, "transparent")
        name in native -> assertEquals(name to native.getValue(name), declaredColour(token), token)
        // Wear Material 3 has no such role (`surface`, `surfaceContainerHighest`), so no host
        // supplies one: the Remote Kotlin export can't write it either, and the JSON export refuses
        // it with its path rather than draw a colour of its own.
        else -> assertEquals(null, declaredColour(token), "$token has no Remote Material 3 role")
      }
    }
    // And every role declared under its Remote Material 3 name, picker or not, carries its default.
    for ((token, colour) in recipes.colors) {
      if (colour.name.startsWith("WearM3."))
        assertEquals(native[colour.name], colour.value, "$token (${colour.name})")
    }
  }

  /**
   * The card theme's roles, which the app's design compiler draws a `colorToken` of the same name
   * as (`accent` is `placeholderAccent`; `night`, which it bakes per theme, is proved there:
   * card-designs' RemoteJsonThemeColoursTest): a box filled with each, as the catalog's components
   * read it in its default theme, against the JSON export of a `layout/box` whose background names
   * it.
   */
  @Test
  fun `every card theme role a design names draws what the catalog's components draw`() {
    val roles: Map<String, @Composable () -> RemoteColor> =
      mapOf(
        "accent" to { currentRemoteHaTheme().placeholderAccent },
        "placeholderAccent" to { currentRemoteHaTheme().placeholderAccent },
        "cardBackground" to { currentRemoteHaTheme().cardBackground },
        "dashboardBackground" to { currentRemoteHaTheme().dashboardBackground },
        "sectionBackground" to { currentRemoteHaTheme().sectionBackground },
        "primaryText" to { currentRemoteHaTheme().primaryText },
        "secondaryText" to { currentRemoteHaTheme().secondaryText },
        "linkText" to { currentRemoteHaTheme().linkText },
        "divider" to { currentRemoteHaTheme().divider },
        "placeholderBackground" to { currentRemoteHaTheme().placeholderBackground },
        "unknownAccent" to { currentRemoteHaTheme().unknownAccent },
      )
    for ((token, role) in roles) {
      val native = capture { RemoteBox(RemoteModifier.size(64.rdp, 48.rdp).background(role())) }
      val recipe =
        compile(
          componentFixture(
            "layout/box",
            modifiers =
              listOf(
                sized("size", "widthDp" to 64, "heightDp" to 48),
                buildJsonObject {
                  put("type", "background")
                  putJsonObject("color") {
                    put("type", "colorToken")
                    put("value", token)
                  }
                },
              ),
          ),
        )
      val drawn = backgrounds(native).single()
      assertEquals(drawn.first?.let { it to drawn.second }, declaredColour(token), token)
      assertSamePixels("theme-$token", native, recipe)
    }
  }

  @Test
  fun `the catalog declares recipes for exactly these components`() {
    assertEquals(
      setOf(
        "ha-cards/bar-meter",
        "ha-cards/button",
        "ha-cards/card-surface",
        "ha-cards/dashboard-card",
        "ha-cards/dashboard-section",
        "ha-cards/entity-row",
        "ha-cards/gauge",
        "ha-cards/heading",
        "ha-cards/icon",
        "ha-cards/metric",
        "ha-cards/remote-switch-button",
        "ha-cards/remote-text",
        "ha-cards/status-chip",
        "ha-cards/thermometer",
        "ha-cards/tile",
      ),
      recipes.recipes.keys,
    )
  }
}

/** A card surface's corners: its border is drawn as the button's ([BUTTON_CORNERS]). */
private const val CARD_CORNERS = 80

/**
 * The button's card corners: its 1 dp border is two nested rounded backgrounds where the component
 * strokes a border (docs/REMOTE_JSON_RECIPES.md), and the anti-aliased pixels on the four corners
 * differ by up to 11/255.
 */
private const val BUTTON_CORNERS = 80
