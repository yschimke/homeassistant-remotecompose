package ee.schimke.ha.designs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcHeightModifier
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcTextData
import ee.schimke.composeai.rcplayer.protocol.RcWidthModifier
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HA_ENTITY_ACTION_NAME
import ee.schimke.ha.rc.components.HaCellSize
import ee.schimke.ha.rc.components.HaEntityAction
import ee.schimke.ha.rc.components.decodeHaEntityAction
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface

/**
 * A photo with buttons beside it (`garage-photo-controls.json`, the shape of a person's garage door
 * card: a photo, the door over its doorway tilting up with the cover's `is_on`, and a column of
 * Open and Close `ha-cards/button`s) compiled here: the buttons are drawn over the photo and send
 * the cover's entity actions, the whole is in dp, its pictures fit the phone's budget, and it lays
 * itself out for every launcher cell with both buttons whole and as big as the cell allows.
 */
class PhotoWithControlsTest {
  private val compiler = UiBuilderDesignCompiler()

  private val key =
    DesignKey(
      cardType = "tile",
      surface = DesignSurface.MobileApp,
      rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
      shape = "device_class=garage;domain=cover;state_icon=garage",
      theme = "baked:Material3:light",
    )

  private val document: JsonObject =
    Json.parseToJsonElement(
        requireNotNull(javaClass.getResource("/garage-photo-controls.json")).readText(),
      )
      .jsonObject

  /** A placeholder photo: [color], a little darker towards the bottom. */
  private fun placeholder(color: Int, width: Int, height: Int): ByteArray {
    val surface = Surface.makeRasterN32Premul(width, height)
    surface.canvas.clear(color)
    val shade = org.jetbrains.skia.Paint().apply { this.color = 0x33000000 }
    surface.canvas.drawRect(
      org.jetbrains.skia.Rect.makeXYWH(0f, height * 0.6f, width.toFloat(), height * 0.4f),
      shade,
    )
    return requireNotNull(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)).bytes
  }

  /** Placeholder pictures: a green garage and a blue door, small, so the fixture stays small. */
  private val assets =
    mapOf(
      "garage-open" to placeholder(PHOTO, 180, 150),
      "garage-door" to placeholder(DOOR, 142, 96),
    )

  /** A noisy [width] × [height] picture, as hard to compress as a photo. */
  private fun noise(width: Int, height: Int): ByteArray {
    val bitmap = Bitmap().apply { allocN32Pixels(width, height) }
    val random = java.util.Random(11)
    bitmap.installPixels(
      ByteArray(width * height * 4) { i -> if (i % 4 == 3) -1 else random.nextInt(256).toByte() },
    )
    return requireNotNull(
        org.jetbrains.skia.Image.makeFromBitmap(bitmap).encodeToData(EncodedImageFormat.PNG),
      )
      .bytes
  }

  @Test
  fun itsButtonsCompileToTheCoversEntityActions() {
    assertEquals(emptyList(), compiler.problems(document, assets.keys))
    val operations =
      RcDocumentCodec.decode(compiler.compile(document, assets, key), RcWireLimits()).operations
    val texts = operations.filterIsInstance<RcTextData>().map { it.text }
    assertTrue(HA_ENTITY_ACTION_NAME in texts, "a button sends an entity action")
    assertEquals(
      setOf(HaEntityAction("cover.s0", "open_cover"), HaEntityAction("cover.s0", "close_cover")),
      texts.mapNotNull(::decodeHaEntityAction).toSet(),
    )
    // Live through named values: the door's cover, and the cell it is drawn in.
    val names = operations.filterIsInstance<RcNamedVariable>().map { it.name }
    for (name in listOf("cover.s0.is_on", HaCellSize.WIDTH_DP, HaCellSize.HEIGHT_DP)) {
      assertTrue("USER:$name" in names, "named values: $names")
    }
  }

  @Test
  fun itIsBuiltInDpNotFixedPixels() {
    val operations =
      RcDocumentCodec.decode(compiler.compile(document, assets, key), RcWireLimits()).operations
    val sizes = operations.mapNotNull {
      when (it) {
        is RcWidthModifier -> it.type to it.value
        is RcHeightModifier -> it.type to it.value
        else -> null
      }
    }
    // No fixed pixel size (type 0 with a literal): every size is in dp (type 6), or worked out
    // from the cell and the display's density as it plays.
    val pixels = sizes.filter { (type, value) -> type == 0 && !value.isNaNEncoded }
    assertEquals(emptyList(), pixels.map { it.second.value }, "fixed pixel sizes")
    assertTrue(sizes.isNotEmpty())
  }

  @Test
  fun aFullSizePhotoFitsThePhonesBudget() {
    val photos = mapOf("garage-open" to noise(1440, 1202), "garage-door" to noise(1138, 768))
    val bytes = compiler.compile(document, photos, key)
    val budget = UiBuilderDesignCompiler.imageBudget(DesignSurface.MobileApp)
    assertEquals(256 * 1024, budget)
    // Well under the 512 KB a launcher widget's update carries: the pictures and the rest.
    assertTrue(bytes.size <= budget + 64 * 1024, "${bytes.size} bytes")
  }

  @Test
  fun aButtonNamesItsSlotAndAnActionOfItsDomain() {
    fun with(property: String, value: String): JsonObject {
      val nodes = document.getValue("nodes").jsonObject
      val button = nodes.getValue("open-button").jsonObject
      val properties = button.getValue("properties").jsonObject
      val changed =
        JsonObject(
          button +
            ("properties" to
              JsonObject(
                properties +
                  (property to
                    JsonObject(
                      mapOf("type" to JsonPrimitive("string"), "value" to JsonPrimitive(value)),
                    )),
              )),
        )
      return JsonObject(document + ("nodes" to JsonObject(nodes + ("open-button" to changed))))
    }
    val real = compiler.problems(with("entityId", "cover.garage_door"), assets.keys)
    assertTrue(real.any { "names a slot" in it }, "$real")
    val service = compiler.problems(with("action", "set_cover_position"), assets.keys)
    assertTrue(service.any { "isn't an action a `cover` slot takes" in it }, "$service")
  }

  /** The cells a launcher gives a widget, in dp: the smallest (70n − 30) and a typical phone's. */
  private val cells =
    listOf(
        "1x1" to (1 to 1),
        "2x1" to (2 to 1),
        "2x2" to (2 to 2),
        "4x1" to (4 to 1),
        "4x2" to (4 to 2),
        "4x3" to (4 to 3),
      )
      .flatMap { (name, size) ->
        val (n, m) = size
        listOf(
          "smallest $name" to (70f * n - 30f to 70f * m - 30f),
          "phone $name" to (90f * n - 10f to 100f * m - 10f),
        )
      }

  @Test
  fun bothButtonsAreWholeInsideEveryCellAndAsBigAsItAllows() {
    for ((name, size) in cells) {
      val (w, h) = size
      val places =
        UiBuilderDesignCompiler.buttonPlaces(w.rf, h.rf, 2).map { place ->
          listOf(place.x, place.y, place.width, place.height).map {
            requireNotNull(it.constantValueOrNull) { "$name: a place isn't worked out" }
          }
        }
      for ((x, y, bw, bh) in places) {
        assertTrue(
          x >= 0f && y >= 0f && x + bw <= w + 0.01f && y + bh <= h + 0.01f,
          "$name: $places",
        )
        assertTrue(bw > 0f && bh > 0f, "$name: $places")
      }
      val (a, b) = places
      val apart = a[0] + a[2] <= b[0] + 0.01f || a[1] + a[3] <= b[1] + 0.01f
      assertTrue(apart, "$name: the buttons overlap: $places")
      // Two 48 dp targets fit side by side or one over the other: each gets at least that.
      val gap = 2f
      val room = (w >= 2 * 48f + gap && h >= 48f) || (h >= 2 * 48f + gap && w >= 48f)
      if (room) {
        assertTrue(places.all { it[2] >= 48f && it[3] >= 48f }, "$name ${w}x$h: $places")
      }
      // Wide cells along the right edge; square and tall ones along the bottom.
      if (w > h * 1.15f) assertTrue(places.maxOf { it[0] + it[2] } >= w - 7f, "$name: $places")
      else assertTrue(places.all { it[1] + it[3] >= h - 7f }, "$name: $places")
    }
  }

  @Test
  fun thePhotoFillsEveryCellAndTheButtonsAreDrawnOverIt() {
    val bytes = compiler.compile(document, assets, key)
    for ((name, size) in cells) {
      val (w, h) = size
      val pixels = play(bytes, w.toInt(), h.toInt(), cell = true)
      // The photo reaches each corner of the cell: it is never dropped, at any size.
      for ((x, y) in
        listOf(
          1 to 1,
          pixels.width - 2 to 1,
          1 to pixels.height - 2,
          pixels.width - 2 to pixels.height - 2,
        )) {
        assertTrue(!pixels.isBackground(x, y), "$name: no photo at $x,$y")
      }
      // Each button's glyph is drawn, light over the photo, inside its place.
      val places =
        UiBuilderDesignCompiler.buttonPlaces(w.rf, h.rf, 2).map { place ->
          listOf(place.x, place.y, place.width, place.height).map { it.constantValueOrNull!! }
        }
      for ((x, y, bw, bh) in places) {
        assertTrue(
          pixels.anyLight(
            (x * D).toInt(),
            (y * D).toInt(),
            ((x + bw) * D).toInt(),
            ((y + bh) * D).toInt(),
          ),
          "$name: nothing drawn in $x,$y $bw x $bh",
        )
      }
    }
  }

  @Test
  fun onTheDashboardItKeepsTheDesignsProportions() {
    val bytes = compiler.compile(document, assets, key)
    val pixels = play(bytes, 387, 0, cell = false)
    // 387 dp wide, as tall as the photo's 360 × 300.5 proportions make it.
    val expected = (387 * 300.5f / 360f * D).toInt()
    val bottom = (0 until pixels.height).last { !pixels.isBackground(pixels.width / 2, it) }
    assertTrue(kotlin.math.abs(bottom + 1 - expected) <= 3, "height ${bottom + 1} vs $expected")
  }

  /**
   * The compiled fixture the app's widget test plays (WidgetNamedDesignsTest), written where it
   * reads it; this fails when the committed copy is stale, and `-PupdateFixtures=true` rewrites it.
   */
  @Test
  fun everyEffectOfTheDesignIsKeptLive() {
    val bytes = compiler.compile(document, assets, key)
    val operations = RcDocumentCodec.decode(bytes, RcWireLimits()).operations
    val names = operations.filterIsInstance<RcNamedVariable>().map { it.name }
    // The door's angle and the shade's alpha follow the position; the night follows the sun.
    for (name in
      listOf("USER:cover.s0.current_position", "USER:cover.s0.is_on", "HA:sun.sun.elevation")) {
      assertTrue(name in names, "named values: $names")
    }
    // The door, its tint, shade and night swing in layers of their own, and the night frame fades
    // in one: five, none inside another.
    assertEquals(5, operations.count { it is RcGraphicsLayerModifier }, "graphics layers")
  }

  /** The values the app pushes for a sun at [elevation]°, the cover closed. */
  private fun sunAt(elevation: Double): Map<String, RcNamedValue> {
    val sun =
      EntityState(
        "sun.sun",
        if (elevation > 0) "above_horizon" else "below_horizon",
        buildJsonObject { put("elevation", JsonPrimitive(elevation)) },
      )
    return HaSharedValues.bindings(HaSnapshot(states = mapOf("sun.sun" to sun))).floats.mapValues {
      RcNamedValue.FloatValue(it.value)
    }
  }

  @Test
  fun itDarkensAfterSunsetAroundAndOnTheDoor() {
    val bytes = compiler.compile(document, assets, key)
    val (w, h) = 350 to 190
    val day = play(bytes, w, h, cell = true, extra = sunAt(45.0))
    val night = play(bytes, w, h, cell = true, extra = sunAt(-10.0))
    fun luma(bitmap: Bitmap, x: Float, y: Float): Int {
      val c = bitmap.getColor((x * D).toInt(), (y * D).toInt())
      return Color.getR(c) + Color.getG(c) + Color.getB(c)
    }
    // The wall above the door (the night frame) and the door itself (its own night layer).
    for ((x, y) in listOf(20f to 6f, 120f to 120f)) {
      assertTrue(luma(night, x, y) < luma(day, x, y) - 30, "($x, $y) darker at night")
    }
  }

  @Test
  fun theCoversPositionIsInTheTopLeftCornerWhenItReportsOne() {
    val bytes = compiler.compile(document, assets, key)
    val dir = File("build/photo-with-controls").also { it.mkdirs() }
    fun at(position: Float?): Bitmap =
      play(
        bytes,
        350,
        240,
        cell = true,
        extra =
          position?.let {
            mapOf(
              "cover.s0.is_on" to RcNamedValue.Integer(if (it > 0f) 1 else 0),
              "cover.s0.current_position" to RcNamedValue.FloatValue(it),
            )
          } ?: emptyMap(),
      )
    fun Bitmap.numberDrawn() = anyLight(0, 0, (70 * D).toInt(), (40 * D).toInt())
    for (position in listOf(0f, 42f, 100f)) {
      val pixels = at(position)
      val png =
        org.jetbrains.skia.Image.makeFromBitmap(pixels).encodeToData(EncodedImageFormat.PNG)!!
      File(dir, "at-${position.toInt()}.png").writeBytes(png.bytes)
      assertTrue(pixels.numberDrawn(), "$position: no number")
    }
    assertTrue(!at(null).numberDrawn(), "a cover without a position shows no number")
  }

  @Test
  fun aStageWithEffectsDeclinesTheOverlayAndKeepsThem() {
    val stateVars = document.getValue("stateVariables").jsonObject
    val nodes = document.getValue("nodes").jsonObject
    val stage = nodes.getValue("stage").jsonObject
    val stageMods = stage.getValue("modifiers").jsonArray

    val withAlpha =
      JsonObject(
        document +
          ("stateVariables" to
            JsonObject(
              stateVars +
                ("stage.alpha" to
                  buildJsonObject {
                    put("type", "value")
                    put("valueType", "float")
                    put("initialValue", 1.0)
                  }),
            )) +
          ("nodes" to
            JsonObject(
              nodes +
                ("stage" to
                  JsonObject(
                    stage +
                      ("modifiers" to
                        JsonArray(
                          stageMods +
                            buildJsonObject {
                              put("type", "alpha")
                              put(
                                "alpha",
                                buildJsonObject {
                                  put("type", "state")
                                  put("variable", "stage.alpha")
                                },
                              )
                            },
                        )),
                  )),
            )),
      )
    assertEquals(emptyList(), compiler.problems(withAlpha, assets.keys))
    val alphaNames =
      RcDocumentCodec.decode(compiler.compile(withAlpha, assets, key), RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name }
    assertTrue("USER:stage.alpha" in alphaNames, "stage alpha must stay live: $alphaNames")
    assertTrue(
      "USER:${HaCellSize.WIDTH_DP}" !in alphaNames,
      "stage with alpha should decline overlay: $alphaNames",
    )

    val withBackground =
      JsonObject(
        document +
          ("nodes" to
            JsonObject(
              nodes +
                ("stage" to
                  JsonObject(
                    stage +
                      ("modifiers" to
                        JsonArray(
                          stageMods +
                            buildJsonObject {
                              put("type", "background")
                              put(
                                "color",
                                buildJsonObject {
                                  put("type", "color")
                                  put("value", "#FF112233")
                                },
                              )
                            },
                        )),
                  )),
            )),
      )
    assertEquals(emptyList(), compiler.problems(withBackground, assets.keys))
    val bgNames =
      RcDocumentCodec.decode(compiler.compile(withBackground, assets, key), RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name }
    assertTrue(
      "USER:${HaCellSize.WIDTH_DP}" !in bgNames,
      "stage with background should decline overlay: $bgNames",
    )
  }

  @Test
  fun aStateDrivenTransformOriginStaysLiveInTheScene() {
    val stateVars = document.getValue("stateVariables").jsonObject
    val nodes = document.getValue("nodes").jsonObject
    val door = nodes.getValue("door").jsonObject
    val updatedMods =
      JsonArray(
        door.getValue("modifiers").jsonArray.map { mod ->
          val obj = mod.jsonObject
          if (obj["type"] == JsonPrimitive("remoteCall")) {
            val args = obj.getValue("args").jsonObject
            JsonObject(
              obj +
                ("args" to
                  JsonObject(
                    args +
                      ("transformOriginY" to
                        buildJsonObject {
                          put("type", "state")
                          put("variable", "door.origin_y")
                        }),
                  )),
            )
          } else mod
        },
      )
    val doc =
      JsonObject(
        document +
          ("stateVariables" to
            JsonObject(
              stateVars +
                ("door.origin_y" to
                  buildJsonObject {
                    put("type", "value")
                    put("valueType", "float")
                    put("initialValue", 0.0)
                  }),
            )) +
          ("nodes" to
            JsonObject(nodes + ("door" to JsonObject(door + ("modifiers" to updatedMods))))),
      )
    assertEquals(emptyList(), compiler.problems(doc, assets.keys))
    val bytes = compiler.compile(doc, assets, key)
    val names =
      RcDocumentCodec.decode(bytes, RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name }
    assertTrue("USER:${HaCellSize.WIDTH_DP}" in names, "should still use overlay: $names")
    assertTrue("USER:door.origin_y" in names, "dynamic transformOriginY must stay live: $names")
    val topPivot =
      play(
        bytes,
        350,
        240,
        cell = true,
        extra =
          mapOf(
            "cover.s0.is_on" to RcNamedValue.Integer(1),
            "cover.s0.current_position" to RcNamedValue.FloatValue(60f),
            "door.origin_y" to RcNamedValue.FloatValue(0f),
          ),
      )
    val bottomPivot =
      play(
        bytes,
        350,
        240,
        cell = true,
        extra =
          mapOf(
            "cover.s0.is_on" to RcNamedValue.Integer(1),
            "cover.s0.current_position" to RcNamedValue.FloatValue(60f),
            "door.origin_y" to RcNamedValue.FloatValue(1f),
          ),
      )
    var differing = 0
    for (y in 0 until topPivot.height) {
      for (x in 0 until topPivot.width) {
        if (topPivot.getColor(x, y) != bottomPivot.getColor(x, y)) differing++
      }
    }
    assertTrue(
      differing > 1000,
      "changing transformOriginY should visibly move the tilted door: $differing",
    )
  }

  @Test
  fun controlsWithEffectsDeclineTheOverlayAndKeepThem() {
    val stateVars = document.getValue("stateVariables").jsonObject
    val nodes = document.getValue("nodes").jsonObject
    fun withAlphaOn(nodeId: String, variable: String): JsonObject {
      val target = nodes.getValue(nodeId).jsonObject
      val mods = target.getValue("modifiers").jsonArray
      return JsonObject(
        document +
          ("stateVariables" to
            JsonObject(
              stateVars +
                (variable to
                  buildJsonObject {
                    put("type", "value")
                    put("valueType", "float")
                    put("initialValue", 1.0)
                  }),
            )) +
          ("nodes" to
            JsonObject(
              nodes +
                (nodeId to
                  JsonObject(
                    target +
                      ("modifiers" to
                        JsonArray(
                          mods +
                            buildJsonObject {
                              put("type", "alpha")
                              put(
                                "alpha",
                                buildJsonObject {
                                  put("type", "state")
                                  put("variable", variable)
                                },
                              )
                            },
                        )),
                  )),
            )),
      )
    }
    for ((nodeId, variable) in
      listOf("controls" to "controls.alpha", "open-button" to "button.alpha")) {
      val doc = withAlphaOn(nodeId, variable)
      assertEquals(emptyList(), compiler.problems(doc, assets.keys))
      val names =
        RcDocumentCodec.decode(compiler.compile(doc, assets, key), RcWireLimits())
          .operations
          .filterIsInstance<RcNamedVariable>()
          .map { it.name }
      assertTrue("USER:$variable" in names, "$nodeId alpha must stay live: $names")
      assertTrue(
        "USER:${HaCellSize.WIDTH_DP}" !in names,
        "$nodeId with alpha should decline overlay: $names",
      )
    }
  }

  @Test
  fun centeredStageAlignmentFillsTheCellWithoutABlankStrip() {
    val nodes = document.getValue("nodes").jsonObject
    val stage = nodes.getValue("stage").jsonObject
    val centered =
      JsonObject(
        document +
          ("nodes" to
            JsonObject(
              nodes +
                ("stage" to
                  JsonObject(
                    stage +
                      ("properties" to
                        buildJsonObject {
                          put(
                            "contentAlignment",
                            buildJsonObject {
                              put("type", "string")
                              put("value", "center")
                            },
                          )
                        }),
                  )),
            )),
      )
    assertEquals(emptyList(), compiler.problems(centered, assets.keys))
    val bytes = compiler.compile(centered, assets, key)
    val pixels = play(bytes, 360, 300, cell = true)
    for ((x, y) in
      listOf(
        1 to 1,
        pixels.width - 2 to 1,
        1 to pixels.height - 2,
        pixels.width - 2 to pixels.height - 2,
      )) {
      assertTrue(!pixels.isBackground(x, y), "centered stage left blank pixel at $x,$y")
    }
  }

  @Test
  fun theAppsFixtureIsThisCompile() {
    val bytes = compiler.compile(document, assets, key)
    val fixture = File("../app/src/test/resources/designs/garage-photo-controls.rc")
    if (System.getProperty("updateFixtures") == "true") {
      fixture.parentFile.mkdirs()
      fixture.writeBytes(bytes)
    }
    assertTrue(fixture.isFile, "no ${fixture.path}: run with -PupdateFixtures=true")
    assertTrue(
      fixture.readBytes().contentEquals(bytes),
      "${fixture.path} is stale: run with -PupdateFixtures=true",
    )
  }

  private fun play(
    bytes: ByteArray,
    w: Int,
    h: Int,
    cell: Boolean,
    extra: Map<String, RcNamedValue> = emptyMap(),
  ): Bitmap {
    val values =
      mutableStateMapOf<String, RcNamedValue>("cover.s0.is_on" to RcNamedValue.Integer(0))
    values.putAll(extra)
    if (cell) {
      values[HaCellSize.WIDTH_DP] = RcNamedValue.FloatValue(w.toFloat())
      values[HaCellSize.HEIGHT_DP] = RcNamedValue.FloatValue(h.toFloat())
    }
    val height = if (cell) h else w
    val image =
      ImageComposeScene((w * D).toInt(), (height * D).toInt(), Density(D)) {
          Box(if (cell) Modifier.size(w.dp, h.dp) else Modifier.width(w.dp)) {
            RcComposePlayer(bytes, namedValues = values)
          }
        }
        .use { scene ->
          scene.render()
          scene.render(2_000_000_000L)
        }
    return Bitmap.makeFromImage(image)
  }

  /** Nothing drawn here: the scene's clear background. */
  private fun Bitmap.isBackground(x: Int, y: Int): Boolean = Color.getA(getColor(x, y)) < 16

  private fun Bitmap.anyLight(left: Int, top: Int, right: Int, bottom: Int): Boolean {
    for (y in top.coerceAtLeast(0) until bottom.coerceAtMost(height)) {
      for (x in left.coerceAtLeast(0) until right.coerceAtMost(width)) {
        val c = getColor(x, y)
        if (Color.getR(c) > 230 && Color.getG(c) > 230 && Color.getB(c) > 230) return true
      }
    }
    return false
  }

  private companion object {
    const val D = 2f
    val PHOTO = 0xFF2E5D3A.toInt()
    val DOOR = 0xFF2B3A67.toInt()
  }
}
