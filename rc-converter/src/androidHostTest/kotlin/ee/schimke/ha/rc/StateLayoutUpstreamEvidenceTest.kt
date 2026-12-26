@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.activity.ComponentActivity
import androidx.compose.remote.core.CoreDocument
import androidx.compose.remote.core.RemoteComposeBuffer
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.RemoteComposePlayer
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteAllStatesLayout
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.layout.remoteComponent
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.ha.rc.components.toPaddedRemoteString
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * Upstream observations for #224's three `RemoteStateLayout` defects, each against the current
 * Remote Compose, with none of `RemoteSizeBreakpoint`'s workarounds:
 * 1. `intOverload`: `RemoteStateLayout(RemoteInt, 0, 1)` picked `keys[0]` whatever the live index.
 * 2. `transitive`: a named `componentWidth()` expression read only through a derived boolean was
 *    never materialized, so the predicate stayed false.
 * 3. `overlay`: on a switch from the captured branch, the previous branch's children painted over
 *    the active one (#309).
 *
 * Each document paints red over its top half for the narrow branch and blue over its bottom half
 * for the wide one; a cell of 100 px is narrow and of 300 px wide (threshold 200 px, mdpi). The
 * other tests pass either way: they print `STATE_LAYOUT <probe> <width> frame=<n> top=<red?>
 * bottom=<blue?>`, and correct output is top only when narrow, bottom only when wide.
 */
val StateLayoutUpstreamEvidenceTest by testSuite {
  robolectricTestSuite<StateLayoutUpstreamEvidenceTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        qualifiers = "w600dp-h800dp-mdpi"
      },
  )
}

internal class StateLayoutUpstreamEvidenceTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createAndroidComposeRule<ComponentActivity>())

        fun document(content: @Composable () -> Unit): ByteArray = runBlocking {
          captureSingleRemoteDocument(
              context = compose.activity,
              creationDisplayInfo = RemoteCreationDisplayInfo(300, 50, 160),
              profile = androidXExperimental,
            ) {
              RemoteBox(RemoteModifier.fillMaxSize()) { content() }
            }
            .bytes
        }

        /** Each width's last frame, as (top painted red, bottom painted blue). */
        fun observe(probe: String, bytes: ByteArray): Map<Int, Pair<Boolean, Boolean>> {
          val settled = mutableMapOf<Int, Pair<Boolean, Boolean>>()
          compose.runOnIdle {
            for (w in listOf(100, 300)) {
              val player =
                RemoteComposePlayer(compose.activity).apply {
                  setDocument(
                    RemoteDocument(
                      CoreDocument().apply {
                        initFromBuffer(RemoteComposeBuffer.fromInputStream(bytes.inputStream()))
                      },
                    ),
                  )
                }
              for (frame in 1..4) {
                player.measure(
                  View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                  View.MeasureSpec.makeMeasureSpec(50, View.MeasureSpec.EXACTLY),
                )
                player.layout(0, 0, w, 50)
                val image = Bitmap.createBitmap(w, 50, Bitmap.Config.ARGB_8888)
                player.draw(Canvas(image))
                val top = image.getPixel(5, 5) == android.graphics.Color.rgb(183, 28, 28)
                val bottom = image.getPixel(5, 45) == android.graphics.Color.rgb(21, 101, 192)
                println("STATE_LAYOUT $probe $w frame=$frame top=$top bottom=$bottom")
                settled[w] = top to bottom
                image.recycle()
              }
            }
          }
          return settled
        }
      }
    } asContextForEach
      {
        test("int overload") {
          observe(
            "intOverload",
            document {
              val wide = width("__probe_int", materialized = true).isGreaterThanOrEqualTo(200f.rf)
              RemoteAllStatesLayout(wide.select(1.ri, 0.ri), 2) { index: Int -> Branch(index == 1) }
            },
          )
        }

        test("int overload bare") {
          observe(
            "intOverloadBare",
            document {
              val wide =
                width("__probe_int_bare", materialized = false).isGreaterThanOrEqualTo(200f.rf)
              RemoteAllStatesLayout(wide.select(1.ri, 0.ri), 2) { index: Int -> Branch(index == 1) }
            },
          )
        }

        /**
         * Asserted, unlike the other probes: `RemoteSizeBreakpoint` relies on it, having dropped
         * its forcing text. If the predicate-only read stopped materializing the width, every
         * breakpoint would fall back to tier 0.
         */
        test("transitive") {
          val settled =
            observe(
              "transitive",
              document {
                val wide =
                  width("__probe_transitive", materialized = false).isGreaterThanOrEqualTo(200f.rf)
                RemoteAllStatesLayout(wide) { on -> Branch(on) }
              },
            )
          // Each width's own branch being drawn is asserted, not the other one having cleared by
          // the last frame: that is the #309 overlay, timing-dependent here and covered by
          // `immediateSwap()`.
          assertEquals(true, settled[100]?.first, "narrow draws the narrow branch")
          assertEquals(true, settled[300]?.second, "wide draws the wide branch")
        }

        test("overlay") {
          observe(
            "overlay",
            document {
              val wide =
                width("__probe_overlay", materialized = true).isGreaterThanOrEqualTo(200f.rf)
              RemoteAllStatesLayout(wide) { on -> Branch(on) }
            },
          )
        }
      }
  })

private val red by lazy { Color(0xFFB71C1C) }

private val blue by lazy { Color(0xFF1565C0) }

@Composable
private fun Branch(wide: Boolean) {
  RemoteBox(
    RemoteModifier.fillMaxSize(),
    contentAlignment = if (wide) RemoteAlignment.BottomStart else RemoteAlignment.TopStart,
  ) {
    RemoteBox(
      RemoteModifier.fillMaxWidth().height(25.rdp).background((if (wide) blue else red).rc),
    )
  }
}

@Composable
private fun width(name: String, materialized: Boolean): RemoteFloat {
  val width =
    RemoteFloat.createNamedRemoteFloat(name, remoteComponent().width, RemoteValue.Domain.User)
  if (materialized) {
    RemoteText(text = width.toPaddedRemoteString(1), color = Color.Transparent.rc)
  }
  return width
}
