@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.capture

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.SystemHaClock
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.encodeHaAction
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.widgetsProfile
import ee.schimke.terrazzo.core.capture.CaptureArchive
import ee.schimke.terrazzo.core.capture.CaptureEvent
import ee.schimke.terrazzo.core.capture.CaptureManifest
import ee.schimke.terrazzo.core.capture.CaptureSources
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.capture.CardLook
import ee.schimke.terrazzo.core.capture.SessionRecorder
import ee.schimke.terrazzo.dashboard.CardDesignChoice
import ee.schimke.terrazzo.dashboard.CardDesigns
import ee.schimke.terrazzo.widget.WidgetNamedDesigns
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment

/**
 * Session captures replayed off the phone ([SessionReplay]), on a garage door opening in the app
 * and on the launcher, recorded here as the app records one. [SessionReplayRun] replays a real one.
 */
val SessionReplayTest by testSuite {
  robolectricTestSuite<SessionReplayTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = Application::class
        qualifiers = "w411dp-h1200dp-xxhdpi"
        shadows += setOf(ReplayClock::class)
      },
  )
}

internal class SessionReplayTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        test("a recorded door draws the same again and moves with its states") {
          val replays = SessionReplay(context, compose, garageSession()).run(ReplayRow.entries)
          assertEquals(4, replays.size)
          for (replay in replays) {
            val name = "${replay.slot} ${replay.row}"
            assertEquals(emptyList(), replay.frames.mapNotNull { it.problem }, name)
            val images = replay.frames.map { assertNotNull(it.image, name) }
            assertEquals(DOOR.size, images.size, name)
            images.zipWithNext().forEach { (a, b) ->
              assertTrue(ReplayReport.changed(a, b) > 0.005, "$name: the door didn't move")
            }
          }
          for ((slot, rows) in replays.groupBy { it.slot }) {
            rows[0].frames.zip(rows[1].frames).forEach { (recorded, rebuilt) ->
              val changed = ReplayReport.changed(recorded.image!!, rebuilt.image!!)
              assertTrue(changed < 0.001, "$slot at ${recorded.t}: rebuilt differs by $changed")
            }
          }
          val report = ReplayReport.write(replays, File("build/session-replay-test"))
          assertTrue("opening 40%" in report.readText())
        }

        test("an edited event draws a different door") {
          val dir = createTempDirectory("edited").toFile()
          val original = garageSession(dir)
          val frames =
            SessionReplay(context, compose, original).run(listOf(ReplayRow.Rebuilt), WIDGET)
          val events = dir.resolve("edited/events.jsonl")
          // The door never leaves the ground.
          events.writeText(
            events
              .readText()
              .replace(Regex(""""current_position":\d+"""), """"current_position":0"""),
          )
          val stuck = CaptureArchive.read(dir.resolve("edited"))
          val now =
            SessionReplay(context, compose, stuck)
              .run(listOf(ReplayRow.Rebuilt), WIDGET)
              .single()
              .frames
          assertEquals(0.0, ReplayReport.changed(now.first().image!!, now.last().image!!))
          assertTrue(
            ReplayReport.changed(frames.single().frames.last().image!!, now.last().image!!) > 0.05,
          )
          dir.deleteRecursively()
        }

        test("a design chosen on the phone is rebuilt though the card does not name it") {
          val session = garageSession()
          val tile = CardConfig("tile", remoteComposeInnerCard(card)!!.raw)
          val chosen =
            CaptureArchive(
              session.manifest,
              session.events.map { if (it is CaptureEvent.Card) it.copy(card = tile) else it },
              session.events
                .filterIsInstance<CaptureEvent.Card>()
                .flatMap { card -> card.designs.map { it.file } + card.document }
                .associateWith(session::file),
            )
          val (recorded, rebuilt) =
            SessionReplay(context, compose, chosen).run(ReplayRow.entries, WIDGET)
          recorded.frames.zip(rebuilt.frames).forEach { (a, b) ->
            assertTrue(ReplayReport.changed(a.image!!, b.image!!) < 0.001, "${a.t}")
          }
        }

        test("a widgets design is looked up under the palette it had on the phone") {
          val palette = ThemeStyle.entries.last()
          val session = garageSession(palette = palette)
          val (recorded, rebuilt) =
            SessionReplay(context, compose, session).run(ReplayRow.entries, WIDGET)
          recorded.frames.zip(rebuilt.frames).forEach { (a, b) ->
            assertTrue(ReplayReport.changed(a.image!!, b.image!!) < 0.001, "${a.t}")
          }
        }

        test("a widget is built at the sessions time") {
          val then = Instant.parse("2026-01-02T23:30:00Z")
          val recorded = FixedHaClock(then, TimeZone.of("Asia/Tokyo"))
          ReplayClock.at(recorded) {
            assertEquals(then, SystemHaClock.now())
            assertEquals(TimeZone.of("Asia/Tokyo"), SystemHaClock.zone())
          }
          assertTrue(SystemHaClock.now() > then)
        }

        test("a card follows the theme its phone changed to") {
          val dir = createTempDirectory("theme").toFile()
          var now = 0L
          val recorder = SessionRecorder(dir.resolve("work"), CaptureManifest(), nowMs = { now })
          for (dark in listOf(false, true)) {
            recorder.card(
              slot = "tile",
              surface = CaptureSurfaces.DASHBOARD,
              card = remoteComposeInnerCard(card)!!,
              entities = listOf(ENTITY),
              snapshot = doorAt("closed", 0),
              document = byteArrayOf(0),
              source = CaptureSources.CONVERTER,
              look =
                CardLook(
                  widthDp = DASHBOARD_W,
                  densityDpi = context.resources.displayMetrics.densityDpi,
                  dark = dark,
                  cardStyle = "classic",
                ),
            )
            now += 2_000
          }
          val session = CaptureArchive.read(recorder.finish(dir.resolve("theme.hacapture.zip")))
          val frames =
            SessionReplay(context, compose, session).run(listOf(ReplayRow.Rebuilt)).single().frames
          // Beside the card is the backdrop, so look at the card itself.
          fun middle(frame: SlotReplay.Frame) =
            assertNotNull(frame.image, frame.problem).let {
              Color.luminance(it.getPixel(it.width / 2, it.height - 30))
            }
          assertTrue(middle(frames.first()) > 0.5f, "light")
          assertTrue(middle(frames.last()) < 0.2f, "dark")
          dir.deleteRecursively()
        }

        test("the variant chosen on the phone is the one rebuilt") {
          val session = garageSession()
          val decoy = "files/decoy.rc"
          val cards = session.events.filterIsInstance<CaptureEvent.Card>()
          val chosen =
            CaptureArchive(
              session.manifest,
              session.events.map { event ->
                if (event !is CaptureEvent.Card) event
                else
                  event.copy(
                    designVariant = "photo",
                    designs =
                      event.designs.flatMap {
                        listOf(it.copy(file = decoy), it.copy(key = it.key.copy(variant = "photo")))
                      },
                  )
              },
              cards
                .flatMap { card -> card.designs.map { it.file } + card.document }
                .associateWith(session::file) + (decoy to byteArrayOf(0)),
            )
          val replays = SessionReplay(context, compose, chosen).run(ReplayRow.entries)
          for ((slot, rows) in replays.groupBy { it.slot }) {
            rows[0].frames.zip(rows[1].frames).forEach { (a, b) ->
              assertTrue(ReplayReport.changed(a.image!!, b.image!!) < 0.001, "$slot at ${a.t}")
            }
          }
        }

        test("a state that needs another design looks it up again") {
          val alarm = "alarm_control_panel.home"
          val card =
            CardConfig(
              "alarm-panel",
              Json.parseToJsonElement("""{"type":"alarm-panel","entity":"$alarm"}""").jsonObject,
            )
          fun home(state: String) = HaSnapshot(states = mapOf(alarm to EntityState(alarm, state)))
          fun key(state: String) =
            CardDesignTemplates.selectedDesignKeyFor(
              card,
              home(state),
              ThemeStyle.entries.first(),
              false,
            )
          val disarmed = assertNotNull(key("disarmed"))
          assertTrue(disarmed != key("armed_away"))
          val design =
            object {}.javaClass.getResource("/designs/garage-photo-controls.rc")!!.readBytes()
          val dir = createTempDirectory("shape").toFile()
          var now = 0L
          val recorder = SessionRecorder(dir.resolve("work"), CaptureManifest(), nowMs = { now })
          recorder.states(home("disarmed"))
          recorder.card(
            slot = "alarm",
            surface = CaptureSurfaces.DASHBOARD,
            card = card,
            entities = listOf(alarm),
            snapshot = home("disarmed"),
            document = design,
            source = CaptureSources.DESIGN,
            look =
              CardLook(
                widthDp = DASHBOARD_W,
                densityDpi = context.resources.displayMetrics.densityDpi,
                style = ThemeStyle.entries.first().name,
                cardStyle = "classic",
              ),
            designId = DESIGN,
            designs = listOf(SessionRecorder.Design(disarmed, null, design)),
          )
          now = 2_000
          // Only the state: there is no design for it, so the card draws itself.
          recorder.states(home("armed_away"))
          val session = CaptureArchive.read(recorder.finish(dir.resolve("shape.hacapture.zip")))
          val (before, after) =
            SessionReplay(context, compose, session)
              .run(listOf(ReplayRow.Rebuilt))
              .single()
              .frames
              .map { assertNotNull(it.image, it.problem) }
          assertTrue(before.height != after.height || ReplayReport.changed(before, after) > 0.05)
          dir.deleteRecursively()
        }

        test("a cards entities are all its config names") {
          val card =
            CardConfig(
              "picture-glance",
              Json.parseToJsonElement(
                  """{"type":"picture-glance","camera_image":"camera.door","entities":["light.porch"],
              "title":"{{ states('sensor.a') }} {{ states.sensor.b.state }}\nswitch.c example.org"}""",
                )
                .jsonObject,
            )
          val named = setOf("camera.door", "light.porch", "sensor.a", "sensor.b", "switch.c")
          val home =
            HaSnapshot(states = (named + "light.other").associateWith { EntityState(it, "on") })
          assertEquals(named, SessionCaptures.entities(card, home))
        }

        test("a picture is the one its address had then") {
          val url = "/api/camera_proxy/camera.door"
          val images =
            CapturedImages(
              CaptureArchive(
                CaptureManifest(),
                listOf(CaptureEvent.Image(100, url, "a"), CaptureEvent.Image(200, url, "b")),
                mapOf("a" to byteArrayOf(1), "b" to byteArrayOf(2)),
              ),
            )
          fun at(t: Long, address: String = url) =
            images.also { it.at = t }.bytes(address)?.single()?.toInt()
          assertEquals(listOf(1, 1, 2, 2), listOf(50L, 199L, 200L, 900L).map { at(it) })
          assertEquals(1, at(150, "https://home.example$url?token=new"))
        }

        test("a widget from a narrower phone is laid out at that phones width") {
          val session = garageSession(designWidth = 296)
          val (recorded, rebuilt) =
            SessionReplay(context, compose, session).run(ReplayRow.entries, WIDGET).map {
              it.frames
            }
          recorded.zip(rebuilt).forEach { (a, b) ->
            assertTrue(ReplayReport.changed(a.image!!, b.image!!) < 0.001, "${a.t}")
          }
        }

        test("a printer found by its device keeps its readings") {
          fun printer(prefix: String, progress: String) =
            listOf("print_progress" to progress, "print_status" to "running").associate {
              (name, state) ->
              "sensor.${prefix}_$name".let { it to EntityState(it, state) }
            }
          val states = printer("a1mini_sn1", "10") + printer("p2s_sn2", "80")
          val home =
            HaSnapshot(
              states = states,
              devices =
                states.keys.associateWith {
                  DeviceInfo("bambu_lab", deviceId = if ("p2s" in it) "dev-p2s" else "dev-a1")
                },
            )
          fun status(printer: String) =
            CardConfig(
              "custom:ha-bambulab-print_status-card",
              JsonObject(
                mapOf(
                  "type" to JsonPrimitive("custom:ha-bambulab-print_status-card"),
                  "printer" to JsonPrimitive(printer),
                ),
              ),
            )
          val dir = createTempDirectory("printer").toFile()
          val recorder = SessionRecorder(dir.resolve("work"), CaptureManifest())
          // As a home loads: the states first, then which device each belongs to.
          recorder.states(home.copy(devices = emptyMap()))
          for (printer in listOf("dev-p2s", "dev-a1", "dev-unknown")) {
            val card = status(printer)
            for (seen in listOf(home.copy(devices = emptyMap()), home)) {
              recorder.states(seen)
              recorder.card(
                slot = printer,
                surface = CaptureSurfaces.DASHBOARD,
                card = card,
                entities = SessionCaptures.entities(card, seen),
                snapshot = seen,
                document = byteArrayOf(0),
                source = CaptureSources.CONVERTER,
                look =
                  CardLook(
                    widthDp = DASHBOARD_W,
                    densityDpi = context.resources.displayMetrics.densityDpi,
                    cardStyle = "classic",
                  ),
              )
            }
          }
          val session = CaptureArchive.read(recorder.finish(dir.resolve("printer.hacapture.zip")))
          val (p2s, a1, unknown) =
            SessionReplay(context, compose, session).run(listOf(ReplayRow.Rebuilt)).map { replay ->
              replay.frames.last().let { assertNotNull(it.image, it.problem) }
            }
          fun differ(a: Bitmap, b: Bitmap) =
            a.height != b.height || ReplayReport.changed(a, b) > 0.0005
          assertTrue(differ(p2s, a1), "both cards show one printer")
          assertTrue(differ(p2s, unknown), "the card shows no printer")
          dir.deleteRecursively()
        }

        // UI Minimalist draws a plain tile's icon at the end, but first beside an inline feature.
        for ((inline, iconX) in listOf(false to DASHBOARD_W - 30f, true to 30f)) {
          val tile = if (inline) "a tile with an inline slider" else "a plain tile"
          test("a touch on the icon of $tile switches it and one on its name opens it") {
            val dir = createTempDirectory("tile").toFile()
            val session = lampSession(context, dir, inline, listOf(iconX, DASHBOARD_W * 0.3f))
            val (icon, name) =
              SessionReplay(context, compose, session)
                .run(listOf(ReplayRow.Rebuilt))
                .single()
                .taps
                .map { it.now }
            assertEquals(listOf<HaAction>(HaAction.Toggle(LAMP)), icon)
            assertEquals(listOf<HaAction>(HaAction.MoreInfo(LAMP)), name)
            dir.deleteRecursively()
          }
        }

        test("a graph is rebuilt with its history") {
          val sensor = "sensor.porch"
          val graph =
            CardConfig(
              "history-graph",
              Json.parseToJsonElement("""{"type":"history-graph","entities":["$sensor"]}""")
                .jsonObject,
            )
          val start = 1_800_000_000_000L
          val history =
            List(24) {
              HistoryPoint(
                Instant.fromEpochMilliseconds(start - (24 - it) * 3_600_000L),
                "${10 + it % 7}",
              )
            }
          val dir = createTempDirectory("graph").toFile()
          val recorder = SessionRecorder(dir.resolve("work"), CaptureManifest(startedAtMs = start))
          recorder.card(
            slot = "graph",
            surface = CaptureSurfaces.DASHBOARD,
            card = graph,
            entities = listOf(sensor),
            snapshot =
              HaSnapshot(
                states = mapOf(sensor to EntityState(sensor, "12")),
                history = mapOf(sensor to history),
              ),
            document = byteArrayOf(0),
            source = CaptureSources.CONVERTER,
            look =
              CardLook(
                widthDp = DASHBOARD_W,
                densityDpi = context.resources.displayMetrics.densityDpi,
                cardStyle = "classic",
              ),
            bindings = false,
          )
          val session = CaptureArchive.read(recorder.finish(dir.resolve("graph.hacapture.zip")))
          // The same card in a second place, where nothing says what its history is.
          val both =
            CaptureArchive(
              session.manifest,
              session.events +
                session.events.filterIsInstance<CaptureEvent.Card>().map {
                  it.copy(slot = "without")
                },
              session.events
                .mapNotNull {
                  (it as? CaptureEvent.Data)?.file ?: (it as? CaptureEvent.Card)?.document
                }
                .associateWith(session::file),
            )
          val (drawn, empty) =
            SessionReplay(context, compose, both).run(listOf(ReplayRow.Rebuilt)).map { replay ->
              replay.frames.last().let { assertNotNull(it.image, it.problem) }
            }
          assertTrue(
            drawn.height != empty.height || ReplayReport.changed(drawn, empty) > 0.001,
            "the graph has no history",
          )
          dir.deleteRecursively()
        }

        test("an edited document is what the recorded row plays") {
          val dir = createTempDirectory("edited").toFile()
          val cards =
            garageSession(dir).events.filterIsInstance<CaptureEvent.Card>().filter {
              it.slot in WIDGET
            }
          // The open door's document in place of the shut one's.
          dir
            .resolve("edited/${cards.last().document}")
            .copyTo(dir.resolve("edited/${cards.first().document}"), overwrite = true)
          val edited = CaptureArchive.read(dir.resolve("edited"))
          val (recorded, rebuilt) =
            SessionReplay(context, compose, edited).run(ReplayRow.entries, WIDGET).map { it.frames }
          assertEquals(0.0, ReplayReport.changed(recorded.first().image!!, recorded.last().image!!))
          assertTrue(ReplayReport.changed(rebuilt.first().image!!, rebuilt.last().image!!) > 0.05)
          dir.deleteRecursively()
        }

        test("a tap says what it does and sends nothing") {
          val session = garageSession()
          val taps =
            listOf(
              CaptureEvent.Touch(
                2_100,
                WIDGET.single(),
                CaptureEvent.Touch.TAP,
                WIDGET_W - 30f,
                40f,
              ),
              CaptureEvent.Touch(2_200, WIDGET.single(), CaptureEvent.Touch.TAP, 30f, 30f),
              CaptureEvent.Touch(
                2_300,
                dashboardSlot,
                CaptureEvent.Touch.TAP,
                DASHBOARD_W - 43f,
                110f,
              ),
            )
          val asked =
            CaptureArchive(
              session.manifest,
              (session.events + taps).sortedBy { it.t },
              session.events
                .filterIsInstance<CaptureEvent.Card>()
                .flatMap { card -> card.designs.map { it.file } + card.document }
                .associateWith(session::file),
            )
          val replays = SessionReplay(context, compose, asked).run(ReplayRow.entries)
          for (replay in replays) {
            val did =
              replay.taps.map { tap ->
                (tap.now.singleOrNull() as? HaAction.CallService)?.let { it.service to it.entityId }
              }
            val expected =
              if (replay.slot in WIDGET) listOf("open_cover" to ENTITY, null)
              else listOf("open_cover" to ENTITY)
            assertEquals(expected, did, "${replay.slot} ${replay.row}")
          }
        }
      }
  })

private const val ENTITY = "cover.garage_door_garage_door_2"

private const val DESIGN = "user:garage-door"

private const val DASHBOARD_W = 380

private const val WIDGET_W = 330

private const val WIDGET_H = 150

private val WIDGET = setOf("widget-7")

private val DOOR = listOf("closed" to 0, "opening" to 40, "opening" to 80, "open" to 100)

private val context
  get() = RuntimeEnvironment.getApplication()

// --- a garage door opening, recorded
// ------------------------------------------------------------

private val card by lazy {
  CardConfig(
    "custom:remote-compose-card",
    Json.parseToJsonElement(
        """{"type":"custom:remote-compose-card","design_id":"$DESIGN",
            |"card":{"type":"tile","entity":"$ENTITY","features":[{"type":"cover-open-close"}],
            |"features_position":"inline","icon":"mdi:garage","name":"Garage Door"}}"""
          .trimMargin(),
      )
      .jsonObject,
  )
}

private val dashboardSlot by lazy { SessionCaptures.slot(CaptureSurfaces.DASHBOARD, card) }

private fun doorAt(state: String, position: Int) =
  HaSnapshot(
    states =
      mapOf(
        ENTITY to
          EntityState(
            ENTITY,
            state,
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Garage Door"),
                "device_class" to JsonPrimitive("garage"),
                "current_position" to JsonPrimitive(position),
                "supported_features" to JsonPrimitive(15),
              ),
            ),
          ),
      ),
  )

/** A second between positions; [dir]`/edited` is left as a directory to change. */
private fun garageSession(
  dir: File = createTempDirectory("session").toFile(),
  palette: ThemeStyle = ThemeStyle.entries.first(),
  designWidth: Int = WidgetNamedDesigns.dashboardCardWidthDp(context),
): CaptureArchive {
  val style = palette
  val key =
    CardDesignTemplates.selectedDesignKeyFor(
      remoteComposeInnerCard(card)!!,
      doorAt("closed", 0),
      style,
      false,
    )!!
  val design = object {}.javaClass.getResource("/designs/garage-photo-controls.rc")!!.readBytes()
  val designs =
    CardDesigns(
      byDesign = DesignsById(mapOf(DESIGN to listOf(DesignedBlob(key, null, design)))),
      loadedFor = CardDesignChoice("", style, HaUberTheme.Classic),
    )
  val metrics = context.resources.displayMetrics
  val onDashboard = CardDesignTemplates.forDisplay(design, metrics.density, 1f)
  var now = 0L
  val recorder =
    SessionRecorder(
      dir.resolve("work"),
      CaptureManifest(startedAtMs = 1_800_000_000_000L, timeZone = "Europe/London"),
      nowMs = { now },
    )
  val look = CardLook(densityDpi = metrics.densityDpi, style = style.name, cardStyle = "classic")
  DOOR.forEachIndexed { i, (state, position) ->
    now = i * 1_000L
    val home = doorAt(state, position)
    recorder.states(home)
    recorder.card(
      slot = dashboardSlot,
      surface = CaptureSurfaces.DASHBOARD,
      card = card,
      entities = listOf(ENTITY),
      snapshot = home,
      document = onDashboard,
      source = CaptureSources.DESIGN,
      look = look.copy(widthDp = DASHBOARD_W),
      designId = DESIGN,
      designs = SessionCaptures.designs(DESIGN, designs),
    )
    val widget =
      assertIs<WidgetNamedDesigns.Result.Drawn>(
          WidgetNamedDesigns.render(
            context,
            card,
            card,
            home,
            WIDGET_W,
            WIDGET_H,
            dark = false,
            cardStyle = HaUberTheme.Classic,
            captureProfile = widgetsProfile,
            systemTheme = false,
            registry = defaultRegistry(),
            fetchImage = { null },
            designs = { designs },
            override = null,
            layoutWidthDp = designWidth,
          ),
        )
        .baked
    recorder.card(
      slot = WIDGET.single(),
      surface = CaptureSurfaces.WIDGET,
      card = card,
      entities = listOf(ENTITY),
      snapshot = home,
      document = platformWidgetDocument(widget.bytes, android16Wire = true),
      source = CaptureSources.DESIGN,
      look =
        look.copy(
          widthDp = WIDGET_W,
          heightDp = WIDGET_H,
          style = "",
          designStyle = style.name,
          designWidthDp = designWidth,
        ),
      bindings = false,
      designId = DESIGN,
      designs = SessionCaptures.designs(DESIGN, designs),
      actions = widget.actions.mapValues { Json.parseToJsonElement(encodeHaAction(it.value)) },
    )
  }
  val zip = recorder.finish(dir.resolve("session.hacapture.zip"))
  java.util.zip.ZipFile(zip).use { file ->
    file.entries().asSequence().forEach { entry ->
      dir
        .resolve("edited/${entry.name}")
        .apply { parentFile!!.mkdirs() }
        .writeBytes(file.getInputStream(entry).readBytes())
    }
  }
  return CaptureArchive.read(zip)
}

private const val LAMP = "light.lamp"

/** A light's tile in UI Minimalist, touched at each of [touches], in dp from its left. */
private fun lampSession(
  context: android.content.Context,
  dir: File,
  inline: Boolean,
  touches: List<Float>,
): CaptureArchive {
  val features =
    if (inline) ""","features_position":"inline","features":[{"type":"light-brightness"}]""" else ""
  val config = """{"type":"tile","entity":"$LAMP"$features}"""
  val attributes =
    """{"friendly_name":"Lamp","brightness":120,"supported_color_modes":["brightness"]}"""
  val home =
    HaSnapshot(
      states =
        mapOf(LAMP to EntityState(LAMP, "on", Json.parseToJsonElement(attributes).jsonObject)),
    )
  var now = 0L
  val recorder = SessionRecorder(dir.resolve("work"), CaptureManifest(), nowMs = { now })
  recorder.states(home)
  recorder.card(
    slot = "lamp",
    surface = CaptureSurfaces.DASHBOARD,
    card = CardConfig("tile", Json.parseToJsonElement(config).jsonObject),
    entities = listOf(LAMP),
    snapshot = home,
    document = byteArrayOf(0),
    source = CaptureSources.CONVERTER,
    look =
      CardLook(
        widthDp = DASHBOARD_W,
        densityDpi = context.resources.displayMetrics.densityDpi,
        cardStyle = "minimalist",
      ),
  )
  for (x in touches) {
    now += 2_000
    recorder.touch("lamp", CaptureEvent.Touch.TAP, x, 28f)
  }
  return CaptureArchive.read(recorder.finish(dir.resolve("tile.hacapture.zip")))
}
