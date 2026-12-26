@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.wear.widget

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.glance.wear.core.ContainerInfo
import androidx.glance.wear.core.WearWidgetParams
import androidx.glance.wear.core.WidgetInstanceId
import de.infix.testBalloon.framework.core.JUnit4RulesContext
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCornerRadius
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.border
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.drawWithContent
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.shaders.RemoteBrush
import ee.schimke.composeai.rccreation.compose.shaders.horizontalGradient
import ee.schimke.composeai.rccreation.compose.shaders.linearGradient
import ee.schimke.composeai.rccreation.compose.shaders.radialGradient
import ee.schimke.composeai.rccreation.compose.shaders.sweepGradient
import ee.schimke.composeai.rccreation.compose.shaders.verticalGradient
import ee.schimke.composeai.rccreation.compose.shapes.RemoteRoundedCornerShape
import ee.schimke.composeai.rccreation.compose.state.RemoteDp
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.RemotePaintingStyle
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rccreation.compose.state.clamp
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rcplayer.edit.RcTargetProfiles
import ee.schimke.composeai.rcplayer.edit.namedVariables
import ee.schimke.composeai.rcplayer.edit.validateFor
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.rc.HaRcComposePlayer
import ee.schimke.ha.rc.components.animateRemoteFloat
import java.io.File
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking
import org.robolectric.RuntimeEnvironment

/**
 * What a Wear widget container can draw: one small document per drawing feature, captured as a Wear
 * template, checked against the Wear widget profile and made into a widget
 * ([WearWidgetTemplate.instantiate], which runs `adaptTo`), then played. Every feature here plays;
 * the renders go to `build/wear-profile-capabilities/` and the table to
 * `build/wear-profile-capabilities.md` (see `docs/architecture/wear-container-design.md`).
 *
 * A dashed stroke isn't one of the container's tools: the player drew a dash path effect solid, and
 * Remote Compose 1.0.0-alpha23 no longer lets a paint carry one.
 */
val WearWidgetProfileCapabilitiesTest by testSuite {
  robolectricTestSuite<WearWidgetProfileCapabilitiesTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class WearWidgetProfileCapabilitiesTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object : JUnit4RulesContext() {
        val compose = rule(createComposeRule())
      }
    } asContextForEach
      {
        test("a name used twice is one named variable") {
          val template = runBlocking {
            WearWidgetTemplate.capture(context) {
              RemoteBox(
                RemoteModifier.fillMaxSize().drawWithContent {
                  drawRect(
                    RemotePaint { color = Color.Red.rc },
                    size = RemoteSize(size.width * level() / 100f.rf, size.height),
                  )
                  drawRect(
                    RemotePaint { color = Color.Blue.rc },
                    size = RemoteSize(size.width, size.height * level() / 100f.rf),
                  )
                },
              )
            }
          }
          val named =
            RcDocumentCodec.decode(template, RcWireLimits()).namedVariables.filter {
              "sensor.x" in it.name
            }
          // So a container's level and a card's meter glyph share one `<slot>.numeric_state`.
          assertEquals(1, named.size)
        }

        test("every feature plays as a wear widget") {
          var bytes by mutableStateOf(ByteArray(0))
          compose.setContent {
            Box(Modifier.size(200.dp, 112.dp).testTag("widget")) {
              key(bytes) {
                if (bytes.isNotEmpty())
                  HaRcComposePlayer(
                    documentBytes = bytes,
                    modifier = Modifier.size(200.dp, 112.dp),
                    onIncomplete = {},
                  )
              }
            }
          }
          val dir = File("build/wear-profile-capabilities").also { it.mkdirs() }
          val report =
            StringBuilder(
              "| Feature | validateFor violations | playable after adaptTo |\n|---|---|---|\n",
            )
          for ((name, content) in probes) {
            val result = runCatching {
              val template = runBlocking { WearWidgetTemplate.capture(context) { content() } }
              val violations =
                RcDocumentCodec.decode(template, RcWireLimits())
                  .validateFor(RcTargetProfiles.WEAR_WIDGETS)
              val widget = runBlocking { WearWidgetTemplate.instantiate(context, template, params) }
              val playable = widget != null
              if (widget != null) {
                compose.runOnIdle { bytes = widget.rcDocument }
                compose.waitForIdle()
                val image = compose.onNodeWithTag("widget").captureToImage().asAndroidBitmap()
                dir.resolve(name.replace(Regex("[^a-z]+"), "-") + ".png").outputStream().use {
                  image.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
              }
              "| $name | ${violations.joinToString("; ").ifEmpty { "none" }} | $playable |"
            }
            report.append(
              result.getOrElse { "| $name | capture failed: ${it.message?.take(120)} | false |" },
            )
            report.append('\n')
          }
          File("build/wear-profile-capabilities.md").writeText(report.toString())
          val failing =
            report.lines().drop(2).filter { it.isNotBlank() && !it.endsWith("| none | true |") }
          assertEquals(emptyList(), failing)
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val params by lazy {
  WearWidgetParams(
    instanceId = WidgetInstanceId("widgets", 1),
    containerType = ContainerInfo.CONTAINER_TYPE_LARGE,
    widthDp = 200f,
    heightDp = 112f,
    horizontalPaddingDp = 8f,
    verticalPaddingDp = 8f,
    cornerRadiusDp = 26f,
  )
}

private val colors by lazy { listOf(Color.Red.rc, Color.Blue.rc) }

private fun level(): RemoteFloat =
  RemoteFloat.createNamedRemoteFloat("sensor.x.numeric_state", 40f, RemoteValue.Domain.User)

private val probes: List<Pair<String, @Composable () -> Unit>> by lazy {
  listOf(
    "vertical gradient bg" to
      {
        RemoteBox(RemoteModifier.fillMaxSize().background(RemoteBrush.verticalGradient(colors)))
      },
    "horizontal gradient bg" to
      {
        RemoteBox(RemoteModifier.fillMaxSize().background(RemoteBrush.horizontalGradient(colors)))
      },
    "linear (diagonal) gradient" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize()
            .background(
              RemoteBrush.linearGradient(
                colors,
                RemoteOffset(0f.rf, 0f.rf),
                RemoteOffset(80f.rf, 80f.rf),
              ),
            ),
        )
      },
    "radial gradient bg" to
      {
        RemoteBox(RemoteModifier.fillMaxSize().background(RemoteBrush.radialGradient(colors)))
      },
    "sweep gradient bg" to
      {
        RemoteBox(RemoteModifier.fillMaxSize().background(RemoteBrush.sweepGradient(colors)))
      },
    "border modifier (rounded)" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize()
            .border(2.rdp, Color.Red.rc, RemoteRoundedCornerShape(12.rdp)),
        )
      },
    "clip to named radius" to
      {
        val corner = RemoteDp.createNamedRemoteDp("probe.corner", 26f, RemoteValue.Domain.User)
        RemoteBox(
          RemoteModifier.fillMaxSize()
            .clip(RemoteRoundedCornerShape(corner))
            .background(Color.Red.rc),
        )
      },
    "stroke round rect" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            drawRoundRect(
              RemotePaint {
                style = RemotePaintingStyle.Stroke
                strokeWidth = 4f.rf
                color = Color.Red.rc
              },
              cornerRadius = RemoteCornerRadius(20f.rf, 20f.rf),
            )
          },
        )
      },
    "gradient stroke (shader on stroke)" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            val paint = RemotePaint {
              style = RemotePaintingStyle.Stroke
              strokeWidth = 4f.rf
            }
            with(RemoteBrush.sweepGradient(colors)) { applyTo(paint, size) }
            drawRoundRect(paint, cornerRadius = RemoteCornerRadius(20f.rf, 20f.rf))
          },
        )
      },
    "rect width from named float" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            val fraction = clamp(level() / 100f.rf, 0f, 1f)
            drawRect(
              RemotePaint { color = Color.Red.rc },
              size = RemoteSize(size.width * fraction, size.height),
            )
          },
        )
      },
    "animated named float" to
      {
        val animated = animateRemoteFloat(level() / 100f.rf, 0.6f)
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            drawRect(
              RemotePaint { color = Color.Red.rc },
              size = RemoteSize(size.width * animated, size.height),
            )
          },
        )
      },
    "arc" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            drawArc(
              RemotePaint {
                style = RemotePaintingStyle.Stroke
                strokeWidth = 6f.rf
                color = Color.Red.rc
              },
              0f.rf,
              270f.rf,
              false,
              RemoteOffset(0f.rf, 0f.rf),
              size,
            )
          },
        )
      },
    "line" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            drawLine(
              RemotePaint {
                strokeWidth = 2f.rf
                color = Color.Red.rc
              },
              RemoteOffset(0f.rf, 0f.rf),
              RemoteOffset(size.width, size.height),
            )
          },
        )
      },
    "clipRect" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize().drawWithContent {
            clipRect(0f.rf, 0f.rf, size.width * 0.5f, size.height) {
              drawRoundRect(
                RemotePaint { color = Color.Red.rc },
                cornerRadius = RemoteCornerRadius(20f.rf, 20f.rf),
              )
            }
          },
        )
      },
    "alpha color + translucent layers" to
      {
        RemoteBox(
          RemoteModifier.fillMaxSize()
            .background(Color.Red.copy(alpha = 0.3f).rc)
            .background(Color.Blue.copy(alpha = 0.3f).rc),
        )
      },
  )
}
