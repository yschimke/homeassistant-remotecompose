package ee.schimke.terrazzo.desktop.preview

import de.infix.testBalloon.framework.core.testSuite
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image

val DashboardPreviewTest by testSuite {
  testFixture {
    object {
      val folder = File.createTempFile("preview", "").apply { delete() }.apply { mkdirs() }

      fun clean() = folder.deleteRecursively().let {}

      fun file(name: String, text: String) = folder.resolve(name).apply { writeText(text) }

      fun options(vararg extra: String) =
        parsePreviewOptions(
          listOf(
            "--dashboard",
            file("draft.json", draft).path,
            "--states",
            file("states.json", states).path,
            "--history",
            file("history.json", history).path,
            "--out",
            folder.resolve("out").path,
            // Fetches nothing.
            "--no-designs",
            *extra,
          ),
        )
    }
  }
    .closeWith { clean() }
    .asContextForEach {
      test("draws each view as the phone opens it and in full") {
        val report = runBlocking { drawPreview(options(), folder.resolve("out")) }
        val view = report.views.single()
        assertEquals("view0-home-opened.png", view.opened)
        assertTrue(view.pages.isNotEmpty())
        (view.pages + view.opened!!).forEach { name ->
          val image = Image.makeFromEncoded(folder.resolve("out/$name").readBytes())
          assertEquals(824 to 1510, image.width to image.height)
        }
        val cards = view.cards.associateBy { it.path }
        assertEquals(6, cards.size)
        // Two tiles share a row whatever columns the config asks for, as on the phone.
        val first = cards.getValue("views[0].sections[0].cards[0]")
        val second = cards.getValue("views[0].sections[0].cards[1]")
        assertEquals(first.y, second.y)
        assertTrue(second.x > first.x)
        assertTrue(first.onFirstScreen)
        // Every section is open, one under the other.
        val nextSection = cards.getValue("views[0].sections[1].cards[0]")
        assertTrue(nextSection.y > first.y)
        assertTrue(cards.getValue("views[0].sections[1].cards[1]").y > nextSection.y)
        assertEquals("placeholder", cards.getValue("views[0].sections[0].cards[2]").drawnBy)
        assertEquals(emptyList(), cards.getValue("views[0].sections[1].cards[1]").notes)
        assertEquals(
          listOf("no state for sensor.gone"),
          cards.getValue("views[0].sections[1].cards[2]").notes,
        )
      }

      test("reads one view or one card as a dashboard") {
        val card = """{"type": "vertical-stack", "cards": []}"""
        val panel = """{"type": "panel", "cards": [$card]}"""
        for (text in listOf(card, """{"cards": [$card]}""", panel)) assertEquals(
          "vertical-stack",
          parsePreviewDashboard(text).views.single().cards.single().type,
        )
        val sections = """{"type": "sections", "sections": [{"cards": [$card]}]}"""
        assertEquals(1, parsePreviewDashboard(sections).views.single().sections.size)
        assertFailsWith<PreviewInputException> { parsePreviewDashboard("""{"hello": 1}""") }
      }

      test("a wide screen keeps loose cards to a readable width") {
        val card = """{"type": "markdown", "content": "Hello"}"""
        val options =
          PreviewOptions(dashboard = file("wide.json", """{"cards": [$card]}"""), width = 1280)
        val drawn = runBlocking { drawPreview(options, folder.resolve("wide")) }
        val placed = drawn.views.single().cards.single()
        assertEquals(840, placed.width)
        assertEquals((1280 - 840) / 2, placed.x)
      }

      test("a hidden card is not on the first screen") {
        val hidden =
          """{"type": "conditional", "conditions": [{"entity": "light.hall", "state": "off"}],
        "card": {"type": "tile", "entity": "light.hall"}}"""
        val shown = """{"type": "tile", "entity": "light.hall"}"""
        val options =
          PreviewOptions(
            dashboard =
              file(
                "hidden.json",
                """{"type": "sections", "sections": [{"cards": [$hidden, $shown]}]}""",
              ),
            states = listOf(file("states.json", states)),
          )
        val cards = runBlocking {
          drawPreview(options, folder.resolve("hidden"))
        }
          .views
          .single()
          .cards
        assertEquals(listOf("hidden", "app"), cards.map { it.drawnBy })
        assertEquals(listOf(false, true), cards.map { it.onFirstScreen })
        // The phone heads even an only section, so its first screen differs from the full page.
        assertTrue(folder.resolve("hidden/view0-view-0-opened.png").isFile)
      }

      test("draws a design given as a file") {
        val tile = """{"type": "tile", "entity": "light.hall"}"""
        // Any document will do as a design: here, the one the app captures for another card.
        val document = runBlocking {
          val card = file("card.json", """{"type": "heading", "heading": "Mine"}""")
          loadPreview(PreviewOptions(dashboard = card)).cards.values.single().bytes
        }
        val design = folder.resolve("mine.rc").apply { writeBytes(document) }
        file(
          "draft.json",
          """{"type": "custom:remote-compose-card", "design_id": "user:mine", "card": $tile}""",
        )
        val draft = folder.resolve("draft.json").path
        fun drawn(vararg extra: String) = runBlocking {
          loadPreview(parsePreviewOptions(listOf("--dashboard", draft, "--out", "o", *extra)))
        }
          .cards
          .values
          .single()
          .drawnBy
        assertEquals(DrawnBy.App, drawn())
        assertEquals(DrawnBy.Design, drawn("--design", "user:mine=${design.path}"))
        assertFailsWith<PreviewInputException> { drawn("--design", "user:mine=nowhere.rc") }
      }

      test("reads states with the home's time and precision") {
        val read = parsePreviewStates(states)
        assertEquals(Instant.parse("2026-06-01T10:00:00Z"), read.clock.now())
        assertEquals("+02:00", read.clock.zone().toString())
        assertEquals(1, read.snapshot.devices.getValue("sensor.hall_temperature").displayPrecision)
        assertEquals("on", read.snapshot.states.getValue("light.hall").state)
      }

      test("a state already at its precision keeps it") {
        fun precision(state: String) =
          parsePreviewStates(
              """[{"entity_id": "sensor.a", "state": "$state", "display": "$state"}]""",
            )
            .snapshot
            .devices["sensor.a"]
            ?.displayPrecision
        assertEquals(2, precision("21.56"))
        assertEquals(0, precision("21"))
        // Never rounded: the sensor has no precision, so the app's own default applies.
        assertEquals(null, precision("21.5612345"))
      }

      test("reads Home Assistant's own state lists") {
        val list = parsePreviewStates("""[{"entity_id": "light.a", "state": "off"}]""")
        assertEquals(setOf("light.a"), list.snapshot.states.keys)
        val map = parsePreviewStates("""{"light.a": {"state": "off"}}""")
        assertEquals(setOf("light.a"), map.snapshot.states.keys)
        assertFailsWith<PreviewInputException> { parsePreviewStates("""{"hello": 1}""") }
      }

      test("several answers read as one") {
        val first =
          """{"now": "2026-06-01T12:00:00+02:00", "entities": [{"entity_id": "light.a", "state": "on"}]}"""
        val second =
          """{"now": "2026-06-01T12:00:09+02:00", "temperature_unit": "°F", "entities": [{"entity_id": "light.b", "state": "on"}]}"""
        val both = listOf(first, second).map(::parsePreviewStates).merged()
        assertEquals(setOf("light.a", "light.b"), both.snapshot.states.keys)
        assertEquals("°F", both.snapshot.temperatureUnit)
        assertEquals(Instant.parse("2026-06-01T10:00:09Z"), both.clock.now())
      }

      test("a withheld picture still counts as one") {
        val read =
          parsePreviewStates(
            """[{"entity_id": "camera.a", "state": "idle", "has_picture": true}]""",
          )
        assertEquals(
          JsonPrimitive("/withheld"),
          read.snapshot.states.getValue("camera.a").attributes["entity_picture"],
        )
      }

      test("the states template names what the cards read and no service") {
        val refs =
          dashboardRefs(
            parsePreviewDashboard(
              """{"views": [{"cards": [
            {"type": "markdown", "content": "{{ states.sensor.a.state }} {{ states('sensor.b') }}"},
            {"type": "conditional", "conditions": [{"entity": "binary_sensor.c", "state": "on"}],
             "card": {"type": "button", "tap_action": {"action": "perform-action",
               "perform_action": "light.turn_on", "target": {"entity_id": "light.d"}}}},
            {"type": "custom:x", "printer": "0123456789abcdef0123456789abcdef"}]}]}""",
            ),
          )
        assertEquals(setOf("sensor.a", "sensor.b", "binary_sensor.c", "light.d"), refs.entities)
        assertEquals(setOf("0123456789abcdef0123456789abcdef"), refs.devices)
        val templates = statesTemplates(refs, batch = 3)
        assertEquals(3, templates.size)
        assertContains(templates[0], "'light.d'")
        assertContains(templates[0], "'access_token'")
        assertContains(templates[2], "device_entities('0123456789abcdef0123456789abcdef')")
      }

      /**
       * As `get_preview_data` gives it: one file, its precision and history as Home Assistant has
       * them.
       */
      test("one file with everything draws the graph and the forecast") {
        val data =
          """{"of": {"draft_id": "d1"}, "now": "2026-06-01T12:00:00+02:00", "temperature_unit": "°F",
        "areas": {"hall": "Hall"},
        "dashboard": {"views": [{"cards": [
          {"type": "history-graph", "entities": ["sensor.hall"]},
          {"type": "weather-forecast", "entity": "weather.home"}]}]},
        "entities": [
          {"entity_id": "sensor.hall", "state": "21.4567", "precision": 1, "area_id": "hall",
           "attributes": {"unit_of_measurement": "°C"}, "last_updated": "2026-06-01T09:59:00+00:00"},
          {"entity_id": "weather.home", "state": "sunny", "attributes": {"temperature": 20}}],
        "history": {"sensor.hall": [["2026-06-01T08:00:00+00:00", "20"], ["2026-06-01T09:00:00+00:00", "21"]]},
        "forecasts": {"weather.home": {"daily": [
          {"datetime": "2026-06-01T10:00:00+00:00", "condition": "rainy", "temperature": 18, "templow": 9}]}}}"""
        val linked = file("preview-data.json", data).path
        val report = runBlocking {
          drawPreview(parsePreviewOptions(listOf("--from", linked, "--out", folder.path)), folder)
        }
        assertEquals(emptyList(), report.views.single().cards.flatMap { it.notes })

        val loaded = runBlocking {
          loadPreview(parsePreviewOptions(listOf("--from", linked, "--out", folder.path)))
        }
        assertEquals(3, loaded.snapshot.history.getValue("sensor.hall").size)
        assertEquals(1, loaded.snapshot.devices.getValue("sensor.hall").displayPrecision)
        assertEquals("°F", loaded.snapshot.temperatureUnit)
        assertEquals("Hall", loaded.snapshot.areas.getValue("hall").name)

        // The tool's own answer when called inline, as a connector wraps it; and another draft on
        // it.
        val inline = file("inline.json", """{"result": {"next": "…", "data": $data}}""").path
        val other = file("other.json", """{"type": "tile", "entity": "sensor.hall"}""").path
        val edited = runBlocking {
          loadPreview(
            parsePreviewOptions(
              listOf("--from", inline, "--dashboard", other, "--out", folder.path),
            ),
          )
        }
        assertEquals(listOf("tile"), edited.paths.keys.map { it.type })
        assertEquals("21.4567", edited.snapshot.states.getValue("sensor.hall").state)
      }

      test("a text state's history is a bar, heating in red") {
        val data =
          """{"now": "2026-06-01T12:00:00+00:00", "temperature_unit": "°C",
        "dashboard": {"views": [{"cards": [
          {"type": "history-graph", "title": "Boiler and temperatures", "hours_to_show": 48,
           "entities": ["select.boiler", "sensor.hall"]}]}]},
        "entities": [
          {"entity_id": "select.boiler", "state": "Heating", "attributes": {"friendly_name": "Boiler",
           "options": ["Idle", "Pump only", "Heating", "Off"]}},
          {"entity_id": "sensor.hall", "state": "21", "attributes": {"friendly_name": "Downstairs",
           "unit_of_measurement": "°C"}}],
        "history": {
          "select.boiler": [["2026-05-30T20:00:00+00:00", "Idle"],
            ["2026-05-31T00:00:00+00:00", "Heating"], ["2026-05-31T09:00:00+00:00", "Pump only"],
            ["2026-05-31T12:00:00+00:00", "Off"], ["2026-06-01T00:00:00+00:00", "Heating"]],
          "sensor.hall": [["2026-05-31T00:00:00+00:00", "19"], ["2026-05-31T12:00:00+00:00", "22"],
            ["2026-06-01T09:00:00+00:00", "20"]]}}"""
        val out = folder.resolve("bar")
        val linked = file("bar.json", data).path
        val page = runBlocking {
          drawPreview(parsePreviewOptions(listOf("--from", linked, "--out", out.path)), out)
        }
          .views
          .single()
          .pages
          .first()
        val image = Bitmap.makeFromImage(Image.makeFromEncoded(out.resolve(page).readBytes()))

        fun columns(color: Int) =
          (0 until image.width).filter { x ->
            (0 until image.height).any { y -> image.getColor(x, y) == color }
          }
        val red = columns(0xFFF44336.toInt())
        val yellow = columns(0xFFF4BD4A.toInt())
        // 9 of 48 hours and the last 12, then 3 hours pumping: true to time, in order.
        assertEquals(3 / 21f, yellow.size / red.size.toFloat(), 0.02f)
        assertTrue(red.first() < yellow.first() && yellow.last() < red.last())
      }

      test("says what is wrong with the options") {
        assertFailsWith<PreviewInputException> { parsePreviewOptions(listOf("--out", "x")) }
        assertFailsWith<PreviewInputException> { options("--style", "no-such-style") }
        assertFailsWith<PreviewInputException> { options("--width", "wide") }
        assertFailsWith<PreviewInputException> {
          runBlocking { loadPreview(options("--view", "9")) }
        }
      }

      test("a statistics card gets its own window of the statistics given") {
        val card =
          """{"type": "statistic", "entity": "grid:use", "period": {"calendar": {"period": "month"}}}"""
        val dashboard = parsePreviewDashboard(card)
        val clock = parsePreviewStates(states).clock
        val statistics =
          parsePreviewStatistics(
            """{"period": "day", "statistics": {"grid:use": {"unit": "kWh",
          "csv": "start,change\n2026-05-31T00:00:00+02:00,9\n2026-06-01T00:00:00+02:00,2.5\n"}}}""",
            clock.zone(),
          )
        val answer = statistics.answers(dashboard, clock).values.single()
        assertEquals(listOf(2.5), answer.buckets.getValue("grid:use").mapNotNull { it?.change })
        assertEquals("kWh", answer.info.getValue("grid:use").unit)
        assertTrue(answer.info.getValue("grid:use").counts)
        assertEquals(emptyMap(), PreviewStatistics().answers(dashboard, clock))
      }
    }
}

private val draft =
  """{"config": {"views": [{"title": "Home", "path": "home", "type": "sections", "sections": [
      {"title": "Now", "cards": [
        {"type": "tile", "entity": "sensor.hall_temperature", "grid_options": {"columns": 12}},
        {"type": "tile", "entity": "light.hall"},
        {"type": "custom:nothing-knows-this"}]},
      {"cards": [
        {"type": "heading", "heading": "Later"},
        {"type": "history-graph", "entities": ["sensor.hall_temperature"]},
        {"type": "tile", "entity": "sensor.gone"}]}]}]}}"""

/** As a connector's tool returns it: the template's JSON, as text, in `result`. */
private val states = buildJsonObject {
  put(
    "result",
    """{"now": "2026-06-01T12:00:00+02:00", "entities": [
          {"entity_id": "sensor.hall_temperature", "state": "21.4567", "display": "21.5",
           "attributes": {"friendly_name": "Hall", "unit_of_measurement": "°C"},
           "last_changed": "2026-06-01T09:00:00+00:00", "has_picture": false,
           "device": ["d1", null, "Acme", null]},
          {"entity_id": "light.hall", "state": "on", "attributes": {"friendly_name": "Hall light"}}]}""",
  )
}
  .toString()

private val history =
  """{"result": {"period": "hour", "statistics": {"sensor.hall_temperature":
      {"unit": "°C", "csv": "start,mean,min,max\n2026-06-01T09:00:00+02:00,20.5,20,21\n2026-06-01T10:00:00+02:00,21,20,22\n"}}}}"""
