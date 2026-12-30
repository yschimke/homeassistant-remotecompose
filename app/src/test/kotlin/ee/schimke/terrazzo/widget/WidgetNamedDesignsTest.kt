@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.remote.player.core.RemoteDocument
import androidx.compose.remote.player.view.RemoteComposePlayer
import androidx.compose.ui.graphics.Color
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rcplayer.compose.rcDownloadableFontRequests
import ee.schimke.ha.client.design.DesignedBlob
import ee.schimke.ha.client.design.DesignsById
import ee.schimke.ha.design.CardDesignOverride
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.remoteComposeInnerCard
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.HighRiskActions
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaButtonData
import ee.schimke.ha.rc.components.HaToggleAccent
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LiveValues
import ee.schimke.ha.rc.components.RemoteHaButton
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.ha.rc.widgetsProfile
import ee.schimke.terrazzo.core.widget.WidgetStore.DesignProblem.Kind
import ee.schimke.terrazzo.dashboard.CardDesigns
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.robolectric.RuntimeEnvironment

/**
 * The widget pipeline draws a card's named design (`design_id:`) as its dashboard does
 * ([WidgetNamedDesigns]), from the design cached on the phone, and falls back to the built-in
 * widget, saying why, when it can't. Renders of the widget's document — the bytes
 * `TerrazzoWidgetProvider` hands `RemoteViews`, played in the AndroidX View player — are saved to
 * `build/widget-named-designs/`.
 */
val WidgetNamedDesignsTest by testSuite {
  robolectricTestSuite<WidgetNamedDesignsTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

internal class WidgetNamedDesignsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val registry = defaultRegistry()

        fun render(
          widthDp: Int,
          heightDp: Int,
          designs: CardDesigns? = installed(),
          override: CardDesignOverride? = null,
        ) =
          WidgetNamedDesigns.render(
            context = context,
            card = card,
            styleCard = card,
            snapshot = snapshot,
            widthDp = widthDp,
            heightDp = heightDp,
            dark = false,
            cardStyle = HaUberTheme.Classic,
            captureProfile = widgetsProfile,
            systemTheme = false,
            registry = registry,
            fetchImage = { null },
            designs = { designs },
            override = override,
          )
      }
    } asContextForEach
      {
        test("a named design draws at every size class") {
          val dir = File("build/widget-named-designs").also { it.mkdirs() }
          // The install sheet's Small, Medium and Large, and a placed 4×3.
          for ((name, cells) in
            listOf(
              "small-2x1" to (2 to 1),
              "medium-2x2" to (2 to 2),
              "large-4x2" to (4 to 2),
              "placed-4x3" to (4 to 3),
            )) {
            val (w, h) =
              cells.first * LAUNCHER_CELL_WIDTH_DP to cells.second * LAUNCHER_CELL_HEIGHT_DP
            val drawn = assertIs<WidgetNamedDesigns.Result.Drawn>(render(w, h), name)
            assertEquals(designId, drawn.designId)
            // What the provider hands RemoteViews for an Android 16 launcher.
            val bytes = platformWidgetDocument(drawn.baked.bytes, android16Wire = true)
            play(bytes, w, h)
              .compress(
                Bitmap.CompressFormat.PNG,
                100,
                File(dir, "garage-$name.png").outputStream(),
              )
          }
        }

        test("its controls run the cards own actions and a high risk one asks") {
          val drawn = assertIs<WidgetNamedDesigns.Result.Drawn>(render(144, 168))
          val calls = drawn.baked.actions.values.filterIsInstance<HaAction.CallService>()
          assertEquals(setOf("open_cover", "close_cover"), calls.map { it.service }.toSet())
          assertTrue(calls.all { it.entityId == entityId })
          // A garage door's Open and Close are high-risk: the provider opens WidgetConfirmActivity
          // for them (it runs them while the app's controls are unlocked and asks while they are
          // locked).
          assertTrue(
            calls.all {
              WidgetConfirmActivity.confirms(it) && HighRiskActions.isHighRisk(it, snapshot)
            },
          )
        }

        test("a compiled photo with controls draws at every cell unscaled") {
          val installed =
            CardDesigns(
              byDesign = DesignsById(mapOf(designId to listOf(DesignedBlob(key, null, compiled)))),
            )
          val dir = File("build/widget-named-designs").also { it.mkdirs() }
          for ((name, cells) in
            listOf(
              "1x1" to (1 to 1),
              "2x1" to (2 to 1),
              "2x2" to (2 to 2),
              "4x1" to (4 to 1),
              "4x2" to (4 to 2),
              "4x3" to (4 to 3),
            )) {
            val (w, h) =
              cells.first * LAUNCHER_CELL_WIDTH_DP to cells.second * LAUNCHER_CELL_HEIGHT_DP
            val result = render(w, h, installed)
            val drawn =
              assertIs<WidgetNamedDesigns.Result.Drawn>(
                result,
                "$name: ${(result as? WidgetNamedDesigns.Result.Fallback)?.reason}",
              )
            // Laid out for the cell, not shrunk from the dashboard's width.
            assertEquals(1f, drawn.baked.scale, name)
            // The launcher can't download the Google font the design names.
            assertEquals(1, rcDownloadableFontRequests(compiled).size)
            assertEquals(emptyList(), rcDownloadableFontRequests(drawn.baked.bytes), name)
            val calls = drawn.baked.actions.values.filterIsInstance<HaAction.CallService>()
            assertEquals(setOf("open_cover", "close_cover"), calls.map { it.service }.toSet(), name)
            assertTrue(
              calls.all { it.entityId == entityId && WidgetConfirmActivity.confirms(it) },
              name,
            )
            val bytes = platformWidgetDocument(drawn.baked.bytes, android16Wire = true)
            play(bytes, w, h)
              .compress(
                Bitmap.CompressFormat.PNG,
                100,
                File(dir, "garage-compiled-$name.png").outputStream(),
              )
          }
        }

        test("a design that is not installed falls back and says why") {
          val fallback =
            assertIs<WidgetNamedDesigns.Result.Fallback>(render(144, 168, designs = CardDesigns()))
          assertTrue("isn't installed" in fallback.reason, fallback.reason)
          assertEquals(Kind.Missing, fallback.problem?.kind)
          val off = assertIs<WidgetNamedDesigns.Result.Fallback>(render(144, 168, designs = null))
          assertTrue("no card design server" in off.reason, off.reason)
          assertEquals(Kind.DesignsOff, off.problem?.kind)
        }

        fun renderIn(style: HaUberTheme, state: String, designs: CardDesigns = installed()) =
          WidgetNamedDesigns.render(
            context = context,
            card = card,
            styleCard = card,
            snapshot =
              HaSnapshot(
                states = snapshot.states.mapValues { (_, entity) -> entity.copy(state = state) },
              ),
            widthDp = 276,
            heightDp = 204,
            dark = false,
            cardStyle = style,
            captureProfile = widgetsProfile,
            systemTheme = false,
            registry = defaultRegistry(),
            fetchImage = { null },
            designs = { designs },
            override = null,
          )

        for (style in listOf(HaUberTheme.Minimalist, HaUberTheme.HomeAssistant)) {
          test("a design published for Classic draws in ${style.id}") {
            assertIs<WidgetNamedDesigns.Result.Drawn>(renderIn(style, "closed"))
          }
        }

        test("a design for another kind of card is a problem but a door that is away is not") {
          val gate = key.copy(shape = "device_class=gate;domain=cover")
          val forGate =
            CardDesigns(
              byDesign = DesignsById(mapOf(designId to listOf(DesignedBlob(gate, null, compiled)))),
            )
          val mismatch =
            assertIs<WidgetNamedDesigns.Result.Fallback>(
              renderIn(HaUberTheme.Classic, "closed", forGate),
            )
          assertEquals(Kind.NoMatch, mismatch.problem?.kind)
          val away =
            assertIs<WidgetNamedDesigns.Result.Fallback>(
              renderIn(HaUberTheme.Classic, "unavailable"),
            )
          assertEquals(null, away.problem)
        }

        test("a card without a design is left to its launcher design") {
          val plain = remoteComposeInnerCard(card)!!
          val result =
            WidgetNamedDesigns.render(
              context = context,
              card = plain,
              styleCard = plain,
              snapshot = snapshot,
              widthDp = 144,
              heightDp = 168,
              dark = false,
              cardStyle = HaUberTheme.Classic,
              captureProfile = widgetsProfile,
              systemTheme = false,
              registry = registry,
              fetchImage = { null },
              designs = { installed() },
              override = null,
            )
          assertEquals(WidgetNamedDesigns.Result.NotNamed, result)
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val entityId = "cover.garage_door_garage_door_2"

private val designId = "user:garage-door-yschimke-2"

/** The Security dashboard's garage card, as the person's phone has it. */
private val card by lazy {
  CardConfig(
    "custom:remote-compose-card",
    Json.parseToJsonElement(
        """{"type":"custom:remote-compose-card","design_id":"$designId",
            |"card":{"type":"tile","entity":"$entityId","features":[{"type":"cover-open-close"}],
            |"features_position":"inline","icon":"mdi:garage","name":"Garage Door",
            |"tap_action":{"action":"more-info"}},"grid_options":{"columns":"full"}}"""
          .trimMargin(),
      )
      .jsonObject,
  )
}

private val snapshot by lazy {
  HaSnapshot(
    states =
      mapOf(
        entityId to
          EntityState(
            entityId,
            "closed",
            JsonObject(
              mapOf(
                "friendly_name" to JsonPrimitive("Garage Door"),
                "device_class" to JsonPrimitive("garage"),
                "supported_features" to JsonPrimitive(3),
              ),
            ),
          ),
      ),
  )
}

private val style by lazy { ThemeStyle.entries.first() }

private val key by lazy {
  CardDesignTemplates.selectedDesignKeyFor(
    remoteComposeInnerCard(card)!!,
    snapshot,
    style,
    false,
  )!!
}

/** A 456 × 300 dp garage door design: its state, and Open / Close buttons in a right column. */
private val design: ByteArray by lazy {
  CardDesignTemplates.captureWith(context, key) { _, _, modifier ->
      RemoteRow(modifier.width(456.rdp).height(300.rdp).background(Color(0xFF263238).rc)) {
        RemoteBox(RemoteModifier.width(316.rdp).fillMaxHeight().padding(24.rdp)) {
          RemoteColumn {
            RemoteText(
              LiveValues.named("cover.s0", "name", "Garage"),
              color = Color.White.rc,
              fontSize = 28.rsp,
            )
            RemoteText(
              LiveValues.state("cover.s0", "Open"),
              color = Color.White.rc,
              fontSize = 40.rsp,
            )
          }
        }
        RemoteColumn(RemoteModifier.width(140.rdp).fillMaxHeight().padding(12.rdp)) {
          for ((label, action, icon) in
            listOf(
              Triple("Open", "open_cover", Icons.Filled.KeyboardArrowUp),
              Triple("Close", "close_cover", Icons.Filled.KeyboardArrowDown),
            )) {
            RemoteHaButton(
              HaButtonData(
                entityId = "cover.s0",
                name = label,
                icon = icon,
                accent = HaToggleAccent(Color(0xFFFFA000).rc, Color(0xFF9E9E9E).rc),
                entityAction = action,
              ),
              RemoteModifier.fillMaxWidth().weight(1f.rf).padding(4.rdp),
            )
          }
        }
      }
    }
    .bytes
}

private fun installed() =
  CardDesigns(
    byDesign = DesignsById(mapOf(designId to listOf(DesignedBlob(key, null, design)))),
  )

/**
 * The design server's compile of a UI Builder photo with Open / Close buttons (card-designs'
 * `garage-photo-controls.json`, with placeholder pictures; PhotoWithControlsTest keeps this copy
 * current): built in dp, so the widget draws it rather than falling back, and it fills each cell at
 * its own scale.
 */
private val compiled: ByteArray by lazy {
  requireNotNull(object {}.javaClass.getResource("/designs/garage-photo-controls.rc")).readBytes()
}

private fun play(bytes: ByteArray, widthDp: Int, heightDp: Int): Bitmap {
  val density = context.resources.displayMetrics.density
  val w = (widthDp * density).toInt()
  val h = (heightDp * density).toInt()
  val player = RemoteComposePlayer(context)
  player.setDocument(RemoteDocument(bytes))
  val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
  repeat(2) {
    player.measure(
      View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
    )
    player.layout(0, 0, w, h)
    bitmap.eraseColor(0xFFDDE3EA.toInt())
    player.draw(Canvas(bitmap))
  }
  return bitmap
}
