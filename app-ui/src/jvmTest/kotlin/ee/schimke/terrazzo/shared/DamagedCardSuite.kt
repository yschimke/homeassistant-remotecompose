package ee.schimke.terrazzo.shared

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.cardDevice
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.design.cardMainEntity
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.MESSAGE_CARD_TYPE
import ee.schimke.ha.model.SectionCardGrid
import ee.schimke.ha.model.cardVisible
import ee.schimke.ha.rc.APP_CAPTURE_OPERATIONS
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.cardHasDragControls
import ee.schimke.ha.rc.cards.defaultConverters
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Every card type draws whatever kind of value each of its settings holds. Home Assistant adds
 * kinds as it goes (a card's `name` can now be an object or a list), and a hand-written dashboard
 * can hold anything: a setting a card can't read is one it draws without.
 */
val DamagedCardSuite by
  testSuite(testConfig = TestConfig.testScope(isEnabled = false)) {
    // Not the message card: it sends what it holds, so it refuses a form it can't read.
    test("every other built-in card type has a sample here") {
      assertEquals(
        defaultConverters().map { it.cardType }.toSet() - MESSAGE_CARD_TYPE - UNSUPPORTED,
        SAMPLES.map { it.type }.toSet() - UNKNOWN,
      )
    }

    // Home Assistant's structured names: https://www.home-assistant.io/dashboards/tile/
    for (name in listOf("""{"type":"entity"}""", """[{"type":"entity"},{"type":"area"}]""")) {
      for (type in listOf("tile", "button", "entity", "light")) {
        test("a $type card named $name takes its entity's own name") {
          val plain = mapOf("type" to JsonPrimitive(type), "entity" to JsonPrimitive("light.den"))
          val named = plain + ("name" to Json.parseToJsonElement(name))
          assertContentEquals(
            draw(CardConfig(type, JsonObject(plain))),
            draw(CardConfig(type, JsonObject(named))),
          )
        }
      }
    }

    for (card in SAMPLES) {
      test(card.type) {
        draw(card)
        val failures = buildList {
          for (path in card.raw.paths().filter { it.isNotEmpty() && it != listOf("type") }) {
            for (replacement in REPLACEMENTS) {
              val damaged = card.raw.replaced(path, replacement) as JsonObject
              runCatching { draw(CardConfig(card.type, damaged)) }
                .onFailure { add("${path.joinToString(".")} as $replacement: ${it.describe()}") }
            }
          }
        }
        assertTrue(failures.isEmpty(), failures.joinToString("\n", "${failures.size} failed:\n"))
      }
    }
  }

private fun Throwable.describe(): String =
  "$this\n    at " + stackTrace.firstOrNull { "schimke" in it.className }

/** All a dashboard does with [card], up to its document. */
private suspend fun draw(card: CardConfig): ByteArray {
  val registry = defaultRegistry()
  val converter = registry.get(card.type) ?: registry.get(UNSUPPORTED)!!
  cardMainEntity(card)
  cardDevice(card, HOME)
  cardFingerprint(card)
  cardVisible(card, HOME)
  cardHasDragControls(card)
  cardControls(card, HOME)
  cardServiceAction(card)
  childCards(card)
  CardDesignSlots.slotMap(card)
  CardDesignSlots.cardTitle(card)
  SectionCardGrid.size(card)
  CardDesignTemplates.primaryAction(card)
  shapeHint(card, HOME)
  templateBindings(card, HOME)
  anonymousTemplateCard(card)
  drawsConverted(card)
  namesMissingEntity(card, HOME)
  converter.naturalHeightDp(card, HOME)
  converter.gridMinCellWidthDp(card, HOME)
  converter.gridKeepsColumnWidth(card, HOME)
  converter.designProperties(card, HOME)?.let { converter.designTemplate(it) }
  converter.designDelegate(card, HOME)
  converter.designBindings(card, HOME, CLOCK)
  val key =
    ConvertedCards.key(card, HOME, ThemeStyle.entries.first(), false, STYLE, registry, CLOCK)
  ConvertedCards.bindings(key, HOME)
  return ConvertedCards.capture(HOST, key, HOME, registry)
}

/** What draws a type with no converter of its own, and such a type. */
private const val UNSUPPORTED = "__unsupported__"
private const val UNKNOWN = "custom:not-one-we-know"

private val STYLE = HaUberTheme.byId("classic")
private val CLOCK = FixedHaClock(Instant.parse("2026-01-01T12:00:00Z"))
private val HOST = CommonCaptureHost(APP_CAPTURE_OPERATIONS)

private val REPLACEMENTS: List<JsonElement> =
  listOf(
    JsonNull,
    JsonPrimitive(true),
    JsonPrimitive(-7.5),
    JsonPrimitive("text"),
    JsonArray(emptyList()),
    JsonArray(listOf(JsonNull)),
    JsonObject(mapOf("type" to JsonPrimitive("entity"))),
    JsonArray(listOf(JsonObject(mapOf("type" to JsonPrimitive("entity"))))),
  )

private fun JsonElement.paths(): List<List<String>> =
  listOf(emptyList<String>()) +
    when (this) {
      is JsonObject -> entries.flatMap { (key, value) -> value.paths().map { listOf(key) + it } }
      is JsonArray -> flatMapIndexed { i, value -> value.paths().map { listOf("$i") + it } }
      else -> emptyList()
    }

private fun JsonElement.replaced(path: List<String>, value: JsonElement): JsonElement {
  val key = path.firstOrNull() ?: return value
  return when (this) {
    is JsonObject -> JsonObject(this + (key to getValue(key).replaced(path.drop(1), value)))
    is JsonArray ->
      JsonArray(mapIndexed { i, it -> if ("$i" == key) it.replaced(path.drop(1), value) else it })
    else -> value
  }
}

private fun state(id: String, state: String, attributes: String = "{}") =
  id to EntityState(id, state, Json.parseToJsonElement(attributes).jsonObject)

private val HOME =
  HaSnapshot(
    mapOf(
      state("light.den", "on", """{"friendly_name":"Den","brightness":120}"""),
      state("sensor.t", "21.5", """{"friendly_name":"T","unit_of_measurement":"°C"}"""),
      state("cover.garage", "open", """{"device_class":"garage","current_position":40}"""),
      state(
        "climate.hall",
        "heat",
        """{"hvac_modes":["off","heat"],"current_temperature":20,"temperature":21,
        "min_temp":7,"max_temp":30}""",
      ),
      state("humidifier.den", "on", """{"humidity":50,"current_humidity":44}"""),
      state("media_player.den", "playing", """{"media_title":"Song","volume_level":0.5}"""),
      state("alarm_control_panel.home", "disarmed", """{"code_format":"number"}"""),
      state("weather.home", "sunny", """{"temperature":12,"temperature_unit":"°C"}"""),
      state("calendar.home", "off"),
      state("todo.shopping", "2"),
      state("camera.door", "idle", """{"entity_picture":"/api/camera"}"""),
      state("sensor.p1s_print_status", "running"),
      state("sensor.p1s_print_progress", "40"),
      state("person.a", "home", """{"latitude":51.5,"longitude":-0.1}"""),
    ),
    temperatureUnit = "°C",
  )

private const val ACTION =
  """"tap_action":{"action":"perform-action","perform_action":"light.toggle",
  "target":{"entity_id":"light.den"},"data":{"brightness":5}},
  "hold_action":{"action":"navigate","navigation_path":"/x"}"""
private const val COMMON =
  """"grid_options":{"columns":6,"rows":2},
  "visibility":[{"condition":"state","entity":"light.den","state":"on"}],
  "card_mod":{"style":"x"}"""
private const val ENTITIES =
  """"entities":["light.den",{"entity":"sensor.t","name":"T","icon":"mdi:home","color":"red",
  "secondary_info":"last-changed","tap_action":{"action":"toggle"}}]"""
private const val CHILD = """{"type":"tile","entity":"light.den","name":"Den"}"""

private val SAMPLES: List<CardConfig> =
  listOf(
      """{"type":"tile","entity":"cover.garage","name":"G","icon":"mdi:home","color":"red",
      "vertical":true,"hide_state":false,"show_entity_picture":true,
      "state_content":["state","last_changed"],"features_position":"bottom",
      "features":[{"type":"cover-open-close"},{"type":"cover-position"}],$ACTION,$COMMON}""",
      """{"type":"button","entity":"light.den","name":"B","icon":"mdi:home","show_name":true,
      "show_icon":true,"show_state":true,"icon_height":"40px","state_color":true,$ACTION}""",
      """{"type":"entity","entity":"sensor.t","name":"E","icon":"mdi:home","unit":"C",
      "attribute":"friendly_name","state_color":true,$ACTION}""",
      """{"type":"entities","title":"E","show_header_toggle":true,"state_color":true,$ENTITIES}""",
      """{"type":"glance","title":"G","columns":3,"show_name":true,"show_state":true,
      "show_icon":true,"state_color":true,$ENTITIES}""",
      """{"type":"heading","heading":"H","heading_style":"title","icon":"mdi:home",
      "badges":[{"type":"entity","entity":"sensor.t","name":"T","color":"red"}],$ACTION}""",
      """{"type":"markdown","title":"M","content":"# Hi {{ states('sensor.t') }}",
      "entity_id":["sensor.t"],"text_only":false}""",
      """{"type":"vertical-stack","title":"V","cards":[$CHILD]}""",
      """{"type":"horizontal-stack","title":"H","cards":[$CHILD]}""",
      """{"type":"grid","title":"G","columns":2,"square":true,"cards":[$CHILD]}""",
      """{"type":"conditional","conditions":[{"entity":"light.den","state":"on"},
      {"condition":"or","conditions":[{"condition":"numeric_state","entity":"sensor.t","above":1}]}],
      "card":$CHILD}""",
      """{"type":"map","title":"M","entities":["person.a",{"entity":"person.a","name":"A"}],
      "hours_to_show":3,"default_zoom":8,"aspect_ratio":"16:9"}""",
      """{"type":"history-graph","title":"H","hours_to_show":12,"refresh_interval":0,
      "min_y_axis":1,"show_names":true,$ENTITIES}""",
      """{"type":"gauge","entity":"sensor.t","name":"G","unit":"C","min":0,"max":40,"needle":true,
      "severity":{"green":0,"yellow":20,"red":30},"segments":[{"from":0,"color":"red"}],$ACTION}""",
      """{"type":"picture-entity","entity":"camera.door","name":"P","image":"/local/a.png",
      "camera_image":"camera.door","camera_view":"auto","show_name":true,"show_state":true,
      "state_image":{"idle":"/local/b.png"},"aspect_ratio":"16:9",$ACTION}""",
      """{"type":"weather-forecast","entity":"weather.home","name":"W","show_current":true,
      "show_forecast":true,"forecast_type":"daily","forecast_slots":4,"theme":"x",
      "secondary_info_attribute":"humidity"}""",
      """{"type":"logbook","title":"L","hours_to_show":12,"entities":["light.den"],
      "target":{"entity_id":["light.den"]}}""",
      """{"type":"thermostat","entity":"climate.hall","name":"T","show_current_as_primary":true,
      "features":[{"type":"climate-hvac-modes","hvac_modes":["off","heat"]}]}""",
      """{"type":"humidifier","entity":"humidifier.den","name":"H","features":[{"type":"x"}]}""",
      """{"type":"light","entity":"light.den","name":"L","icon":"mdi:home",$ACTION}""",
      """{"type":"clock","title":"C","clock_style":"digital","clock_size":"large",
      "time_format":"24","time_zone":"Europe/London","show_seconds":true,"date_format":["day"]}""",
      """{"type":"statistics-graph","title":"S","entities":["sensor.t",{"entity":"sensor.t",
      "name":"T"}],"days_to_show":5,"period":"day","stat_types":["mean","min"],
      "chart_type":"bar","hide_legend":true}""",
      """{"type":"alarm-panel","entity":"alarm_control_panel.home","name":"A",
      "states":["arm_home","arm_away"],"show_keypad":true}""",
      """{"type":"media-control","entity":"media_player.den","name":"M"}""",
      """{"type":"todo-list","title":"T","entity":"todo.shopping","hide_completed":true,
      "display_order":"none"}""",
      """{"type":"calendar","title":"C","initial_view":"listWeek","entities":["calendar.home"]}""",
      """{"type":"area","area":"den","name":"A","display_type":"picture","image":"/local/a.png",
      "sensor_classes":["temperature"],"alert_classes":["motion"],"features":[{"type":"x"}],
      "navigation_path":"/den","aspect_ratio":"16:9","color":"red","exclude_entities":["light.a"]}""",
      """{"type":"picture","image":"/local/a.png","name":"P","image_entity":"person.a",
      "alt_text":"alt",$ACTION}""",
      """{"type":"picture-glance","title":"P","image":"/local/a.png","entity":"light.den",
      "camera_image":"camera.door","show_state":true,$ENTITIES,$ACTION}""",
      """{"type":"picture-elements","title":"P","image":"/local/a.png","elements":[
      {"type":"state-icon","entity":"light.den","icon":"mdi:home","title":"T",
      "style":{"left":"10%","top":"20%","color":"red"},"tap_action":{"action":"toggle"}},
      {"type":"state-label","entity":"sensor.t","prefix":"p","suffix":"s","attribute":"a",
      "style":{"left":"1%","top":"2%"}},
      {"type":"image","image":"/local/b.png","style":{"left":"1%","top":"2%","width":"9%"}},
      {"type":"conditional","conditions":[{"entity":"light.den","state":"on"}],"elements":[]}]}""",
      """{"type":"statistic","entity":"sensor.t","name":"S","icon":"mdi:home","unit":"C",
      "stat_type":"mean","period":{"calendar":{"period":"day","offset":-1}}}""",
      """{"type":"sensor","entity":"sensor.t","name":"S","icon":"mdi:home","graph":"line",
      "unit":"C","detail":1,"hours_to_show":12,"limits":{"min":0,"max":9},$ACTION}""",
      """{"type":"entity-filter","entities":["light.den",{"entity":"sensor.t","name":"T",
      "state_filter":[21]}],"state_filter":["on",{"operator":">","value":2,"attribute":"a"}],
      "conditions":[{"condition":"state","state":"on"}],"show_empty":true,
      "card":{"type":"glance","title":"F"}}""",
      """{"type":"custom:remote-compose-card","card":$CHILD,"style":"classic","design":"d",
      "template":"/x","device":"d","bindings":{"a":"b"},"actions":{"a":{"action":"toggle"}}}""",
      """{"type":"iframe","url":"https://localhost","title":"I","aspect_ratio":"50%"}""",
      """{"type":"custom:ha-bambulab-ams-card","entity_prefix":"p1s","ams":"a","header":"H",
      "style":"vector","show_type":true,"show_info_bar":true,"entity":"sensor.p1s_print_status"}""",
      """{"type":"custom:ha-bambulab-spool-card","entity_prefix":"p1s","spool":"s","slot":1,
      "entity":"sensor.p1s_print_status"}""",
      """{"type":"custom:ha-bambulab-print_status-card","entity_prefix":"p1s","printer":"p",
      "style":"full","entity":"sensor.p1s_print_status"}""",
      """{"type":"custom:ha-bambulab-print_control-card","entity_prefix":"p1s","printer":"p"}""",
      """{"type":"custom:ha-bambulab-skipobject-card","entity_prefix":"p1s","printer":"p"}""",
      """{"type":"$UNKNOWN","entity":"light.den","name":"N","title":"T",$ENTITIES}""",
    )
    .map {
      val raw = Json.parseToJsonElement(it).jsonObject
      CardConfig((raw.getValue("type") as JsonPrimitive).contentOrNull.orEmpty(), raw)
    }
