package ee.schimke.ha.rc

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.haThemeFor
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/**
 * The logbook is captured once and follows its entities through bindings alone
 * (live-card-updates.md, path 1). Its "when" is Home Assistant's `last_changed`, pushed as is
 * (`<id>.last_changed`); the document turns it into "5 min ago" against the player's clock, so it
 * must read as [formatRelativeTime] says, and move on by itself as time passes.
 */
val LogbookLiveDocumentTest by testSuite {
  robolectricTestSuite<LogbookLiveDocumentTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w420dp-h900dp-mdpi"
      },
  )
}

internal class LogbookLiveDocumentTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())

        val registry = defaultRegistry()

        var snapshot by mutableStateOf(door("off", null))

        var clock: HaClock by mutableStateOf(SystemHaClock)

        val documents = HashSet<Int>()

        fun play() {
          val theme = haThemeFor(ThemeStyle.TerrazzoHome, false)
          val cache = InMemoryCardDocumentCache()
          compose.setContent {
            CompositionLocalProvider(
              LocalCardDocumentCache provides cache,
              LocalHaClock provides clock,
            ) {
              Box(Modifier.background(Color.White).width(381.dp)) {
                CachedCardPreview(
                  cacheKey = "logbook-live",
                  profile = androidXExperimentalWrap,
                  card = card,
                  snapshot = snapshot,
                  onDocument = { documents += it.contentHashCode() },
                ) {
                  ProvideCardRegistry(registry) {
                    ProvideHaTheme(theme) {
                      RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
                    }
                  }
                }
              }
            }
          }
          compose.waitForIdle()
        }

        /** The texts and content descriptions of every node the player shows. */
        fun texts(): List<String> {
          val root = compose.onRoot(useUnmergedTree = true).fetchSemanticsNode()
          return generateSequence(listOf(root)) { level ->
              level.flatMap(SemanticsNode::children).ifEmpty { null }
            }
            .flatten()
            .flatMap {
              it.config.getOrNull(SemanticsProperties.Text).orEmpty().map { t -> t.text } +
                it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            }
            .toList()
        }
      }
    } asContextForEach
      {
        test("every age reads as home assistant says without re encoding") {
          assertNull(
            registry.cardDataSignature(card, snapshot),
            "a logbook has no re-encode signature",
          )
          play()
          val zone = TimeZone.currentSystemDefault()
          for ((i, age) in ages.withIndex()) {
            // The message changes too: `<id>.state` follows the entity in the same document.
            val state = if (i % 2 == 0) "on" else "off"
            val now = Clock.System.now()
            snapshot = door(state, now - age)
            compose.waitForIdle()
            val expected = formatRelativeTime(now - age, now, zone)
            val shown = texts()
            assertTrue(expected in shown, "$age reads $expected: $shown")
            assertTrue(
              (if (state == "on") "Open" else "Closed") in shown,
              "message for $state: $shown",
            )
          }
          assertEquals(1, documents.size, "one document for every age and state")
        }

        test("the label moves on with the players clock alone") {
          // The player reads the time itself: moving its clock on (here a frozen one, swapped)
          // moves the label on, with nothing pushed and no new document.
          val start = Instant.parse("2026-10-29T10:15:20Z")
          clock = FixedHaClock(start)
          snapshot = door("on", start - 42.seconds)
          play()
          assertTrue("just now" in texts(), texts().toString())
          clock = FixedHaClock(start + 10.seconds)
          compose.waitForIdle()
          assertTrue("1 min ago" in texts(), "the label moved on: ${texts()}")
          clock = FixedHaClock(start + 3.hours)
          compose.waitForIdle()
          assertTrue("3 h ago" in texts(), "and on again: ${texts()}")
          assertEquals(1, documents.size, "one document throughout")
        }

        test("an old change is dated with the offset in force then") {
          // 23:30 UTC on 30 June is 00:30 on 1 July in London (BST); viewed in October, after the
          // clocks went back, the player's own offset (GMT) would put it on 30 June.
          val zone = TimeZone.of("Europe/London")
          clock = FixedHaClock(Instant.parse("2026-10-29T12:00:00Z"), zone)
          snapshot = door("on", null)
          play()
          snapshot = door("on", Instant.parse("2026-06-30T23:30:00Z"))
          compose.waitForIdle()
          assertTrue("1 Jul 2026" in texts(), "dated in BST, as pushed: ${texts()}")
          snapshot = door("on", Instant.parse("2026-01-15T23:30:00Z"))
          compose.waitForIdle()
          assertTrue("15 Jan 2026" in texts(), "dated in GMT: ${texts()}")
          assertEquals(1, documents.size, "one document throughout")
        }

        test("a renamed entity is renamed in the same document") {
          snapshot = door("on", null)
          play()
          assertTrue("Front door" in texts(), texts().toString())
          snapshot = door("on", null, name = "Back door")
          compose.waitForIdle()
          assertTrue("Back door" in texts(), "the new name: ${texts()}")
          assertEquals(1, documents.size, "one document for both names")
        }

        test("an entity with no last changed shows no time") {
          snapshot = door("on", null)
          play()
          val shown = texts()
          assertTrue("Open" in shown, shown.toString())
          assertTrue(shown.none { it.endsWith(" ago") || it == "just now" }, shown.toString())
        }

        test("a clock behind home assistant reads as just now") {
          snapshot = door("on", Clock.System.now() + 30.seconds)
          play()
          assertTrue("just now" in texts(), texts().toString())
        }
      }
  })

private const val DOOR = "binary_sensor.front_door"

private val card by lazy {
  CardConfig(
    "logbook",
    Json.parseToJsonElement("""{"type":"logbook","entities":["$DOOR"]}""").jsonObject,
  )
}

private fun door(state: String, changed: Instant?, name: String = "Front door") =
  HaSnapshot(
    states =
      mapOf(
        DOOR to
          EntityState(
            DOOR,
            state,
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive(name),
                "device_class" to JsonPrimitive("door"),
              ),
            ),
            lastChanged = changed,
          ),
      ),
  )

/** The ages to show, each well inside its label so the test's own run time can't tip it over. */
private val ages: List<Duration> =
  listOf(
    5.seconds,
    2.minutes,
    // Past a half: HA's Math.round makes 2.53 min 3, where flooring would show 2. Not 150 s
    // exactly: `last_changed` is pushed in whole seconds and the player reads its own clock,
    // so an exact half can land a few milliseconds short and round down.
    152.seconds,
    40.minutes,
    50.minutes,
    3.hours,
    (21.hours + 40.minutes),
    2.days,
    (6.days + 3.hours),
    10.days,
    400.days,
  )
