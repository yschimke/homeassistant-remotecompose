@file:Suppress("RestrictedApi")

package ee.schimke.ha.cards

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.capture.captureCommonRemoteDocument
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.protocol.RcCoreText
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.remotecompose.json.RemoteComposeJson
import ee.schimke.composeai.uibuilder.export.RemoteDocumentJsonExporter
import ee.schimke.composeai.uibuilder.export.RemoteJsonRecipeBook
import ee.schimke.composeai.uibuilder.export.UiBuilderDocument
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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

  private fun play(document: ByteArray, values: Map<String, RcNamedValue> = emptyMap()): Bitmap {
    val image =
      ImageComposeScene(FIXTURE_WIDTH_DP, FIXTURE_HEIGHT_DP, Density(1f)) {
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
  ) {
    val a = play(native, values)
    val b = play(recipe, values)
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
  fun `a text with the properties the format cannot read is refused with their paths`() {
    val result = export(sonosDesign())
    assertTrue(result is RemoteDocumentJsonExporter.Result.Refused, "$result")
    for (property in listOf("fontSize", "fontWeight", "color")) assertTrue(
      "nodes.title.properties.$property: the ha-cards/remote-text recipe has no lowering for it" in
        result.reasons,
      result.reasons.joinToString("\n"),
    )
  }

  // ── A real design ─────────────────────────────────────────────────────────────────────────────

  @Test
  fun `a real design is refused only where a recipe or the engine has no lowering`() {
    val result = export(sonosDesign())
    assertTrue(result is RemoteDocumentJsonExporter.Result.Refused, "$result")
    val reasons = result.reasons
    println(reasons.joinToString("\n"))
    val withRecipes = recipes.recipes.keys
    assertTrue(
      reasons.none { reason -> withRecipes.any { "$it needs a declared" in reason } },
      "every component with a recipe lowers: $reasons",
    )
  }

  @Test
  fun `the catalog declares recipes for exactly these components`() {
    assertEquals(setOf("ha-cards/remote-text", "ha-cards/status-chip"), recipes.recipes.keys)
  }
}
