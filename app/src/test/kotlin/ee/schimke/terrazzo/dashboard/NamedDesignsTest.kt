package ee.schimke.terrazzo.dashboard

import androidx.test.core.app.ApplicationProvider
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The Security dashboard's garage card, as a submitted dashboard writes it: a Remote Compose card
 * naming a private `user:` design, around a tile with the cover's open/close buttons.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NamedDesignsTest {
  private val garage =
    Json.parseToJsonElement(
        """
        |{"type":"custom:remote-compose-card","design_id":"user:garage-door-test",
        |"grid_options":{"columns":"full"},
        |"card":{"type":"tile","entity":"cover.garage_door","name":"Garage Door",
        |"icon":"mdi:garage","features":[{"type":"cover-open-close"}],
        |"features_position":"inline","tap_action":{"action":"more-info"}}}
        """
          .trimMargin(),
      )
      .jsonObject
  private val card = CardConfig("custom:remote-compose-card", garage)
  private val snapshot =
    HaSnapshot(
      states =
        mapOf(
          "cover.garage_door" to
            EntityState(
              "cover.garage_door",
              "closed",
              JsonObject(mapOf("device_class" to JsonPrimitive("garage"))),
            ),
        ),
    )

  @Test
  fun dashboardNamesItsDesignsInsideStacksToo() {
    val stack =
      CardConfig(
        "vertical-stack",
        JsonObject(
          mapOf(
            "type" to JsonPrimitive("vertical-stack"),
            "cards" to Json.parseToJsonElement("[$garage]"),
          ),
        ),
      )
    assertEquals(setOf("user:garage-door-test"), NamedDesigns.namedIn(listOf(stack)))
    assertEquals("user:garage-door-test", NamedDesigns.designId(card, null))
    // The person's own switch on this device still wins.
    assertEquals(
      "user:mine",
      NamedDesigns.designId(card, CardDesignOverride(designId = "user:mine")),
    )
    assertEquals("tile", NamedDesigns.selectedCard(card).type)
  }

  @Test
  fun namedUserDesignPlaysOnceTheSyncKeepsIt() {
    val style = ThemeStyle.Material3
    val registry = defaultRegistry()
    val inner = NamedDesigns.selectedCard(card)
    val key =
      assertNotNull(
        CardDesignTemplates.selectedDesignKeyFor(inner, snapshot, style, false, registry),
      )
    val bytes = RcDocumentCodec.encode(RcDocument(RcHeader(RcVersion(1, 0, 0)), emptyList()))
    fun template(designs: CardDesigns) =
      cardTemplateFor(
        ApplicationProvider.getApplicationContext(),
        CardDesignTemplates.designCard(card, snapshot, registry),
        snapshot,
        designs,
        style,
        false,
        registry,
        HaUberTheme.Classic,
        recordUsage = false,
        designId = NamedDesigns.designId(card, null),
        selectedCard = inner,
      )
    // Not installed yet: the card draws through its converter, buttons and all.
    assertNull(template(CardDesigns()))
    val installed =
      CardDesigns(
        byDesign =
          DesignsById(mapOf("user:garage-door-test" to listOf(DesignedBlob(key, null, bytes)))),
      )
    assertNotNull(template(installed))
  }

  @Test
  fun fallbackSaysWhy() {
    val id = "user:garage-door-test"
    assertNull(NamedDesigns.missReason(id, true, true, Skins.Installed.Yes))
    assertTrue("sign in" in NamedDesigns.missReason(id, true, false, Skins.Installed.Failed)!!)
    assertTrue("this account" in NamedDesigns.missReason(id, true, true, Skins.Installed.Failed)!!)
    assertTrue("designs are off" in NamedDesigns.missReason(id, false, false, null)!!)
    assertTrue(
      "add-on" in
        NamedDesigns.missReason(id, true, true, Skins.Installed.Failed, viaAddOn = true)!!,
    )
  }

  @Test
  fun aCancelledInstallIsTriedAgainAndOneLandingDoesNotStopTheRest() = runTest {
    NamedDesigns.resetAttempts()
    val installed = mutableSetOf<String>()
    val started = CompletableDeferred<Unit>()
    // Leaving the dashboard mid-download cancels the install.
    val first = launch {
      NamedDesigns.installMissing(setOf("user:a"), { installed }, true, true, false) {
        started.complete(Unit)
        awaitCancellation()
      }
    }
    started.await()
    first.cancelAndJoin()
    assertNull(NamedDesigns.misses.value["user:a"])
    // The next visit tries it again, and goes on to the next design after one lands.
    val tried = mutableListOf<String>()
    NamedDesigns.installMissing(setOf("user:a", "user:b"), { installed }, true, true, false) {
      tried += it
      installed += it
      Skins.Installed.Yes
    }
    assertEquals(listOf("user:a", "user:b"), tried)
    // A real failure is an attempt: not retried in this process for the same sign-in state.
    NamedDesigns.installMissing(setOf("user:c"), { installed }, true, true, false) {
      Skins.Installed.Failed
    }
    NamedDesigns.installMissing(setOf("user:c"), { installed }, true, true, false) {
      error("retried")
    }
    assertTrue("user:c" in NamedDesigns.misses.value)
  }

  @Test
  fun aFailedInstallIsTriedAgainUnderAnotherServerOrAccount() = runTest {
    NamedDesigns.resetAttempts()
    val tried = mutableListOf<String>()
    suspend fun attempt(scope: String) =
      NamedDesigns.installMissing(setOf("user:d"), { emptySet() }, true, true, false, scope) {
        tried += scope
        Skins.Installed.Failed
      }
    val addOn =
      CardDesignChoice(
        "https://ha.example/api/terrazzo/designs/designs/v1",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        homeAssistant = "https://ha.example",
      )
    val hosted =
      CardDesignChoice(
        "https://ha.coo.ee/designs/v1",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        token = "one",
      )
    attempt(NamedDesigns.attemptScope(addOn))
    attempt(NamedDesigns.attemptScope(addOn))
    attempt(NamedDesigns.attemptScope(hosted))
    attempt(NamedDesigns.attemptScope(hosted.copy(token = "two")))
    assertEquals(3, tried.size)
    assertTrue("one" !in NamedDesigns.attemptScope(hosted))
  }

  @Test
  fun aNamedLibraryDesignIsKeptWholeWithoutInstalling() {
    val context = ApplicationProvider.getApplicationContext<android.content.Context>()
    val tile =
      CardConfig(
        "custom:remote-compose-card",
        Json.parseToJsonElement(
            """
            |{"type":"custom:remote-compose-card","design_id":"library:tile",
            |"card":{"type":"tile","entity":"light.porch"}}
            """
              .trimMargin(),
          )
          .jsonObject,
      )
    val named = NamedDesigns.namedIn(listOf(tile, card))
    NamedDesigns.keepLibrary(context, named)
    // Only the library id: a `user:` id is installed as a skin, not kept here.
    assertEquals(setOf("library:tile"), NamedDesigns.libraryIds(context).value)
    assertEquals(
      setOf("library:tile"),
      context
        .getSharedPreferences("terrazzo.namedDesigns", android.content.Context.MODE_PRIVATE)
        .getStringSet("library", null),
    )
    val choice =
      CardDesignChoice(
        "https://ha.coo.ee/designs/v1",
        ThemeStyle.Material3,
        HaUberTheme.Classic,
        namedLibrary = NamedDesigns.libraryIds(context).value,
      )
    assertEquals(setOf("library:tile"), choice.designIds)
    assertTrue(choice.queries.any { it.designId == "library:tile" })
  }
}
