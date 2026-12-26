package ee.schimke.ha.designs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rcplayer.compose.composeSupportReport
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.design.adapter.AdaptedColor
import ee.schimke.ha.design.adapter.AdaptedShape
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.components.HaAction
import java.io.File
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Color
import org.jetbrains.skia.Image

/**
 * The handwritten House Plan adapter on a made-up home: what it draws of the plan, and that the
 * design follows the home live. `HOUSE_PLAN_RENDERS=<dir>` also writes its pictures.
 */
val HousePlanAdapterTest by testSuite {
  test("it draws every room, wall and opening") {
    val lines = adapted.shapes.filterIsInstance<AdaptedShape.Line>()
    assertEquals(5, adapted.shapes.count { it is AdaptedShape.Polygon })
    // Eight of the nine walls (one has no thickness), a partition, a column and seven openings.
    assertEquals(8 + 1 + 1 + 7, lines.size)
    assertEquals(3, lines.count { it.color is AdaptedColor.ByState })
  }

  for ((room, readings) in
    listOf(
      "Living room" to listOf("sensor.living_temperature", "sensor.living_humidity"),
      // Not the fridge's thermometer, the other one in the room.
      "Kitchen" to listOf("sensor.kitchen_temperature"),
      "Hall" to emptyList(),
      "Bedroom" to listOf("sensor.bedroom_climate_temperature"),
      "Bathroom" to emptyList(),
    )) {
    test("$room is labelled with $readings") {
      val label = adapted.shapes.filterIsInstance<AdaptedShape.Label>().single { it.text == room }
      assertEquals(readings, label.values.map { adapted.entities[it].entityId })
    }
  }

  for ((name, icon, entity) in
    listOf(
      Triple("Living room ceiling lamp", "mdi:lightbulb", "light.living_ceiling"),
      Triple("Floor lamp", "mdi:floor-lamp", "light.floor_lamp"),
      Triple("Television", "mdi:television", "media_player.tv"),
      Triple("Kitchen socket", "mdi:power-socket-de", "switch.kitchen_socket"),
      Triple("Boiler", "mdi:water-boiler", null),
      Triple("Front door lock", "mdi:lock", "lock.front_door"),
      Triple("Bedroom climate sensor", "mdi:thermometer", "sensor.bedroom_climate_temperature"),
      Triple("Bathroom motion", "mdi:motion-sensor", "binary_sensor.bathroom_motion"),
    )) {
    test("$name is a $icon that follows $entity") {
      val marker = markers.single { it.name == name }
      assertEquals(icon, marker.icon)
      assertEquals(entity, marker.slot?.let { adapted.entities[it].entityId })
    }
  }

  test("hidden devices and other floors are not drawn, unplaced ones are counted") {
    assertEquals(11, markers.size)
    assertEquals(mapOf("devices with no saved place" to 1, "decorations" to 1), adapted.leftOut)
  }

  test("a tap switches only lights and switches") {
    val playback = CardDesignTemplates.playback(adapted.playbackCard(), design)
    val switched =
      playback.slotTapActions.filterIsInstance<HaAction.Toggle>().map { it.entityId }.toSet()
    // House Plan also has a toggle on the lock and the blind.
    assertEquals(
      setOf(
        "light.living_ceiling",
        "light.floor_lamp",
        "switch.kitchen_socket",
        "light.kitchen_spots",
      ),
      switched,
    )
    assertTrue(HaAction.MoreInfo("lock.front_door") in playback.slotTapActions)
    assertTrue(HaAction.MoreInfo("cover.bedroom_blind") in playback.slotTapActions)
  }

  test("the design names slots, never the homes entities") {
    val text = design.decodeToString()
    for (entity in adapted.entities) assertTrue(entity.entityId !in text, entity.entityId)
    val names =
      RcDocumentCodec.decode(design, RcWireLimits())
        .operations
        .filterIsInstance<RcNamedVariable>()
        .map { it.name.removePrefix("USER:") }
    for (slot in adapted.slotIds.filter { it.startsWith("light.") }) {
      assertTrue("$slot.is_on" in names, "$slot in $names")
    }
  }

  test("the apps player draws all of it") {
    val report = RcDocumentCodec.decode(design, RcWireLimits()).composeSupportReport()
    assertTrue(report.fullyRenderable, "${report.issues.map { it.detail }.distinct()}")
  }

  for ((what, entity, state) in
    listOf(
      Triple("a light switched on", "light.floor_lamp", "on"),
      Triple("a new temperature", "sensor.living_temperature", "25.0"),
      Triple("an opened door", "binary_sensor.front_door_contact", "on"),
      Triple("a lost device", "cover.bedroom_blind", "unavailable"),
    )) {
    test("the same design shows $what") {
      val before = render(home.snapshot)
      assertContentEquals(before, render(home.snapshot))
      val after = render(home.snapshot.with(entity, state))
      assertTrue(changedPixels(before, after) > 50, "nothing changed")
    }
  }

  test("a closed window is glass and an open one red") {
    val open = Image.makeFromEncoded(render(home.snapshot))
    val closed =
      Image.makeFromEncoded(
        render(home.snapshot.with("binary_sensor.living_window_contact", "off")),
      )
    assertTrue(pixels(open) { Color.getR(it) > 200 && Color.getG(it) < 80 } > 500)
    assertEquals(0, pixels(closed) { Color.getR(it) > 200 && Color.getG(it) < 80 })
  }

  test("pictures") {
    val out = System.getenv("HOUSE_PLAN_RENDERS")?.let(::File) ?: return@test
    out.mkdirs()
    for (dark in listOf(false, true)) {
      val bytes = AdaptedCardDesigner.build(adapted, dark = dark)
      File(out, "small-${if (dark) "dark" else "light"}.png")
        .writeBytes(render(home.snapshot, bytes))
    }
  }
}

private val home = AdaptedHome.housePlan()

private val adapted =
  home.adapt(assertNotNull(AdaptedCardDesigner.checkedInAdapter("custom:houseplan-space-card")))

private val markers = adapted.shapes.filterIsInstance<AdaptedShape.Marker>()

private val design = AdaptedCardDesigner.build(adapted)

private fun render(snapshot: HaSnapshot, bytes: ByteArray = design): ByteArray {
  val card = adapted.playbackCard()
  return JvmCardPreviewRenderer().render(CardDesignTemplates.playback(card, bytes), card, snapshot)
}

private fun HaSnapshot.with(entityId: String, state: String): HaSnapshot =
  copy(states = states + (entityId to states.getValue(entityId).copy(state = state)))

private fun changedPixels(before: ByteArray, after: ByteArray): Int {
  val a = Bitmap.makeFromImage(Image.makeFromEncoded(before))
  val b = Bitmap.makeFromImage(Image.makeFromEncoded(after))
  return (0 until a.height).sumOf { y ->
    (0 until a.width).count { x -> a.getColor(x, y) != b.getColor(x, y) }
  }
}

private fun pixels(image: Image, matches: (Int) -> Boolean): Int {
  val bitmap = Bitmap.makeFromImage(image)
  return (0 until bitmap.height).sumOf { y ->
    (0 until bitmap.width).count { x -> matches(bitmap.getColor(x, y)) }
  }
}
