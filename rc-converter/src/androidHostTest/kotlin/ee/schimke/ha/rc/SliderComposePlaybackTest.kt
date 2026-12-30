@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.clickable
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rcplayer.compose.composeSupportReport
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcInput
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaSliderSpec
import ee.schimke.ha.rc.components.ProvideHaControlLockMode
import ee.schimke.ha.rc.components.RemoteHaControlLockFrame
import ee.schimke.ha.rc.components.RemoteHaSlider
import ee.schimke.ha.rc.components.toRemoteAction
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

/**
 * The in-app half of [SliderPlaybackTest]: the same slider card, played by the Compose
 * Multiplatform player through [HaRcComposePlayer] the way the app and the watch play it. A gap the
 * player reports in it ([HaRcComposePlayer]'s `onIncomplete`) fails the test.
 *
 * The card is 300 × 160 px at mdpi: a 42 px slider (0–100 in steps of 1, resting at 30) above a 40
 * px toggle button, and, while locked, the unlock strip across the bottom (y 104–152).
 */
val SliderComposePlaybackTest by testSuite {
  robolectricTestSuite<SliderComposePlaybackTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w600dp-h800dp-mdpi"
      },
  )
}

internal class SliderComposePlaybackTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createAndroidComposeRule<ComponentActivity>())

        @Composable
        fun Card() {
          RemoteBox(modifier = RemoteModifier.fillMaxSize()) {
            RemoteHaControlLockFrame {
              RemoteColumn(modifier = RemoteModifier.fillMaxSize()) {
                RemoteHaSlider(
                  HaSliderSpec(brightness, "Brightness", unit = "%"),
                  accent = Color(0xFFFFA000).rc,
                  heightDp = 42,
                  subject = "Kitchen",
                )
                val tap = toggle.toRemoteAction()
                RemoteBox(
                  modifier =
                    RemoteModifier.fillMaxWidth()
                      .height(40.rdp)
                      .then(if (tap != null) RemoteModifier.clickable(tap) else RemoteModifier),
                )
              }
            }
          }
        }

        fun document(mode: HaControlLockMode) = runBlocking {
          captureSingleRemoteDocument(
              context = compose.activity,
              creationDisplayInfo = RemoteCreationDisplayInfo(300, 160, 160),
              profile = androidXExperimentalWrap,
            ) {
              ProvideHaControlLockMode(mode) { Card() }
            }
            .bytes
        }

        val sent = mutableListOf<HaAction?>()

        fun play(bytes: ByteArray) {
          val report =
            RcDocumentCodec.decode(bytes).let {
              it.composeSupportReport(
                allowExternalImagePlaceholders = true,
                availableCustomComponents = RcInput.configs,
                availableFontFamilies = it.cardFontFamilies(),
              )
            }
          assertTrue(
            report.fullyRenderable,
            "the Compose player plays a slider card: ${report.issues}",
          )
          compose.setContent {
            Box(Modifier.size(300.dp, 160.dp)) {
              HaRcComposePlayer(
                documentBytes = bytes,
                modifier = Modifier.size(300.dp, 160.dp),
                onNamedAction = { _, value ->
                  sent.add(decodeHaAction(value?.toString().orEmpty()))
                },
                onIncomplete = { error("a slider card plays in the Compose player: $it") },
              )
            }
          }
          compose.waitForIdle()
        }

        fun drag(fromX: Float, toX: Float, y: Float) {
          compose.onRoot().performTouchInput {
            down(Offset(fromX, y))
            val steps = 8
            for (i in 1..steps) moveTo(
              Offset(fromX + (toX - fromX) * i / steps, y),
              delayMillis = 16,
            )
            // Held still before lifting, as a deliberate slide is.
            moveTo(Offset(toX, y), delayMillis = 120)
            up()
          }
          // The knob eases to its end after release; let the frame clock run.
          compose.mainClock.advanceTimeBy(600)
          compose.waitForIdle()
        }

        fun tap(x: Float, y: Float) = drag(x, x, y)

        fun lastSetValue(): HaAction.SetValue = sent.filterIsInstance<HaAction.SetValue>().last()
      }
    } asContextForEach
      {
        test("unlocked slider sends where it was dragged to") {
          play(document(HaControlLockMode.Off))
          // 60 px of a 300 px slider is 20 of its 100 steps: 30 → 50.
          drag(100f, 160f, 20f)
          val release = lastSetValue()
          assertEquals(50, release.ticks, "sent: $sent")
          assertEquals(30, release.from)
        }

        test("a tap sends the unchanged value") {
          play(document(HaControlLockMode.Off))
          tap(100f, 20f)
          assertTrue(lastSetValue().isUnchanged, "a tap leaves the slider where it was: $sent")
        }

        test("locked card holds controls until slid open") {
          play(document(HaControlLockMode.Locked))

          // Locked: a drag doesn't move the slider, and the toggle sends nothing runnable.
          drag(100f, 160f, 20f)
          assertTrue(lastSetValue().isUnchanged, "a locked slider doesn't move: $sent")
          tap(150f, 60f)
          assertEquals(HaAction.None, sent.last(), "a locked toggle sends None")

          // Slide the knob across the strip the touch showed.
          drag(30f, 295f, 128f)
          sent.clear()

          drag(100f, 160f, 20f)
          assertEquals(50, lastSetValue().ticks, "unlocked, the slider moves: $sent")
          tap(150f, 60f)
          assertEquals(toggle, sent.last(), "unlocked, the toggle sends its action")
        }
      }
  })

private val brightness by lazy {
  HaAction.SetValue(
    domain = "light",
    service = "turn_on",
    entityId = "light.kitchen",
    field = "brightness_pct",
    min = 0.0,
    step = 1.0,
    maxTicks = 100,
    from = 30,
    ticks = 30,
  )
}

private val toggle by lazy { HaAction.Toggle("light.kitchen") }
