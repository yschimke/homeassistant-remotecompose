package ee.schimke.terrazzo.wear.widget

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.terrazzo.wear.sync.warmupCards
import ee.schimke.terrazzo.wearsync.proto.CardSummary
import ee.schimke.terrazzo.wearsync.proto.PinnedCard
import ee.schimke.terrazzo.wearsync.proto.PinnedCardSet
import ee.schimke.terrazzo.wearsync.proto.PinnedSection
import ee.schimke.terrazzo.wearsync.proto.PinnedSectionSet
import ee.schimke.terrazzo.wearsync.proto.WearWidgetCardChoice
import ee.schimke.terrazzo.wearsync.proto.WearWidgetCards
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.robolectric.RuntimeEnvironment

/**
 * Which card each placed widget shows, chosen on the watch, and the cards the picker offers: the
 * ones the phone shows on the watch.
 */
val WearWidgetCardStoreTest by testSuite {
  robolectricTestSuite<WearWidgetCardStoreTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearWidgetCardStoreTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
          fun clearStore() {
            File(context.filesDir, "terrazzo/wear").deleteRecursively()
          }
        }
        .apply { clearStore() }
    } asContextForEach
      {
        test("a choice is saved read and removed per widget") {
          val store = WearWidgetCardStore(context)
          assertNull(store.read(7))
          store.write(7, WearWidgetCard("pin-kitchen", kitchen, chosenAtMs = 1))
          store.write(9, WearWidgetCard("pin-office", office, chosenAtMs = 2))
          // Another store over the same files reads them back: a widget render, or the app.
          val reread = WearWidgetCardStore(context)
          assertEquals(WearWidgetCard("pin-kitchen", kitchen, chosenAtMs = 1), reread.read(7))
          assertEquals(setOf(7, 9), reread.readAll().keys)
          // Choosing again replaces the widget's card.
          reread.write(7, WearWidgetCard("pin-office", office, chosenAtMs = 3))
          assertEquals("pin-office", store.read(7)?.cardKey)

          // The widget was removed from the watch: its card goes, the other widget's stays.
          store.remove(7)
          assertNull(store.read(7))
          assertEquals("pin-office", store.read(9)?.cardKey)

          // Signed out: none of the account's cards stay.
          store.clear()
          assertTrue(store.readAll().isEmpty())
        }

        test("reconcile forgets widgets no longer placed") {
          val store = WearWidgetCardStore(context)
          val now = 10_000_000L
          store.write(7, WearWidgetCard("pin-kitchen", kitchen, chosenAtMs = 1))
          store.write(9, WearWidgetCard("pin-office", office, chosenAtMs = 2))
          // Chosen a moment ago, before the host lists its widget: kept for the grace period.
          store.write(11, WearWidgetCard("pin-office", office, chosenAtMs = now - 1_000))

          // Widget 7 was removed while the app wasn't running, so onRemoved never ran.
          assertEquals(1, store.retainOnly(setOf(9), nowMs = now))
          assertEquals(setOf(9, 11), store.readAll().keys)

          // Once the grace period has passed, an unlisted choice goes too.
          assertEquals(
            1,
            store.retainOnly(setOf(9), nowMs = now + WearWidgetCardStore.RECENT_CHOICE_GRACE_MS),
          )
          assertEquals(setOf(9), store.readAll().keys)
        }

        test("the picker lists the pinned cards in order then the sections cards once") {
          val options = widgetCardOptions(pinned, sections)
          assertEquals(listOf(kitchen, office, boiler, door), options.map { it.card })
          assertEquals("pin-kitchen", options[0].cardKey)
          assertEquals("pin-office", options[1].cardKey)
          // Section cards are keyed by their section and config, stably across syncs.
          assertTrue(options[2].cardKey.startsWith("section:heating:"))
          assertEquals(options, widgetCardOptions(pinned.copy(), sections.copy()))
          assertEquals(options.map { it.cardKey }.distinct(), options.map { it.cardKey })
          // The same cards, in the same order, as the app warms.
          assertEquals(warmupCards(pinned, sections), options.map { it.card })

          assertTrue(widgetCardOptions(null, null).isEmpty())
          assertTrue(widgetCardOptions(PinnedCardSet(), PinnedSectionSet()).isEmpty())
        }

        test("a widget draws the phones newer copy or its own once unpinned") {
          val chosen = WearWidgetCard("pin-kitchen", kitchen)
          val renamed = kitchen.copy(title = "Kitchen lights")
          val repinned =
            PinnedCardSet(cards = listOf(PinnedCard(card = renamed, cardKey = "pin-kitchen")))
          assertEquals(renamed, currentWidgetCard(chosen, repinned, null))
          // Unpinned on the phone: the copy kept when it was chosen.
          assertEquals(kitchen, currentWidgetCard(chosen, PinnedCardSet(), PinnedSectionSet()))
          // A section card, found again by its key.
          val boilerOption = widgetCardOptions(pinned, sections).first { it.card == boiler }
          assertEquals(
            boiler,
            currentWidgetCard(WearWidgetCard(boilerOption.cardKey, CardSummary()), null, sections),
          )
        }

        test("a large widget does not offer a card that only fills a small one") {
          val clock = WidgetCardOption("pin-clock", summary("clock", "sensor.time", "Clock"))
          val forecast =
            WidgetCardOption("pin-weather", summary("weather-forecast", "weather.home", "Home"))
          val tile = WidgetCardOption("pin-kitchen", kitchen)
          val options = listOf(clock, tile, forecast)
          assertEquals(options, options.forWidget(large = false))
          assertEquals(listOf(tile), options.forWidget(large = true))
        }

        test("the phones choices for this watch are kept") {
          val store = WearWidgetCardStore(context)
          store.write(7, WearWidgetCard("pin-kitchen", kitchen, chosenAtMs = 1))
          store.write(8, WearWidgetCard("pin-door", door, chosenAtMs = 1))
          val cards =
            WearWidgetCards(
              cards =
                listOf(
                  WearWidgetCardChoice("this-watch", 7, "pin-office", office),
                  WearWidgetCardChoice("this-watch", 9, "pin-boiler", boiler),
                  // Another watch's widget 8: not this one's.
                  WearWidgetCardChoice("other-watch", 8, "pin-office", office),
                ),
              updatedAtMs = 50,
            )
          assertTrue(applyWidgetCards(store, "this-watch", cards))
          assertEquals(WearWidgetCard("pin-office", office, chosenAtMs = 50), store.read(7))
          assertEquals("pin-boiler", store.read(9)?.cardKey)
          // Not named for this watch: keeps what it has.
          assertEquals("pin-door", store.read(8)?.cardKey)
          // The same choices again change nothing.
          assertFalse(applyWidgetCards(store, "this-watch", cards.copy(updatedAtMs = 60)))
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private fun summary(type: String, entity: String, title: String = "") =
  CardSummary(
    type = type,
    title = title,
    primaryEntityId = entity,
    rawJson = """{"type":"$type","entity":"$entity"}""",
  )

private val kitchen = summary("tile", "light.kitchen", "Kitchen")

private val office = summary("tile", "light.office", "Office")

private val boiler = summary("thermostat", "climate.boiler", "Boiler")

private val door = summary("tile", "lock.front_door", "Front door")

private val pinned by lazy {
  PinnedCardSet(
    cards =
      listOf(
        PinnedCard(card = office, cardKey = "pin-office", orderIndex = 3),
        PinnedCard(card = kitchen, cardKey = "pin-kitchen", orderIndex = 0),
      ),
  )
}

private val sections by lazy {
  PinnedSectionSet(
    sections =
      listOf(
        PinnedSection(
          sectionKey = "heating",
          title = "Heating",
          // The kitchen is pinned on its own too: listed once, under its pin.
          cards = listOf(boiler, kitchen),
          orderIndex = 1,
        ),
        PinnedSection(
          sectionKey = "doors",
          title = "Doors",
          cards = listOf(door),
          orderIndex = 2,
        ),
      ),
  )
}
