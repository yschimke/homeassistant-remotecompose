package ee.schimke.terrazzo.dashboard

import androidx.test.core.app.ApplicationProvider
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.client.design.ResolvedDesigns
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignManifest
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.StoredManifest
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.terrazzo.terrazzoGraph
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

/**
 * The Security dashboard's garage card, as a submitted dashboard writes it: a Remote Compose card
 * naming a private `user:` design, around a tile with the cover's open/close buttons.
 */
val NamedDesignsTest by testSuite {
  robolectricTestSuite<NamedDesignsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class NamedDesignsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val addOnChoice =
          CardDesignChoice(
              hosted,
              ThemeStyle.Material3,
              HaUberTheme.Classic,
              token = "device-token",
            )
            .withPrivateServer("https://ha.example")
      }
    } asContextForEach
      {
        test("dashboard names its designs inside stacks too") {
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

        test("named user design plays once the sync keeps it") {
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
                DesignsById(
                  mapOf("user:garage-door-test" to listOf(DesignedBlob(key, null, bytes))),
                ),
            )
          assertNotNull(template(installed))
        }

        test("fallback says why") {
          val id = "user:garage-door-test"
          assertNull(NamedDesigns.missReason(id, true, true, Skins.Installed.Yes))
          assertTrue(
            "sign in" in NamedDesigns.missReason(id, true, false, Skins.Installed.Failed)!!,
          )
          assertTrue(
            "this account" in NamedDesigns.missReason(id, true, true, Skins.Installed.Failed)!!,
          )
          assertTrue("designs are off" in NamedDesigns.missReason(id, false, false, null)!!)
          assertTrue(
            "add-on" in
              NamedDesigns.missReason(id, true, true, Skins.Installed.Failed, viaAddOn = true)!!,
          )
        }

        test("a cancelled install is tried again and one landing does not stop the rest") {
          runTest {
            NamedDesigns.resetAttempts()
            val installed = mutableSetOf<String>()
            val started = CompletableDeferred<Unit>()
            // Leaving the dashboard mid-download cancels the install.
            val first = launch {
              NamedDesigns.installMissing(setOf("user:a"), { installed }, true, true) {
                started.complete(Unit)
                awaitCancellation()
              }
            }
            started.await()
            first.cancelAndJoin()
            assertNull(NamedDesigns.misses.value["user:a"])
            // The next visit tries it again, and goes on to the next design after one lands.
            val tried = mutableListOf<String>()
            NamedDesigns.installMissing(setOf("user:a", "user:b"), { installed }, true, true) {
              tried += it
              installed += it
              Skins.Installed.Yes
            }
            assertEquals(listOf("user:a", "user:b"), tried)
            // A real failure is an attempt: not retried in this process for the same sign-in state.
            NamedDesigns.installMissing(setOf("user:c"), { installed }, true, true) {
              Skins.Installed.Failed
            }
            NamedDesigns.installMissing(setOf("user:c"), { installed }, true, true) {
              error("retried")
            }
            assertTrue("user:c" in NamedDesigns.misses.value)
          }
        }

        test("a failed install is tried again under another server or account") {
          runTest {
            NamedDesigns.resetAttempts()
            val tried = mutableListOf<String>()
            suspend fun attempt(scope: String) =
              NamedDesigns.installMissing(setOf("user:d"), { emptySet() }, true, true, scope) {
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
        }

        test("a named library design is kept whole without installing") {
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

        // After the test above: the kept library ids last as long as the process.
        test("a missing library design is fetched by a sync that asks for it") {
          val context = ApplicationProvider.getApplicationContext<android.content.Context>()
          val prefs = context.terrazzoGraph().preferencesStore
          prefs.setDesignServerUrl(hosted)
          // One the app doesn't ship: those are always in the cache.
          val synced = mutableListOf<CardDesignChoice>()
          NamedDesigns.installAgain(context, prefs, setOf("library:not-bundled")) { synced += it }
          assertTrue("library:not-bundled" in synced.single().designIds)
        }

        test("the add on stands in for the account server with the persons token") {
          val account = assertNotNull(addOnChoice.account)
          assertEquals(hosted, account.serverUrl)
          assertEquals("device-token", account.token)
          // Not Home Assistant's add-on, so CardDesignSync.tokenFor sends the design token.
          assertEquals("", account.homeAssistant)
          assertEquals("https://ha.example", addOnChoice.homeAssistant)
          // A blank account server (only reachable by hand) is the hosted library.
          assertEquals(hosted, addOnChoice.copy(accountServerUrl = "").account?.serverUrl)
          // With no add-on there is nothing to fall back to, and a preview has no account either.
          assertNull(CardDesignChoice(hosted, ThemeStyle.Material3, HaUberTheme.Classic).account)
          assertNull(addOnChoice.withPreview("pr-1").account)
          // The account install fetches the design alone, none of the library.
          val only = account.queriesFor(setOf("user:garage-door-test"))
          assertTrue(only.isNotEmpty())
          assertTrue(only.all { it.designId == "user:garage-door-test" && it.author == null })
        }

        test("a design the add on lacks is installed from the account server") {
          runTest {
            NamedDesigns.resetAttempts()
            val installed = mutableSetOf<String>()
            val fromAccount = mutableListOf<String>()
            NamedDesigns.installMissing(
              setOf("user:garage-door-test", "pack:thermostat-controls-round"),
              { installed },
              designsOn = true,
              signedIn = true,
              fromAccount = {
                fromAccount += it
                installed += it
                Skins.Installed.Yes
              },
            ) {
              // The add-on has the device pack (it mirrors the library) but not the person's
              // design.
              if (it.startsWith("pack:")) {
                installed += it
                Skins.Installed.Yes
              } else Skins.Installed.Failed
            }
            assertEquals(listOf("user:garage-door-test"), fromAccount)
            assertEquals(
              setOf("user:garage-door-test", "pack:thermostat-controls-round"),
              installed,
            )
            assertNull(NamedDesigns.misses.value["user:garage-door-test"])
          }
        }

        test("a miss through the add on says why the account server did not have it") {
          runTest {
            NamedDesigns.resetAttempts()
            suspend fun miss(id: String, signedIn: Boolean, account: Skins.Installed): String {
              NamedDesigns.installMissing(
                setOf(id),
                { emptySet() },
                designsOn = true,
                signedIn = signedIn,
                fromAccount = { account },
              ) {
                Skins.Installed.Failed
              }
              return assertNotNull(NamedDesigns.misses.value[id])
            }
            val signedOut = miss("user:a1", signedIn = false, Skins.Installed.Failed)
            assertTrue("add-on" in signedOut && "sign in" in signedOut, signedOut)
            val notShared = miss("user:a2", signedIn = true, Skins.Installed.Failed)
            assertTrue("add-on" in notShared && "this account" in notShared, notShared)
            val unreachable = miss("user:a3", signedIn = true, Skins.Installed.Unreachable)
            assertTrue("didn't answer" in unreachable, unreachable)
          }
        }

        test("with no add on nothing falls back") {
          runTest {
            NamedDesigns.resetAttempts()
            NamedDesigns.installMissing(setOf("user:b1"), { emptySet() }, true, signedIn = true) {
              Skins.Installed.Failed
            }
            val reason = assertNotNull(NamedDesigns.misses.value["user:b1"])
            assertTrue("this account" in reason && "add-on" !in reason, reason)
            assertTrue(
              "didn't answer" in
                NamedDesigns.missReason("user:b1", true, true, Skins.Installed.Unreachable)!!,
            )
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val plain =
              CardDesignChoice(
                hosted,
                ThemeStyle.Material3,
                HaUberTheme.Classic,
                skins = setOf("user:b1"),
              )
            val resolved = ResolvedDesigns(emptyMap(), emptyMap())
            // No add-on: the dashboard reads only its own server's cache.
            assertEquals(resolved, withAccountDesigns(context, plain, resolved))
          }
        }

        test("the dashboard draws a design the account server supplied") {
          runTest {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val style = ThemeStyle.Material3
            val registry = defaultRegistry()
            val inner = NamedDesigns.selectedCard(card)
            val key =
              assertNotNull(
                CardDesignTemplates.selectedDesignKeyFor(inner, snapshot, style, false, registry),
              )
            val bytes =
              RcDocumentCodec.encode(RcDocument(RcHeader(RcVersion(1, 0, 0)), emptyList()))
            val sha = Sha256.hex(bytes)
            // What Skins.install left in the account server's own cache.
            val choice = addOnChoice.copy(skins = setOf("user:garage-door-test"))
            val account = assertNotNull(choice.account)
            val store = FileDesignStore(CardDesignSync.storeDir(context, account.serverUrl))
            store.writeBlob(sha, bytes)
            store.writeManifest(
              StoredManifest(
                DesignManifest(
                  serial = 1,
                  generatedAtEpochMs = 0,
                  expiresAtEpochMs = Long.MAX_VALUE,
                  designs =
                    listOf(
                      DesignEntry(
                        key,
                        sha,
                        bytes.size,
                        slots = 1,
                        author = "github:someone",
                        designId = "user:garage-door-test",
                      ),
                    ),
                ),
                fetchedAtEpochMs = 0,
              ),
            )
            // The add-on's cache has no entry for it.
            val designs =
              withAccountDesigns(context, choice, ResolvedDesigns(emptyMap(), emptyMap())).let {
                CardDesigns(byDesign = it.byDesign, loadedFor = choice)
              }
            assertEquals(setOf("user:garage-door-test"), designs.byDesign.ids)
            // Read again, from the snapshot this time.
            assertEquals(
              setOf("user:garage-door-test"),
              withAccountDesigns(context, choice, ResolvedDesigns(emptyMap(), emptyMap()))
                .byDesign
                .ids,
            )
            assertNotNull(
              cardTemplateFor(
                context,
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
              ),
            )
          }
        }

        test("a signed out phone reads the account linked to home assistant through it") {
          val linked = signedOut.copy(accountHome = "https://ha.example/")
          val home = assertNotNull(linked.homeAccount)
          assertEquals("https://ha.example/api/terrazzo/account-designs", home.serverUrl)
          // Home Assistant's own token goes with it (CardDesignSync.tokenFor), never a design
          // token, and it isn't taken for an add-on.
          assertEquals("https://ha.example/", home.viaHome)
          assertEquals("", home.token)
          assertEquals("", home.homeAssistant)
          assertNull(home.account)
          assertEquals(listOf(home), linked.fallbacks)
          // Only the named design is fetched from it.
          assertTrue(
            home.queriesFor(setOf("user:garage-door-test")).all {
              it.designId == "user:garage-door-test"
            },
          )
        }

        test("the linked account is only a fallback where it can be one") {
          // No link, a design token of the phone's own, designs off, another design server, a
          // preview:
          // nothing comes through Home Assistant.
          assertNull(signedOut.homeAccount)
          assertNull(
            signedOut.copy(accountHome = "https://ha.example", token = "device-token").homeAccount,
          )
          assertNull(signedOut.copy(serverUrl = "", accountHome = "https://ha.example").homeAccount)
          assertNull(
            signedOut
              .copy(
                serverUrl = "https://designs.example/designs/v1",
                accountHome = "https://ha.example",
              )
              .homeAccount,
          )
          assertNull(
            signedOut.copy(accountHome = "https://ha.example").withPreview("pr-1").homeAccount,
          )
          // Behind an add-on the person's account server is asked first, then Home Assistant's
          // link.
          val addOnSignedOut =
            signedOut
              .copy(accountHome = "https://ha.example")
              .withPrivateServer("https://ha.example")
          val fallbacks = addOnSignedOut.fallbacks
          assertEquals(2, fallbacks.size)
          assertEquals(hosted, fallbacks[0].serverUrl)
          assertEquals("https://ha.example/api/terrazzo/account-designs", fallbacks[1].serverUrl)
          // Signed in behind an add-on, the account server alone, as before.
          assertEquals(
            listOf(hosted),
            addOnChoice.copy(accountHome = "https://ha.example").fallbacks.map { it.serverUrl },
          )
        }

        test("a signed out phone installs a private design from the linked account") {
          runTest {
            NamedDesigns.resetAttempts()
            val installed = mutableSetOf<String>()
            val asked = mutableListOf<String>()
            val sources = listOf("account server", "home assistant")
            NamedDesigns.installMissing(
              setOf("user:c1"),
              { installed },
              designsOn = true,
              signedIn = false,
              fromAccount = { id ->
                NamedDesigns.installFromFirst(sources, id) { source ->
                  asked += source
                  if (source == "home assistant") {
                    installed += id
                    Skins.Installed.Yes
                  } else Skins.Installed.Failed
                }
              },
              viaAddOn = false,
              viaHome = true,
            ) {
              Skins.Installed.Failed
            }
            assertEquals(sources, asked)
            assertEquals(setOf("user:c1"), installed)
            assertNull(NamedDesigns.misses.value["user:c1"])
          }
        }

        test("a miss through the linked account says so") {
          runTest {
            NamedDesigns.resetAttempts()
            NamedDesigns.installMissing(
              setOf("user:c2"),
              { emptySet() },
              designsOn = true,
              signedIn = false,
              fromAccount = { Skins.Installed.Failed },
              viaAddOn = false,
              viaHome = true,
            ) {
              Skins.Installed.Failed
            }
            val reason = assertNotNull(NamedDesigns.misses.value["user:c2"])
            assertTrue("linked to this Home Assistant" in reason && "add-on" !in reason, reason)
            // Any source that didn't answer says so, so the reason says it is tried again.
            assertEquals(
              Skins.Installed.Unreachable,
              NamedDesigns.installFromFirst(
                listOf(Skins.Installed.Unreachable, Skins.Installed.Failed),
                "user:c3",
              ) {
                it
              },
            )
          }
        }

        test("the dashboard draws a design the linked account supplied") {
          runTest {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            val bytes =
              RcDocumentCodec.encode(RcDocument(RcHeader(RcVersion(1, 0, 0)), emptyList()))
            val sha = Sha256.hex(bytes)
            val choice =
              signedOut.copy(
                accountHome = "https://linked.example",
                skins = setOf("user:linked-test"),
              )
            val home = assertNotNull(choice.homeAccount)
            val key =
              assertNotNull(
                CardDesignTemplates.selectedDesignKeyFor(
                  NamedDesigns.selectedCard(card),
                  snapshot,
                  ThemeStyle.Material3,
                  false,
                  defaultRegistry(),
                ),
              )
            val store = FileDesignStore(CardDesignSync.storeDir(context, home.serverUrl))
            store.writeBlob(sha, bytes)
            store.writeManifest(
              StoredManifest(
                DesignManifest(
                  serial = 1,
                  generatedAtEpochMs = 0,
                  expiresAtEpochMs = Long.MAX_VALUE,
                  designs =
                    listOf(
                      DesignEntry(key, sha, bytes.size, slots = 1, designId = "user:linked-test"),
                    ),
                ),
                fetchedAtEpochMs = 0,
              ),
            )
            assertEquals(
              setOf("user:linked-test"),
              withAccountDesigns(context, choice, ResolvedDesigns(emptyMap(), emptyMap()))
                .byDesign
                .ids,
            )
            // Signed in, the phone's own server answers for it: the proxy's cache isn't read.
            assertEquals(
              emptySet(),
              withAccountDesigns(
                  context,
                  choice.copy(token = "device-token"),
                  ResolvedDesigns(emptyMap(), emptyMap()),
                )
                .byDesign
                .ids,
            )
          }
        }

        test("every install outcome reaches the logs view") {
          val logged = mutableListOf<Pair<String, String?>>()
          NamedDesigns.logSink = { id, reason -> logged += id to reason }
          try {
            NamedDesigns.record("user:logged", "user:logged isn't shared")
            NamedDesigns.record("user:logged", null)
            assertEquals(
              listOf("user:logged" to "user:logged isn't shared", "user:logged" to null),
              logged,
            )
          } finally {
            NamedDesigns.logSink = { _, _ -> }
          }
        }
      }
  })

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

private val card by lazy { CardConfig("custom:remote-compose-card", garage) }

private val snapshot by lazy {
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
}

private val hosted = "https://ha.coo.ee/designs/v1"

private val signedOut by lazy {
  CardDesignChoice(hosted, ThemeStyle.Material3, HaUberTheme.Classic)
}
