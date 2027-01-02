@file:OptIn(
  ExperimentalRcCreationApi::class,
  ExperimentalRcPlayerApi::class,
  ExperimentalRcStructuredData::class,
  ExperimentalRcTimeSeries::class,
  ExperimentalTestApi::class,
)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.disable
import de.infix.testBalloon.framework.core.testScope
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rccreation.bridge.ExperimentalRcCreationApi
import ee.schimke.composeai.rccreation.bridge.RcDocumentHost
import ee.schimke.composeai.rccreation.bridge.rcDocumentHost
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rcdata.ExperimentalRcStructuredData
import ee.schimke.composeai.rcdata.RcDataFeed
import ee.schimke.composeai.rcdata.RcDataFlattener
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.RcStructuredData
import ee.schimke.composeai.rcdata.compose.RcDataExtension
import ee.schimke.composeai.rcdata.compose.RcDataSources
import ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.compose.RcPlayerExtensions
import ee.schimke.composeai.rcplayer.editstream.RcStreamMessage
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireExtensions
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rctimeseries.ExperimentalRcTimeSeries
import ee.schimke.composeai.rctimeseries.RcTimePoints
import ee.schimke.composeai.rctimeseries.RcTimeSeriesExtension
import ee.schimke.composeai.rctimeseries.compose.RcTimeSeriesPlayerExtension
import ee.schimke.composeai.rctimeseries.compose.RcTimeSeriesStore
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.HistoryPoint
import ee.schimke.ha.rc.APP_CAPTURE_OPERATIONS
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.ConvertedCards
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import java.io.File
import kotlin.math.sin
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/**
 * Prints what docs/architecture/card-player-extensions.md quotes, to the file named by
 * `TERRAZZO_MEASURE_EXTENSIONS`; skipped without it.
 */
private val OUT: File? = System.getenv("TERRAZZO_MEASURE_EXTENSIONS")?.let(::File)

private fun say(text: String) = checkNotNull(OUT).appendText(text + "\n")

val CardExtensionsMeasureTest by
  testSuite(
    testConfig = if (OUT != null) TestConfig.testScope(isEnabled = false) else TestConfig.disable(),
  ) {
    for (count in listOf(5, 30)) {
      for (change in listOf("new item", "new name")) test("a to-do list of $count: $change") {
        val before = items(count)
        val after =
          if (change == "new item") before.toMutableList().also { it.add(2, Tea) }
          else before.mapIndexed { i, it -> if (i == 2) Tea.copy(uid = it.uid) else it }
        val lists = listOf(before, after)

        // Today: the converter's document again. The capture is off the main thread in the app.
        val today = lists.map { todo(it) }
        val captures = median { convert(TODO_CARD, today[it % 2]) }
        val documents = today.map { convert(TODO_CARD, it) }
        val again = frames { at, show -> show(Played(RcDocumentCodec.decode(documents[at % 2]))) }
        say(
          "todo $count, $change, today: capture ${captures.ms}, decode to frame ${again.ms}, document ${documents[1].size} B",
        )

        // The extension, and the plain document it becomes.
        val bytes = runBlocking { captureExtensionCard { TodoCard() } }
        val document = RcDocumentCodec.decode(bytes, RcWireExtensions(RcStructuredData))
        val data = lists.map { todoData("Shopping", it.toHomeAssistant()) }
        val sources = RcDataSources()
        var feed = RcDataFeed(TODO, RcJson, RcJson.parse(data[1].toString()))
        sources.apply(feed.snapshot())
        val played = Played(document, RcPlayerExtensions(RcDataExtension(sources)))
        var size = 0
        val extended = frames { at, show ->
          show(played)
          val held = feed.revision
          feed = feed.changed(todoChanges(data[(at + 1) % 2], data[at % 2]))
          val update = checkNotNull(feed.since(held))
          size = maxOf(size, update.encode().size)
          sources.apply(update)
        }
        say(
          "todo $count, $change, structured data: change to frame ${extended.ms}, document ${bytes.size} B, update $size B",
        )

        var now = RcJson.parse(data[1].toString())
        val flattener = RcDataFlattener { now }
        val flat = frames { at, show ->
          now = RcJson.parse(data[at % 2].toString())
          show(Played(flattener.flatten(document)))
        }
        say("todo $count, $change, flattened: change to frame ${flat.ms}")
      }

      test("a to-do list of $count: bytes over a stream") {
        val scope = CoroutineScope(Dispatchers.Default)
        val before = items(count)
        for (reads in listOf(true, false)) {
          val home = HostedTodo(scope, before)
          val player = HostedPlayer(home.host, reads)
          say(
            "stream $count ${if (reads) "structured data" else "flattened"}: " +
              player.bytes(before, home::show),
          )
        }
        var shown by mutableStateOf(todo(before))
        val host = scope.converterHost { shown }
        say(
          "stream $count today's converter: " +
            HostedPlayer(host, reads = false).bytes(before) { shown = todo(it) },
        )
        scope.cancel()
      }
    }

    test("one reading more in a day's history") {
      val today = List(2) { history(READINGS + it) }
      val captures = median { convert(HISTORY_CARD, today[it % 2]) }
      val documents = today.map { convert(HISTORY_CARD, it) }
      val again = frames { at, show -> show(Played(RcDocumentCodec.decode(documents[at % 2]))) }
      say(
        "history today: capture ${captures.ms}, decode to frame ${again.ms}, document ${documents[1].size} B",
      )

      val bytes = runBlocking { captureExtensionCard { HistoryCard("Hall", SENSOR) } }
      val store = RcTimeSeriesStore()
      store.append(SENSOR, RcTimePoints.of(*Array(READINGS) { time(it) to reading(it) }))
      val played =
        Played(
          RcDocumentCodec.decode(bytes, RcWireExtensions(RcTimeSeriesExtension)),
          RcPlayerExtensions(RcTimeSeriesPlayerExtension(store)),
        )
      val extended = frames { at, show ->
        show(played)
        store.append(SENSOR, time(READINGS + at), reading(READINGS + at))
      }
      say("history time series: change to frame ${extended.ms}, document ${bytes.size} B")
    }

    test("one value: a binding and structured data") {
      val bytes = convert(TILE_CARD, tile(20))
      val document = RcDocumentCodec.decode(bytes)
      val values = mutableStateMapOf<String, RcNamedValue>()
      val bound = frames { at, show ->
        show(Played(document, values = values))
        values["$SENSOR.state"] = RcNamedValue.Text("${20 + at % 2} °C")
      }
      say("value today's binding: change to frame ${bound.ms}, document ${bytes.size} B")
      // The same number of texts as a tile: a list with no items.
      val list = runBlocking { captureExtensionCard { TodoCard() } }
      val sources = RcDataSources()
      val played =
        Played(
          RcDocumentCodec.decode(list, RcWireExtensions(RcStructuredData)),
          RcPlayerExtensions(RcDataExtension(sources)),
        )
      val extended = frames { at, show ->
        show(played)
        sources.update(
          TODO,
          todoData("${20 + at % 2} °C", emptyList<Item>().toHomeAssistant())
            .toString()
            .encodeToByteArray(),
        )
      }
      say("value structured data: change to frame ${extended.ms}")
    }
  }

private class Played(
  val document: RcDocument,
  val extensions: RcPlayerExtensions = RcPlayerExtensions.None,
  val values: androidx.compose.runtime.snapshots.SnapshotStateMap<String, RcNamedValue> =
    mutableStateMapOf(),
)

private val Double.ms
  get() = "%.2f ms".format(this)

private fun median(warm: Int = 30, times: Int = 30, block: (Int) -> Unit): Double {
  val took =
    List(warm + times) { at ->
      val start = System.nanoTime()
      block(at)
      (System.nanoTime() - start) / 1e6
    }
  return took.drop(warm).sorted()[times / 2]
}

/** The time from each change until nothing is left to compose, lay out or draw. */
private fun frames(change: ComposeUiTest.(at: Int, show: (Played) -> Unit) -> Unit): Double {
  var took = 0.0
  runSkikoComposeUiTest(Size(400f, 2000f), Density(1f)) {
    var shown by mutableStateOf<Played?>(null)
    setContent {
      shown?.let {
        RcComposePlayer(
          it.document,
          it.extensions,
          Modifier.fillMaxWidth(),
          namedValues = it.values,
        )
      }
    }
    took =
      median(warm = 100, times = 60) { at ->
        runOnUiThread { change(at) { shown = it } }
        Snapshot.sendApplyNotifications()
        waitForIdle()
      }
  }
  return took
}

/** What goes to this player as it connects, and for an item renamed, ticked, added and removed. */
private fun HostedPlayer.bytes(before: List<Item>, show: (List<Item>) -> Unit): String {
  val said = ArrayList<String>()
  val known = before.map { it.summary } + Tea.summary + "Renamed"
  play(this) {
    fun settle(what: String) {
      waitForIdle()
      var last = -1
      while (last != down.size) {
        last = down.size
        Thread.sleep(150)
        Snapshot.sendApplyNotifications()
        waitForIdle()
      }
      said +=
        "$what ${down.toList().filter { it !is RcStreamMessage.Start }.sumOf { it.encode().size }}"
      down.clear()
    }
    waitUntil(timeoutMillis = 10_000) { texts().size > before.size }
    settle("first")
    var items = before
    fun step(what: String, next: List<Item>) {
      items = next
      show(next)
      Snapshot.sendApplyNotifications()
      // Today's card has captions between its items.
      val shown = next.sortedBy { it.done }.map { it.summary }
      waitUntil(timeoutMillis = 10_000) { texts().filter { it in known } == shown }
      settle(what)
    }
    step("rename", items.mapIndexed { i, it -> if (i == 1) it.copy(summary = "Renamed") else it })
    step("tick", items.mapIndexed { i, it -> if (i == 0) it.copy(done = true) else it })
    step("add", items.toMutableList().also { it.add(1, Tea) })
    step("remove", items - Tea)
  }
  return said.joinToString()
}

/** Today's converter, unchanged, as a live document. */
private fun CoroutineScope.converterHost(snapshot: () -> HaSnapshot): RcDocumentHost =
  rcDocumentHost(EXTENSION_DISPLAY, applyNotifications = false) {
    val theme = HaUberTheme.Classic
    ProvideCardRegistry(sharedConverters) {
      ProvideCardStyle(theme, theme.cardPalette(ThemeStyle.entries.first(), false), false) {
        RenderChild(TODO_CARD, snapshot(), RemoteModifier.fillMaxWidth())
      }
    }
  }

private fun convert(card: CardConfig, snapshot: HaSnapshot): ByteArray = runBlocking {
  val key =
    ConvertedCards.key(
      card,
      snapshot,
      ThemeStyle.entries.first(),
      false,
      HaUberTheme.Classic,
      sharedConverters,
    )
  ConvertedCards.capture(CommonCaptureHost(APP_CAPTURE_OPERATIONS), key, snapshot, sharedConverters)
}

private fun config(json: String) =
  Json.parseToJsonElement(json).jsonObject.let {
    CardConfig(
      it.getValue("type").let { t -> (t as kotlinx.serialization.json.JsonPrimitive).content },
      it,
    )
  }

private const val SENSOR = "sensor.hall"
private const val READINGS = 288
private val TODO_CARD = config("""{"type":"todo-list","entity":"todo.shopping"}""")
private val HISTORY_CARD = config("""{"type":"history-graph","entities":["$SENSOR"]}""")
private val TILE_CARD = config("""{"type":"tile","entity":"$SENSOR"}""")

private fun items(count: Int) = List(count) { Item("i$it", "Item number $it", done = it % 5 == 4) }

private fun todo(items: List<Item>) =
  HaSnapshot(
    states =
      mapOf(
        "todo.shopping" to
          EntityState(
            "todo.shopping",
            "${items.count { !it.done }}",
            Json.parseToJsonElement("""{"friendly_name":"Shopping"}""").jsonObject,
          ),
      ),
    listItems = mapOf("todo.shopping" to items.toHomeAssistant()),
  )

private fun tile(value: Int) =
  HaSnapshot(
    mapOf(
      SENSOR to
        EntityState(
          SENSOR,
          "$value",
          Json.parseToJsonElement(
              """{"friendly_name":"Hall","unit_of_measurement":"°C","device_class":"temperature"}""",
            )
            .jsonObject,
        ),
    ),
  )

private const val START = 1_798_800_000_000L

private fun time(at: Int) = START + at * 300_000L

private fun reading(at: Int) = 20f + 2 * sin(at / 40f)

private fun history(count: Int) =
  tile(20)
    .copy(
      history =
        mapOf(
          SENSOR to
            List(count) {
              HistoryPoint(Instant.fromEpochMilliseconds(time(it)), "${reading(it)}")
            },
        ),
    )
