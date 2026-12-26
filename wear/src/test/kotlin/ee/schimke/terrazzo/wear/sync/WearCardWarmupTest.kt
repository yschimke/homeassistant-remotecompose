package ee.schimke.terrazzo.wear.sync

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.CardDesignLibrary
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.ContainerTint
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.wear.WearWidgetFrame
import ee.schimke.terrazzo.wear.ui.WearCardLook
import ee.schimke.terrazzo.wear.ui.decodeWearCard
import ee.schimke.terrazzo.wear.ui.wearAppTemplate
import ee.schimke.terrazzo.wear.ui.wearSnapshot
import ee.schimke.terrazzo.wear.widget.forContainer
import ee.schimke.terrazzo.wear.widget.neutralTemplateCaptures
import ee.schimke.terrazzo.wear.widget.releaseWidgetTemplates
import ee.schimke.terrazzo.wear.widget.wearAppContainer
import ee.schimke.terrazzo.wear.widget.wearWidgetCardStyle
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.DashboardData
import ee.schimke.terrazzo.wearsync.proto.EntityValue
import ee.schimke.terrazzo.wearsync.proto.LiveValues
import ee.schimke.terrazzo.wearsync.proto.PinnedCard
import ee.schimke.terrazzo.wearsync.proto.PinnedCardSet
import ee.schimke.terrazzo.wearsync.proto.PinnedSection
import ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/** The pinned cards' templates are ready, and the phone's last pins kept, before the app opens. */
val WearCardWarmupTest by testSuite {
  robolectricTestSuite<WearCardWarmupTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearCardWarmupTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
          fun clearStore() {
            File(context.filesDir, "terrazzo/wear").deleteRecursively()
            CardDesignLibrary.store = null
          }
        }
        .apply { clearStore() }
    } asContextForEach
      {
        test("top level cards warm first in their list order then section cards") {
          val first = summary("tile", "light.hall")
          val second = summary("tile", "light.porch")
          val inSection = summary("tile", "switch.pump")
          val cards =
            warmupCards(
              PinnedCardSet(
                listOf(
                  PinnedCard(card = second, cardKey = "b", orderIndex = 2),
                  PinnedCard(card = first, cardKey = "a", orderIndex = 0),
                ),
              ),
              PinnedSectionSet(
                listOf(
                  PinnedSection(cards = listOf(inSection, first), sectionKey = "s", orderIndex = 1),
                ),
              ),
            )
          // A card pinned on its own and in a section is warmed once.
          assertEquals(listOf(first, second, inSection), cards)
          assertEquals(emptyList(), warmupCards(null, null))
        }

        test("changed pins and dashboards are kept and warm the cards") {
          val store = WearOfflineStore(context)
          val pinned = PinnedCardSet(listOf(PinnedCard(card = summary("tile", "light.hall"))), 7L)
          val dashboard = DashboardData(urlPath = "energy", title = "Energy")
          store.persistChanged(WearSyncPaths.PINNED, encodeProto(pinned))
          store.persistChanged(WearSyncPaths.dashboardPath("energy"), encodeProto(dashboard))
          // The service isn't woken for values; a stray one is not this function's to keep.
          store.persistChanged(WearSyncPaths.VALUES, encodeProto(LiveValues(capturedAtMs = 1L)))
          assertEquals(pinned, store.readPinned())
          assertEquals(listOf(dashboard), store.readAllDashboards())
          assertNull(store.readValues())

          // An older copy (another node's, or a late event) never replaces a newer one.
          val older = PinnedCardSet(listOf(PinnedCard(card = summary("tile", "light.old"))), 3L)
          store.persistChanged(WearSyncPaths.PINNED, encodeProto(older))
          assertEquals(pinned, store.readPinned())
          val olderDashboard = dashboard.copy(title = "Old", updatedAtMs = -1L)
          store.persistChanged(WearSyncPaths.dashboardPath("energy"), encodeProto(olderDashboard))
          assertEquals(listOf(dashboard), store.readAllDashboards())
          val newer = pinned.copy(updatedAtMs = 8L, cards = emptyList())
          store.persistChanged(WearSyncPaths.PINNED, encodeProto(newer))
          assertEquals(newer, store.readPinned())

          assertTrue(warmsOnChange(listOf(WearSyncPaths.PINNED)))
          assertTrue(warmsOnChange(listOf(WearSyncPaths.SECTIONS)))
          assertFalse(
            warmsOnChange(listOf(WearSyncPaths.SLOTS, WearSyncPaths.dashboardPath("energy"))),
          )
        }

        test("warming captures each pinned cards widget template before the app asks") {
          // A card style and domain no other test captures, so this process hasn't got its
          // template.
          val pinnedCard = summary("tile", "light.warmup_lamp", style = "console")
          val offline = WearOfflineStore(context)
          offline.writePinned(PinnedCardSet(listOf(PinnedCard(card = pinnedCard))))
          offline.writeValues(
            LiveValues(mapOf("light.warmup_lamp" to EntityValue(state = "on")), capturedAtMs = 1L),
          )
          offline.writeSettings(
            ee.schimke.terrazzo.wearsync.proto.WearSettings(themeStyle = "TerrazzoMushroom"),
          )
          val before = neutralTemplateCaptures.get()

          runBlocking { WearCardWarmup.run(context, syncFirst = false) }
          assertEquals(before + 1, neutralTemplateCaptures.get())

          // The document the app's card will ask for: the watch's default look, the card's own
          // style.
          val registry = defaultRegistry()
          val card = assertNotNull(decodeWearCard(pinnedCard.rawJson))
          val snapshot = wearSnapshot(offline.readValues()!!.values)
          val frame =
            WearWidgetFrame.forContainer(context, wearAppContainer(card, snapshot, registry))
          val document = runBlocking {
            wearAppTemplate(
              context,
              CardDesignTemplates.designCard(card, snapshot, registry),
              snapshot,
              WearCardLook(ThemeStyle.TerrazzoMushroom, "classic"),
              wearWidgetCardStyle(pinnedCard.cardStyleOverride, "classic"),
              frame,
              ContainerTint.argbFor(card, snapshot),
              registry,
            )
          }
          assertNotNull(document)
          // The app plays what the warm-up captured, without capturing again.
          assertEquals(before + 1, neutralTemplateCaptures.get())
        }

        test("warming uses the synced selected design without capturing a local fallback") {
          val offline = WearOfflineStore(context)
          val pinned = summary("tile", "light.synced_warmup")
          val card = assertNotNull(decodeWearCard(pinned.rawJson))
          val values = mapOf("light.synced_warmup" to EntityValue(state = "on"))
          offline.writePinned(PinnedCardSet(listOf(PinnedCard(card = pinned))))
          offline.writeValues(LiveValues(values, capturedAtMs = 1L))
          val key =
            assertNotNull(
              CardDesignTemplates.keyFor(
                card,
                wearSnapshot(values),
                ThemeStyle.Material3,
                dark = true,
                cardStyle = ee.schimke.ha.rc.components.HaUberTheme.byId("lcd"),
              ),
            )
          val bytes = CardDesignTemplates.capture(context, key).bytes
          val sha = ee.schimke.ha.design.Sha256.hex(bytes)
          offline.writeDesign(ee.schimke.terrazzo.wearsync.proto.WearDesignBlob(sha, bytes))
          offline.writeSlotDesigns(
            ee.schimke.terrazzo.wearsync.proto.WearSlotDesigns(
              ee.schimke.ha.design.DesignKey.WEAR_CONTAINERS.map {
                ee.schimke.terrazzo.wearsync.proto.WearSlotDesign(
                  ee.schimke.ha.design.cardFingerprint(card),
                  it,
                  sha,
                )
              },
              updatedAtMs = 1,
            ),
          )
          val before = neutralTemplateCaptures.get()
          runBlocking { WearCardWarmup.run(context, syncFirst = false) }
          assertEquals(
            before,
            neutralTemplateCaptures.get(),
            "The selected synced design is the one to warm",
          )
        }

        test("a neutral template is captured once at a time and read back from disk") {
          // A palette and style no other test captures, so this process hasn't got its template.
          val registry = defaultRegistry()
          val card = assertNotNull(decodeWearCard("""{"type":"tile","entity":"light.disk_lamp"}"""))
          val snapshot = wearSnapshot(mapOf("light.disk_lamp" to EntityValue(state = "on")))
          val frame =
            WearWidgetFrame.forContainer(context, wearAppContainer(card, snapshot, registry))
          val look = WearCardLook(ThemeStyle.TerrazzoMushroom, "nixie")
          fun template() = runBlocking {
            wearAppTemplate(
              context,
              CardDesignTemplates.designCard(card, snapshot, registry),
              snapshot,
              look,
              wearWidgetCardStyle("nixie", "classic"),
              frame,
              ContainerTint.argbFor(card, snapshot),
              registry,
            )
          }
          val before = neutralTemplateCaptures.get()

          // The warm-up and the app's first frame asking at once: one captures, the other waits for
          // it.
          val both = runBlocking {
            List(2) { async(Dispatchers.Default) { template() } }.awaitAll()
          }
          assertNotNull(both[0])
          assertEquals(before + 1, neutralTemplateCaptures.get())
          val stored = File(context.filesDir, "terrazzo/wear/neutral-templates")
          assertEquals(1, stored.walkTopDown().count { it.isFile && it.name.endsWith(".rc") })

          // Memory trimmed (or a new process): read back from disk, not captured again.
          releaseWidgetTemplates()
          assertNotNull(template())
          assertEquals(before + 1, neutralTemplateCaptures.get())
          assertTrue(stored.exists(), "trimming memory leaves the disk")
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private fun summary(type: String, entity: String, style: String = "") =
  CardSummary(
    type = type,
    primaryEntityId = entity,
    rawJson = """{"type":"$type","entity":"$entity"}""",
    cardStyleOverride = style,
  )
