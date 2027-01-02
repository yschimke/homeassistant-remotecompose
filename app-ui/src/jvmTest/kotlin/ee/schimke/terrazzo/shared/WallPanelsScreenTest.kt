@file:OptIn(ExperimentalTestApi::class)

package ee.schimke.terrazzo.shared

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.*
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HiddenCard
import ee.schimke.ha.client.WallCard
import ee.schimke.ha.client.WallDashboard
import ee.schimke.ha.client.WallFrame
import ee.schimke.ha.client.WallLayout
import ee.schimke.ha.client.WallPage
import ee.schimke.ha.client.WallPanel
import ee.schimke.ha.client.WallPanelChange
import ee.schimke.ha.client.WallPanelNow
import ee.schimke.ha.client.WallPanels
import ee.schimke.ha.client.WallView
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import javax.imageio.ImageIO
import kotlin.io.encoding.Base64
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** The screen of `terrazzo/wall_panels`: what it shows of a panel and what each control changes. */
val WallPanelsScreenTest by testSuite {
  test("frames make the panel's picture, each over the ones before") {
    // Within one, as it sets up drawing.
    runDesktopComposeUiTest {
      val glass = WallGlass()
      glass.take(frame(4, 4, top = 0, rows = 2, Color.RED))
      glass.take(frame(4, 4, top = 1, rows = 1, Color.BLUE))
      val pixels = glass.picture!!.toPixelMap()
      val column = (0 until 4).map { pixels[2, it].value shr 32 }
      assertEquals(listOf(0xFFFF0000uL, 0xFF0000FFuL, 0xFF000000uL, 0xFF000000uL), column)
      assertNull(glass.finger)
      glass.take(WallFrame(4, 4, finger = listOf(1, 3)))
      assertEquals(1.5f to 3.5f, glass.finger!!.x to glass.finger!!.y)
    }
  }

  test("a size goes to the next step and back to the panel's own") {
    screen { home ->
      onNodeWithText("150%").assertExists()
      onNodeWithContentDescription("Everything larger").performClick()
      waitForIdle()
      onNodeWithText("175%").assertExists()
      onNodeWithText("Use the panel's own").performClick()
      waitForIdle()
      onNodeWithContentDescription("Text, on top of that smaller").performClick()
      waitForIdle()
      assertEquals(
        listOf(
          WallPanelChange.Scale(1.75f),
          WallPanelChange.Scale(null),
          WallPanelChange.FontScale(1.3f),
        ),
        home.changes,
      )
    }
  }

  test("rich cards are offered only by a panel that can have them") {
    screen { onNodeWithText("Rich").assertDoesNotExist() }
    screen(KITCHEN.copy(now = KITCHEN.now.copy(layout = WallLayout.COMPACT))) { home ->
      onNodeWithText("Rich").performClick()
      waitForIdle()
      assertEquals(listOf<WallPanelChange>(WallPanelChange.Layout(WallLayout.RICH)), home.changes)
    }
  }

  test("a view of another dashboard joins those of its own, and moves") {
    screen { home ->
      onNode(hasText("Solar") and isToggleable()).performScrollTo().performClick()
      waitForIdle()
      val added = WallPanelChange.Pages(listOf(ROOMS, DOORS, SOLAR))
      assertEquals(added, home.changes.last())
      onNodeWithContentDescription("Move Solar up").performScrollTo().performClick()
      waitForIdle()
      assertEquals(WallPanelChange.Pages(listOf(ROOMS, SOLAR, DOORS)), home.changes.last())
      onNodeWithText("Show every view of Home").performScrollTo().performClick()
      waitForIdle()
      assertEquals(WallPanelChange.Pages(null), home.changes.last())
    }
  }

  test("the last view can't be taken away") {
    screen(KITCHEN.copy(settings = KITCHEN.settings.copy(pages = listOf(ROOMS)))) {
      onNode(hasText("Rooms") and isToggleable()).assertIsNotEnabled()
      onNode(hasText("Solar") and isToggleable()).assertIsEnabled()
    }
  }

  test("a card is hidden and shown again") {
    screen { home ->
      onNodeWithContentDescription("Choose the cards of Rooms").performScrollTo().performClick()
      waitForIdle()
      onNode(hasText("Oven") and isToggleable()).performScrollTo().performClick()
      waitForIdle()
      assertEquals(
        WallPanelChange.Hidden(
          listOf(HiddenCard("lovelace", "rooms", "ab", "tile", listOf("sensor.oven"))),
        ),
        home.changes.last(),
      )
      onNodeWithText("1 card hidden").assertExists()
      onNode(hasText("Oven") and isToggleable()).performScrollTo().performClick()
      waitForIdle()
      assertEquals(WallPanelChange.Hidden(null), home.changes.last())
    }
  }

  test("a hidden card that was edited since is shown again by what it is") {
    val old = HiddenCard("lovelace", "rooms", "before", "tile", listOf("sensor.oven"))
    val now = OVEN.copy(card = "after", hidden = true)
    assertEquals(emptyList(), listOf(old).withCard(ROOMS, now, isHidden = false))
    assertEquals(listOf(old), listOf(old).withCard(DOORS, now, isHidden = false))
  }

  test("a change that Home Assistant refuses goes back and says so") {
    screen { home ->
      home.refusal = "scale must be less"
      onNodeWithContentDescription("Everything larger").performClick()
      waitForIdle()
      onNodeWithText("150%").assertExists()
      onNodeWithText("scale must be less", substring = true).assertExists()
    }
  }

  test("a panel that is off says so") {
    screen(KITCHEN.copy(online = false)) {
      onNodeWithText("Off or out of reach", substring = true).assertExists()
    }
  }

  for ((name, width, height) in listOf(Triple("phone", 412, 915), Triple("desktop", 1280, 800))) {
    test("the picture and its page stay in sight beside what changes them, $name") {
      runDesktopComposeUiTest(width, height) {
        val now = KITCHEN.now.copy(layout = WallLayout.COMPACT, page = 1, pages = 5)
        val home = Home(KITCHEN.copy(now = now))
        home.frames.tryEmit(sample())
        setContent { MaterialTheme { WallPanelsScreen(home, onBack = {}) } }
        waitForIdle()
        onNodeWithText("Live, page 1 of 5").assertIsDisplayed()
        capture("$name-sizes")
        onNodeWithContentDescription("Choose the cards of Rooms").performScrollTo().performClick()
        waitForIdle()
        onNode(hasText("Oven") and isToggleable()).performScrollTo().performClick()
        onNode(hasText("Weather forecast") and isToggleable()).performScrollTo()
        waitForIdle()
        onNodeWithText("Live, page 1 of 5").assertIsDisplayed()
        capture("$name-cards")
      }
    }
  }

  test("a page of its own opens on the asked panel, with the host's menu for a way back") {
    runDesktopComposeUiTest(width = 1200, height = 1600) {
      val home = Home(KITCHEN, KITCHEN.copy(id = "h", name = "Hall", online = false))
      var menus = 0
      setContent {
        MaterialTheme {
          WallPanelsScreen(home, null, initialPanel = "h", onOpenHostMenu = { menus++ })
        }
      }
      waitForIdle()
      onNodeWithText("Off or out of reach", substring = true).assertExists()
      onNodeWithContentDescription("Back").assertDoesNotExist()
      onNodeWithContentDescription("Home Assistant menu").performClick()
      assertEquals(1, menus)
    }
  }

  test("several panels have a chip each") {
    runDesktopComposeUiTest(width = 1200, height = 1600) {
      val home = Home(KITCHEN, KITCHEN.copy(id = "h", name = "Hall", online = false))
      setContent { MaterialTheme { WallPanelsScreen(home, onBack = {}) } }
      waitForIdle()
      onNodeWithText("Hall").performClick()
      waitForIdle()
      onNodeWithText("Off or out of reach", substring = true).assertExists()
    }
  }
}

private val ROOMS = WallPage("lovelace", "rooms")
private val DOORS = WallPage("lovelace", "1")
private val SOLAR = WallPage("energy", "solar")
private val OVEN = WallCard("ab", "tile", "Oven", listOf("sensor.oven"))
private val KITCHEN =
  WallPanel(
    id = "k",
    name = "Kitchen",
    online = true,
    width = 800,
    height = 480,
    now = WallPanelNow(scale = 1.5f, fontScale = 1.33333f),
  )

private fun screen(panel: WallPanel = KITCHEN, block: DesktopComposeUiTest.(Home) -> Unit) =
  runDesktopComposeUiTest(width = 1200, height = 1600) {
    val home = Home(panel)
    setContent { MaterialTheme { WallPanelsScreen(home, onBack = {}) } }
    waitForIdle()
    block(home)
  }

private class Home(vararg panels: WallPanel) : WallPanels {
  val all = MutableStateFlow(panels.toList())
  val changes = mutableListOf<WallPanelChange>()
  var refusal: String? = null

  override fun panels(): Flow<List<WallPanel>> = all

  override suspend fun content(panelId: String) =
    listOf(
      WallDashboard(
        "lovelace",
        "Home",
        listOf(
          WallView("rooms", "Rooms", listOf(OVEN, WallCard("cd", "weather-forecast"))),
          WallView("1", "Doors"),
        ),
        default = true,
      ),
      WallDashboard("energy", "Energy", listOf(WallView("solar", "Solar"))),
    )

  override suspend fun change(panelId: String, change: WallPanelChange) {
    refusal?.let { error(it) }
    changes += change
    all.value =
      all.value.map { if (it.id == panelId) it.copy(settings = it.settings.with(change)) else it }
  }

  val frames = MutableSharedFlow<WallFrame>(replay = 1)

  override fun watch(panelId: String): Flow<WallFrame> = frames
}

private fun frame(width: Int, height: Int, top: Int, rows: Int, color: Color): WallFrame {
  val image = BufferedImage(width, rows, BufferedImage.TYPE_INT_RGB)
  for (y in 0 until rows) for (x in 0 until width) image.setRGB(x, y, color.rgb)
  val png = ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
  return WallFrame(width, height, top, rows, Base64.encode(png))
}

/** What a panel showed (`WALL_PICTURE`), or else a plain one. */
private fun sample(): WallFrame {
  val file = System.getenv("WALL_PICTURE") ?: return frame(800, 480, 0, 480, Color.DARK_GRAY)
  return WallFrame(
    800,
    480,
    0,
    480,
    Base64.encode(File(file).readBytes()),
    finger = listOf(300, 250),
  )
}

private fun ComposeUiTest.capture(name: String) {
  val dir = System.getenv("WALL_SCREENSHOTS") ?: return
  ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", File(dir, "$name.png"))
}
