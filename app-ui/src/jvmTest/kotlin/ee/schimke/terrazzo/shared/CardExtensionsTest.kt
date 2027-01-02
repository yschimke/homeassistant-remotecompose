@file:OptIn(
  ExperimentalRcCreationApi::class,
  ExperimentalRcStructuredData::class,
  ExperimentalRcPlayerApi::class,
  ExperimentalTestApi::class,
)

package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runSkikoComposeUiTest
import androidx.compose.ui.unit.Density
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.composeai.rccreation.bridge.ExperimentalRcCreationApi
import ee.schimke.composeai.rccreation.bridge.RcDocumentHost
import ee.schimke.composeai.rccreation.bridge.rcDocumentHost
import ee.schimke.composeai.rcdata.ExperimentalRcStructuredData
import ee.schimke.composeai.rcdata.RcDataEvent
import ee.schimke.composeai.rcdata.RcDataFeed
import ee.schimke.composeai.rcdata.RcJson
import ee.schimke.composeai.rcdata.RcStructuredData
import ee.schimke.composeai.rcdata.compose.RcDataExtension
import ee.schimke.composeai.rcdata.compose.RcDataSources
import ee.schimke.composeai.rcdata.creation.RcDataFeeds
import ee.schimke.composeai.rcplayer.compose.ExperimentalRcPlayerApi
import ee.schimke.composeai.rcplayer.compose.RcPlayerExtensions
import ee.schimke.composeai.rcplayer.compose.RcStreamPlayer
import ee.schimke.composeai.rcplayer.editstream.RcStreamMessage
import ee.schimke.composeai.rcplayer.editstream.RcStreamOptions
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcExtensionOperation
import ee.schimke.composeai.rcplayer.protocol.RcWireExtensions
import ee.schimke.ha.rc.components.HaAction
import java.util.Collections
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put

/**
 * One to-do card, hosted once, for players that read structured data and players that don't: each
 * says what it reads as it connects, and the host sends it that. Both follow the list and both can
 * tap it. See docs/architecture/card-player-extensions.md.
 */
val CardExtensionsTest by testSuite {
  for (reads in listOf(true, false)) {
    val player = if (reads) "a player that reads the extension" else "a player that doesn't"

    test("$player follows items added, renamed, ticked and removed") {
      hosted { home ->
        val viewer = HostedPlayer(home.host, reads)
        play(viewer) {
          shows("Shopping", "Milk", "Eggs", "Bread")
          home.show(Milk, Eggs, Tea, Bread)
          shows("Shopping", "Milk", "Eggs", "Tea", "Bread")
          home.show(Milk.copy(summary = "Oat milk"), Eggs.copy(done = true), Tea, Bread)
          shows("Shopping", "Oat milk", "Tea", "Eggs", "Bread")
          home.show(Tea)
          shows("Shopping", "Tea")
        }
        assertEquals(reads, viewer.down.any { it is RcStreamMessage.ToExtension })
        assertEquals(reads, viewer.firstDocument().any { it is RcExtensionOperation })
      }
    }

    test("a tap in $player calls the service for the item under it") {
      hosted { home ->
        play(HostedPlayer(home.host, reads)) {
          shows("Shopping", "Milk", "Eggs", "Bread")
          // The rows move after the document was made: a tap is on the item, not on its old place.
          home.show(Tea, Milk, Eggs, Bread)
          shows("Shopping", "Tea", "Milk", "Eggs", "Bread")
          onAllNodes(hasClickAction())[1].performTouchInput { click() }
          onAllNodes(hasClickAction())[3].performTouchInput { click() }
          waitUntil(timeoutMillis = 10_000) { home.calls.size == 2 }
        }
        assertEquals(
          listOf("milk" to "completed", "bread" to "needs_action"),
          home.calls.map { it.text("item") to it.text("status") },
        )
      }
    }
  }

  test("both kinds of player follow one host at the same time") {
    hosted { home ->
      val plain = HostedPlayer(home.host, reads = false)
      play(HostedPlayer(home.host, reads = true)) {
        shows("Shopping", "Milk", "Eggs", "Bread")
        play(plain) {
          shows("Shopping", "Milk", "Eggs", "Bread")
          home.show(Milk)
          shows("Shopping", "Milk")
        }
        shows("Shopping", "Milk")
      }
    }
  }

  for ((version, extended) in
    listOf(
      null to false,
      RcStructuredData.version - 1 to false,
      RcStructuredData.version to true,
      RcStructuredData.version + 1 to true,
    )) {
    test("a player with structured data version $version is sent its operations: $extended") {
      hosted { home ->
        val says = version?.let { mapOf(RcStructuredData.id to it) }.orEmpty()
        // A request that can't be answered with a list says what it reads in the call.
        val sent = runBlocking { home.host.next(held = 0, extensions = says) }
        val document = sent.filterIsInstance<RcStreamMessage.Document>().first()
        assertEquals(extended, document.operations().any { it is RcExtensionOperation })
      }
    }
  }
}

internal data class Item(val uid: String, val summary: String, val done: Boolean = false)

internal val Milk = Item("milk", "Milk")
internal val Eggs = Item("eggs", "Eggs")
internal val Tea = Item("tea", "Tea")
internal val Bread = Item("bread", "Bread", done = true)

/** [this] as `todo.get_items` answers it. */
internal fun List<Item>.toHomeAssistant(): JsonArray = buildJsonArray {
  for (item in this@toHomeAssistant) addJsonObject {
    put("uid", item.uid)
    put("summary", item.summary)
    put("status", if (item.done) "completed" else "needs_action")
  }
}

private fun HaAction.CallService.text(field: String) =
  (serviceData.getValue(field) as kotlinx.serialization.json.JsonPrimitive).content

/** The side with the home: the list, and the card that shows it. */
internal class HostedTodo(scope: CoroutineScope, items: List<Item>) {
  val calls: MutableList<HaAction.CallService> = Collections.synchronizedList(ArrayList())
  private var data: JsonElement = todoData("Shopping", items.toHomeAssistant())
  private val feeds =
    RcDataFeeds(listOf(RcDataFeed(TODO, RcJson, RcJson.parse(data.toString())))) {
      if (it is RcDataEvent.Action) todoAction("todo.shopping", it)?.let(calls::add)
    }

  val host: RcDocumentHost =
    scope.rcDocumentHost(
      EXTENSION_DISPLAY,
      options = RcStreamOptions(extensions = RcWireExtensions(RcStructuredData)),
      profile = EXTENSION_PROFILE,
      applyNotifications = false,
      extensions = listOf(feeds),
    ) {
      TodoCard()
    }

  fun show(vararg items: Item) = show(items.toList())

  fun show(items: List<Item>) {
    val next = todoData("Shopping", items.toHomeAssistant())
    feeds.change(TODO, todoChanges(data, next))
    data = next
  }
}

/** One player's connection to [host]. */
internal class HostedPlayer(host: RcDocumentHost, reads: Boolean) {
  val down: MutableList<RcStreamMessage.Downstream> = Collections.synchronizedList(ArrayList())
  val up = Channel<RcStreamMessage.Upstream>(Channel.UNLIMITED)
  val extensions =
    if (reads) RcPlayerExtensions(RcDataExtension(RcDataSources())) else RcPlayerExtensions.None
  val stream: Flow<RcStreamMessage.Downstream> =
    host.connect(up.receiveAsFlow()).onEach { down += it }

  fun firstDocument() =
    down.toList().filterIsInstance<RcStreamMessage.Document>().first().operations()
}

private fun RcStreamMessage.Document.operations() =
  RcDocumentCodec.decode(bytes, RcWireExtensions(RcStructuredData)).operations

private fun hosted(block: (HostedTodo) -> Unit) {
  val scope = CoroutineScope(Dispatchers.Default)
  try {
    block(HostedTodo(scope, listOf(Milk, Eggs, Bread)))
  } finally {
    scope.cancel()
  }
}

internal fun play(player: HostedPlayer, block: ComposeUiTest.() -> Unit) =
  runSkikoComposeUiTest(Size(400f, 800f), Density(1f)) {
    setContent {
      RcStreamPlayer(
        player.stream,
        // The host gives the card its size. A card as tall as its rows would otherwise report each
        // new height, the host would make another version for it, and a tap during that is lost.
        { if (it !is RcStreamMessage.Display) player.up.trySend(it) },
        player.extensions,
        Modifier.fillMaxWidth(),
      )
    }
    block()
  }

/** Waits until the card reads [texts]. */
internal fun ComposeUiTest.shows(vararg texts: String) {
  try {
    waitUntil(timeoutMillis = 10_000) { texts() == texts.toList() }
  } catch (_: ComposeTimeoutException) {
    assertEquals(texts.toList(), texts())
  }
}

internal fun ComposeUiTest.texts(): List<String> =
  onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text), useUnmergedTree = true)
    .fetchSemanticsNodes()
    .map { node -> node.config[SemanticsProperties.Text].joinToString("") }
    .filterNot { it.isEmpty() }
