package ee.schimke.terrazzo.desktop.preview

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.designs.DevicePackLibrary
import ee.schimke.ha.designs.LibraryCaptureProfile
import ee.schimke.ha.rc.CommonCaptureHost
import java.io.File
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import org.jetbrains.skia.Image

val PreviewWidgetsTest by
  testSuite(testConfig = TestConfig.testScope(isEnabled = true, timeout = 10.minutes)) {
    testFixture {
      object {
        val folder = File.createTempFile("widgets", "").apply { delete() }.apply { mkdirs() }

        fun clean() = folder.deleteRecursively().let {}

        fun file(name: String, text: String) = folder.resolve(name).apply { writeText(text) }

        fun draw(card: String, vararg extra: String): PreviewReport = runBlocking {
          val options =
            parsePreviewOptions(
              listOf(
                "--dashboard",
                file("card.json", card).path,
                "--out",
                folder.path,
                "--no-designs",
                *extra,
              ),
            )
          drawPreview(options, folder)
        }

        /**
         * A published design made into widgets as the phone and the watch make it, never captured
         * here.
         */
        fun drawDesign(designId: String): CardReport {
          val published = DevicePackLibrary.published.single { it.designId == designId }
          val bytes =
            DevicePackLibrary.capture(
                CommonCaptureHost(LibraryCaptureProfile.OPERATIONS),
                DevicePackLibrary.keys(published).first(),
                published,
              )
              .bytes
          val design = folder.resolve("design.rc").apply { writeBytes(bytes) }
          return draw(
              """{"type": "custom:remote-compose-card", "design_id": "pack:drawn",
            "card": {"type": "thermostat", "entity": "climate.hall"}}""",
              "--design",
              "pack:drawn=${design.path}",
              "--situations",
              "none",
              "--widget-sizes",
              "4x2",
            )
            .card()
        }
      }
    }
      .closeWith { clean() }
      .asContextForEach {
        test("draws a card with no home on the launcher and the watch") {
          val card =
            draw(
                """{"type": "tile", "entity": "sensor.hall_temperature"}""",
                "--situations",
                "none",
              )
              .card()
          assertContains(card.notes, "made-up state for sensor.hall_temperature")
          assertEquals(
            listOf("1x1", "2x1", "2x2", "4x1", "4x2", "4x3", "watch small", "watch large"),
            card.widgets.map { it.place },
          )
          assertEquals(setOf("app"), card.widgets.map { it.drawnBy }.toSet())
          assertEquals(emptyList(), card.widgets.flatMap { it.problems })
          val sheet =
            Image.makeFromEncoded(folder.resolve(card.widgetPictures.single()).readBytes())
          assertTrue(sheet.width <= 1800 && sheet.height <= 1800)
        }

        test("leaves out what it is told to") {
          val tile = """{"type": "tile", "entity": "light.hall"}"""
          assertEquals(emptyList(), draw(tile, "--no-widgets").card().widgets)
          assertEquals(
            listOf("2x2", "watch small", "watch large"),
            draw(tile, "--widget-sizes", "2x2", "--situations", "none").card().widgets.map {
              it.place
            },
          )
          // The watch offers no large widget for these, and nobody puts a heading on a home screen.
          val text = """{"type": "markdown", "content": "Hello"}"""
          assertTrue(draw(text).card().widgets.none { it.place == "watch large" })
          assertEquals(
            emptyList(),
            draw("""{"type": "heading", "heading": "Hall"}""").card().widgetPictures,
          )
          assertFailsWith<PreviewInputException> { draw(tile, "--widget-sizes", "9x9") }
        }

        test("draws the situations its kind of entity goes through") {
          val card =
            draw(
                """{"type": "thermostat", "entity": "climate.hall"}""",
                "--widget-sizes",
                "2x2",
              )
              .card()
          assertEquals(
            listOf("Now", "Heating", "Idle", "Off", "Unavailable", "Long name"),
            card.widgets.map { it.situation }.distinct(),
          )
        }

        test("draws the agent's own situations over the states given") {
          val states =
            file(
              "states.json",
              """{"light.hall": {"state": "off", "attributes": {"friendly_name": "Hall lamp"}}}""",
            )
          val own = file("own.json", """{"On": {"light.hall": {"state": "on"}}}""")
          val options =
            parsePreviewOptions(
              listOf(
                "--dashboard",
                file("card.json", """{"type": "tile", "entity": "light.hall"}""").path,
                "--states",
                states.path,
                "--situations",
                own.path,
                "--out",
                folder.path,
              ),
            )
          val loaded = runBlocking { loadPreview(options) }
          val (now, on) =
            situationsFor(loaded.cards.keys.single(), loaded.snapshot, options.situations)
          val lamp = on.snapshot.states.getValue("light.hall")
          assertEquals("off", now.snapshot.states.getValue("light.hall").state)
          assertEquals("on", lamp.state)
          // It says only what differs, so the name is still the home's.
          assertEquals(
            now.snapshot.states.getValue("light.hall").attributes["friendly_name"],
            lamp.attributes["friendly_name"],
          )
          assertFailsWith<PreviewInputException> { parseSituations("[]") }
        }

        /** A state the home didn't have is a mistake in the draft, so it isn't papered over. */
        test("made-up states never hide an entity the home lacks") {
          val states = file("states.json", """{"light.hall": {"state": "off"}}""")
          val card =
            draw("""{"type": "tile", "entity": "light.gone"}""", "--states", states.path).card()
          assertEquals(listOf("no state for light.gone"), card.notes)
        }

        /**
         * The thermostat widget that reached a phone half empty: a dashboard card in a taller cell.
         */
        test("finds a card that stops short of its widget") {
          val options =
            parsePreviewOptions(
              listOf(
                "--dashboard",
                file("card.json", """{"type": "tile", "entity": "light.hall"}""").path,
                "--out",
                folder.path,
              ),
            )
          val loaded = runBlocking { loadPreview(options) }
          val card = loaded.cards.values.single()
          val place = PreviewPlace.Launcher(2, 2)
          fun findings(scale: Float = 1f, refusal: String? = null) =
            findingsOf(
                place,
                WidgetDocument(card.bytes, DrawnBy.Design, scale, refusal),
                drawDocument(
                  card.bytes,
                  card.values,
                  place.widthDp,
                  place.heightDp,
                  options.look,
                  loaded.clock,
                ),
                options.look.density,
                longNames = false,
              )
              .problems
              .map { it.kind }
          assertEquals(listOf(FindingKind.StopsShort), findings())
          assertContains(findings(scale = 0.46f), FindingKind.Shrunk)
          assertContains(findings(refusal = "it has a drag control"), FindingKind.NotTheDesign)
        }

        /** It lays itself out for a launcher cell and for a watch's container. */
        test("draws a design that fills its cell whole on the phone and the watch") {
          val card = drawDesign("thermostat-controls-round")
          assertEquals(listOf("4x2", "watch small", "watch large"), card.widgets.map { it.place })
          assertEquals(setOf("design"), card.widgets.map { it.drawnBy }.toSet())
          assertEquals(emptyList(), card.widgets.flatMap { it.problems })
        }

        test("finds that the watch cuts a design with one size") {
          val card = drawDesign("thermostat-controls-skeuomorphic")
          val watch = card.widgets.single { it.place == "watch small" }
          assertContains(watch.problems.joinToString(), "text is cut through")
          assertTrue(card.widgetFindings.any { it.startsWith("part of the card is cut off") })
        }

        /**
         * The app's own cards at every launcher size and on the watch: nothing cut off or half
         * empty.
         */
        test("the app's own cards fit every widget") {
          val entities =
            """[{"entity": "sensor.hall_temperature", "name": "Hall"},
      {"entity": "sensor.hall_humidity", "name": "Damp"},
      {"entity": "light.hall", "name": "Lamp"}, {"entity": "lock.front", "name": "Door"}]"""
          val cards =
            listOf(
              """{"type": "alarm-panel", "entity": "alarm_control_panel.home"}""",
              """{"type": "button", "entity": "light.hall", "show_state": true}""",
              """{"type": "entity", "entity": "sensor.hall_temperature"}""",
              """{"type": "glance", "title": "Hall", "entities": $entities}""",
              """{"type": "humidifier", "entity": "humidifier.hall"}""",
              """{"type": "light", "entity": "light.hall"}""",
              """{"type": "markdown", "title": "Today", "content": "Bins go out tonight."}""",
              """{"type": "media-control", "entity": "media_player.hall"}""",
              """{"type": "picture-entity", "entity": "camera.drive"}""",
              """{"type": "statistic", "entity": "sensor.energy", "stat_type": "change"}""",
              """{"type": "thermostat", "entity": "climate.hall"}""",
              """{"type": "tile", "entity": "cover.garage",
          "features": [{"type": "cover-open-close"}]}""",
              """{"type": "tile", "entity": "light.hall",
          "features": [{"type": "light-brightness"}]}""",
              """{"type": "weather-forecast", "entity": "weather.home"}""",
            )
          val problems = cards.flatMap { json ->
            draw(json, "--situations", "none", "--widget-sizes", "all").card().widgets.flatMap {
              widget ->
              widget.problems.map { "$json, ${widget.place}: $it" }
            }
          }
          assertEquals(emptyList(), problems)
        }

        test("splits a row too tall for one picture") {
          val problem = Finding(FindingKind.StopsShort, "leaves most of its frame empty ".repeat(8))
          val frames =
            List(30) {
              SheetFrame("4x3", 356, 303, null, WidgetFindings(List(4) { problem }, emptyList()))
            }
          val sheets = drawSheets("A card", listOf(SheetBand("Now", frames)))
          assertTrue(sheets.size > 1)
          sheets.map { Image.makeFromEncoded(it) }.forEach { assertTrue(it.height <= 1800) }
        }
      }
  }

private fun PreviewReport.card() = views.single().cards.single()
