package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.model.HaSnapshot
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

val CardEntitiesTest by testSuite {
  test("single entity field") {
    val ids = cardEntityIds(card("""{"entity":"light.kitchen"}"""))
    assertEquals(setOf("light.kitchen"), ids)
  }

  test("ignores entity field without domain") {
    // `entity: foo` (no `.`) is HA-illegal; skip rather than emit.
    val ids = cardEntityIds(card("""{"entity":"name-not-an-id"}"""))
    assertTrue(ids.isEmpty())
  }

  test("entities array of strings") {
    val ids =
      cardEntityIds(
        card("""{"entities":["sensor.temp","sensor.humidity"]}""", type = "history-graph"),
      )
    assertEquals(setOf("sensor.temp", "sensor.humidity"), ids)
  }

  test("entities array of objects") {
    val ids =
      cardEntityIds(
        card(
          """{"entities":[{"entity":"light.bed","name":"Bed"},
                            {"entity":"switch.fan"}]}""",
          type = "entities",
        ),
      )
    assertEquals(setOf("light.bed", "switch.fan"), ids)
  }

  test("nested conditional and stack") {
    // `conditional` wraps `card`, `vertical-stack` wraps `cards`;
    // both should be walked so the inner entity surfaces.
    val ids =
      cardEntityIds(
        card(
          """{
              "conditions":[{"entity":"binary_sensor.door","state":"on"}],
              "card":{
                "type":"vertical-stack",
                "cards":[
                  {"type":"tile","entity":"light.kitchen"},
                  {"type":"sensor","entity":"sensor.temp"}
                ]
              }
            }""",
          type = "conditional",
        ),
      )
    assertEquals(setOf("binary_sensor.door", "light.kitchen", "sensor.temp"), ids)
  }

  test("snapshot bindings for known entities") {
    val snapshot =
      HaSnapshot(
        states =
          mapOf(
            "light.kitchen" to EntityState("light.kitchen", "on"),
            "sensor.temp" to EntityState("sensor.temp", "21.4"),
          ),
      )
    val bindings = cardSnapshotBindings(setOf("light.kitchen", "sensor.temp"), snapshot)
    // `.state` carries the formatted display string (matches the converters'
    // `formatState` bake), not the raw HA state — so `on` capitalises and a
    // numeric value stays as-is.
    assertEquals(
      mapOf(
        "light.kitchen.state" to "On",
        "light.kitchen.name" to "light.kitchen",
        "sensor.temp.state" to "21.4",
        "sensor.temp.name" to "sensor.temp",
      ),
      bindings.strings,
    )
    assertEquals(
      mapOf(
        "light.kitchen.is_on" to true,
        "light.kitchen.is_available" to true,
        "sensor.temp.is_on" to false,
        "sensor.temp.is_available" to true,
      ),
      bindings.booleans,
    )
    // Numeric states get a parsed float binding so gauges track the value;
    // non-numeric states (`on`) contribute none.
    assertEquals(mapOf("sensor.temp.numeric_state" to 21.4f), bindings.floats)
    // Every entity carries HA's last_changed and its offset; these have none, so both are 0.
    assertEquals(
      setOf(
        "light.kitchen.last_changed",
        "light.kitchen.last_changed_offset",
        "sensor.temp.last_changed",
        "sensor.temp.last_changed_offset",
      ),
      bindings.ints.keys,
    )
    assertTrue(bindings.ints.values.all { it == HaLiveBindings.NO_TIME })
  }

  test("snapshot bindings emit domain state int") {
    val snapshot =
      HaSnapshot(
        states =
          mapOf(
            "alarm_control_panel.home" to EntityState("alarm_control_panel.home", "armed_away"),
          ),
      )
    val bindings = cardSnapshotBindings(setOf("alarm_control_panel.home"), snapshot)
    // Alarm panels carry a domain-keyed int so the armed/disarmed chrome
    // variant flips without a re-encode.
    assertEquals(
      setOf(
        "alarm_control_panel.home.state_int",
        "alarm_control_panel.home.last_changed",
        "alarm_control_panel.home.last_changed_offset",
      ),
      bindings.ints.keys,
    )
  }

  test("snapshot bindings carry last changed as whole seconds") {
    val changed = kotlin.time.Instant.parse("2026-10-29T10:15:20.732Z")
    val snapshot =
      HaSnapshot(
        states =
          mapOf("light.kitchen" to EntityState("light.kitchen", "on", lastChanged = changed)),
      )
    val bindings = cardSnapshotBindings(setOf("light.kitchen"), snapshot)
    assertEquals(changed.epochSeconds.toInt(), bindings.ints["light.kitchen.last_changed"])
  }

  test("snapshot bindings carry the offset in force at last changed") {
    // Read in October, a June change keeps its summer offset.
    val zone = kotlinx.datetime.TimeZone.of("Europe/London")
    fun offsetAt(changed: String) =
      cardSnapshotBindings(
          setOf("light.kitchen"),
          HaSnapshot(
            states =
              mapOf(
                "light.kitchen" to
                  EntityState(
                    "light.kitchen",
                    "on",
                    lastChanged = kotlin.time.Instant.parse(changed),
                  ),
              ),
          ),
          zone,
        )
        .ints["light.kitchen.last_changed_offset"]
    assertEquals(3600, offsetAt("2026-06-30T23:30:00Z"))
    assertEquals(0, offsetAt("2026-10-29T10:15:20Z"))
  }

  test("data signature changes with state") {
    val before = HaSnapshot(states = mapOf("sensor.temp" to EntityState("sensor.temp", "21.4")))
    val after = HaSnapshot(states = mapOf("sensor.temp" to EntityState("sensor.temp", "22.0")))
    val ids = setOf("sensor.temp")
    assertTrue(cardDataSignature(ids, before) != cardDataSignature(ids, after))
    // Same snapshot → stable signature (no spurious re-encode).
    assertEquals(cardDataSignature(ids, before), cardDataSignature(ids, before))
  }

  test("snapshot bindings skip missing entities") {
    // Card references entities the snapshot doesn't carry yet
    // (e.g. cold-start, or HA hasn't reported them). Skip rather
    // than push an empty string — the document keeps its bake.
    val snapshot = HaSnapshot(states = mapOf("light.kitchen" to EntityState("light.kitchen", "on")))
    val bindings = cardSnapshotBindings(setOf("light.kitchen", "sensor.missing"), snapshot)
    assertEquals(setOf("light.kitchen.state", "light.kitchen.name"), bindings.strings.keys)
    assertEquals(setOf("light.kitchen.is_on", "light.kitchen.is_available"), bindings.booleans.keys)
  }

  test("snapshot bindings carry availability") {
    // An entity going offline (or coming back) restyles through `is_available`, like `is_on`.
    val snapshot =
      HaSnapshot(
        states =
          mapOf(
            "binary_sensor.driveway" to EntityState("binary_sensor.driveway", "unavailable"),
            "light.hall" to EntityState("light.hall", "unknown"),
            "binary_sensor.contact" to EntityState("binary_sensor.contact", "stale"),
          ),
      )
    val bindings = cardSnapshotBindings(snapshot.states.keys, snapshot)
    assertEquals(false, bindings.booleans["binary_sensor.driveway.is_available"])
    assertEquals(false, bindings.booleans["light.hall.is_available"])
    assertEquals(true, bindings.booleans["binary_sensor.contact.is_available"])
    assertEquals(false, bindings.booleans["binary_sensor.contact.is_on"])
  }

  test("empty entity set returns empty bindings") {
    val bindings = cardSnapshotBindings(emptySet(), HaSnapshot())
    assertTrue(bindings.strings.isEmpty())
    assertTrue(bindings.booleans.isEmpty())
    assertTrue(bindings.ints.isEmpty())
    assertTrue(bindings.floats.isEmpty())
  }

  test("picture entity ids top level") {
    val ids =
      cardPictureEntityIds(
        card("""{"type":"picture-entity","entity":"camera.front"}""", type = "picture-entity"),
      )
    assertEquals(setOf("camera.front"), ids)
  }

  test("picture entity ids skips non picture cards") {
    // Same `entity` key in a tile card — must not be picked up.
    val ids =
      cardPictureEntityIds(card("""{"type":"tile","entity":"camera.front"}""", type = "tile"))
    assertTrue(ids.isEmpty())
  }

  test("picture entity ids inside stack") {
    // A vertical-stack of mixed cards; only the picture-entity
    // children should surface their entities.
    val ids =
      cardPictureEntityIds(
        card(
          """{
              "type":"vertical-stack",
              "cards":[
                {"type":"tile","entity":"light.kitchen"},
                {"type":"picture-entity","entity":"camera.front"},
                {"type":"picture-entity","entity":"camera.back"}
              ]
            }""",
          type = "vertical-stack",
        ),
      )
    assertEquals(setOf("camera.front", "camera.back"), ids)
  }

  test("picture entity ids skips entities without domain") {
    // `entity:"front"` (no domain.id dot) — HA-illegal, skip.
    val ids =
      cardPictureEntityIds(
        card("""{"type":"picture-entity","entity":"front"}""", type = "picture-entity"),
      )
    assertTrue(ids.isEmpty())
  }

  test("picture signature follows only the entity picture") {
    // The bundled demo shape: camera cards nested in a grid, with keys that keep them off the
    // card-design template path.
    val grid =
      card(
        """{
            "type":"grid",
            "cards":[
              {"type":"picture-entity","entity":"camera.driveway",
               "camera_image":"camera.driveway","aspect_ratio":"16:9"},
              {"type":"tile","entity":"light.kitchen"}
            ]
          }""",
        type = "grid",
      )
    fun snapshot(picture: String?, state: String = "idle", motion: String = "off") =
      HaSnapshot(
        states =
          mapOf(
            "camera.driveway" to
              EntityState(
                "camera.driveway",
                state,
                rawConfig(
                  buildString {
                    append("""{"motion":"$motion"""")
                    if (picture != null) append(""","entity_picture":"$picture"""")
                    append('}')
                  },
                ),
              ),
            "light.kitchen" to EntityState("light.kitchen", "on"),
          ),
      )
    val frame1 = cardPictureSignature(grid, snapshot("/api/camera_proxy/camera.driveway?token=a"))
    val frame2 = cardPictureSignature(grid, snapshot("/api/camera_proxy/camera.driveway?token=b"))

    // A rotated token (or a demo camera's next frame) is a new picture, so a new document.
    assertTrue(frame1 != frame2)
    // State and unrelated attribute churn arrive as bindings: no re-encode.
    assertEquals(
      frame1,
      cardPictureSignature(
        grid,
        snapshot("/api/camera_proxy/camera.driveway?token=a", "recording", "on"),
      ),
    )
    // What a host fetches first: the camera's picture now, and any a picture card names.
    val plan = card("""{"type":"picture","image":"/local/plan.png"}""", type = "picture")
    assertEquals(setOf("/local/plan.png"), cardPictureUrls(plan, snapshot(null)))
    assertEquals(setOf("/x?token=a"), cardPictureUrls(grid, snapshot("/x?token=a")))
    // Losing the picture is a change too; a card with no picture slots has no signature.
    assertTrue(frame1 != cardPictureSignature(grid, snapshot(null)))
    assertEquals(
      "",
      cardPictureSignature(
        card("""{"type":"tile","entity":"camera.driveway"}"""),
        snapshot("/x"),
      ),
    )
  }
}

private fun rawConfig(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

private fun card(json: String, type: String = "tile"): CardConfig =
  CardConfig(type = type, raw = rawConfig(json))
