package ee.schimke.terrazzo.dashboard

import android.app.Application
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.previews.Screen_DashboardView_SectionTabs
import kotlin.test.AfterTest
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The section tabs over a long dashboard (the demo's GitHub board), and its collapsed sections. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h800dp-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DashboardSectionsTest {
  @get:Rule val compose = createComposeRule()

  private val preferences =
    PreferencesStore(ApplicationProvider.getApplicationContext<Application>())

  private fun tab(title: String) =
    compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag("section-tabs")) and selectable)

  private val selectable =
    SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Selected)

  private fun show() {
    compose.setContent {
      CompositionLocalProvider(LocalInspectionMode provides true) {
        MaterialTheme { Screen_DashboardView_SectionTabs() }
      }
    }
    compose.waitForIdle()
  }

  @AfterTest fun restore() = runBlocking { preferences.setCollapsedMode(false) }

  @Test
  fun everySectionIsOpenAndATabGoesToIt() {
    show()
    compose.onNode(hasContentDescription("Expand", substring = true)).assertDoesNotExist()
    tab("Open issues — last 2 weeks").assertIsSelected()
    tab("cadence").performScrollTo().performClick()
    compose.waitForIdle()
    tab("cadence").assertIsSelected()
    tab("Open issues — last 2 weeks").performScrollTo().performClick()
    compose.waitForIdle()
    tab("Open issues — last 2 weeks").assertIsSelected()
    // A heading still folds its own section, and its tab opens it again.
    compose.onNodeWithContentDescription("Collapse Open issues — last 2 weeks").performClick()
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Expand Open issues — last 2 weeks").assertExists()
    tab("Open issues — last 2 weeks").performClick()
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Collapse Open issues — last 2 weeks").assertExists()
  }

  @Test
  @Config(qualifiers = "w412dp-h500dp-mdpi")
  fun openingACollapsedSectionShowsItFromItsStartAndKeepsTheOthersOpen() {
    runBlocking { preferences.setCollapsedMode(true) }
    show()
    compose.onNodeWithContentDescription("Collapse Open issues — last 2 weeks").assertExists()
    // Its cards run past the end of this short screen.
    compose.onNodeWithContentDescription("Expand meshcore-mobile").performClick()
    compose.waitForIdle()
    val heading = compose.onNodeWithContentDescription("Collapse meshcore-mobile")
    val top = heading.getUnclippedBoundsInRoot().top
    assertTrue(top >= 0.dp && top < 120.dp, "heading at $top")
    tab("Open issues — last 2 weeks").performScrollTo().performClick()
    compose.waitForIdle()
    compose.onNodeWithContentDescription("Collapse Open issues — last 2 weeks").assertExists()
  }

  private fun heading(title: String, style: String = "title") =
    CardConfig(
      "heading",
      JsonObject(
        mapOf("heading" to JsonPrimitive(title), "heading_style" to JsonPrimitive(style)),
      ),
    )

  private fun view(title: String?, vararg sections: String) =
    ViewLayout(
      title = title,
      viewPath = "",
      orphanCards = emptyList(),
      sections =
        sections.mapIndexed { index, it ->
          SectionLayout(title = null, cards = listOf(heading(it)), index = index)
        },
    )

  private fun stops(width: Float, vararg views: ViewLayout) =
    DashboardLayout(views.toList()).sectionStops(views.map { it.sectionsGrid(width) }).map {
      it.title
    }

  @Test
  fun stopsNameSectionsAndSingleSectionViews() {
    assertEquals(listOf("Rooms", "Outside"), stops(412f, view("Home", "Rooms", "Outside")))
    assertEquals(
      listOf("P2s", "A1 Mini"),
      stops(412f, view("P2s", "Current print"), view("A1 Mini", "Current print")),
    )
    // Side by side, a view's sections are on screen together.
    assertEquals(listOf("Home"), stops(1200f, view("Home", "Rooms", "Outside")))
  }

  @Test
  fun headingsInsideASectionAreStopsToo() {
    val cards =
      listOf(heading("Garage door"), heading("Cameras"), heading("Motion", style = "subtitle"))
    val one = ViewLayout("Security", "", emptyList(), listOf(SectionLayout(null, cards)))
    assertEquals(listOf("Garage door", "Cameras"), stops(412f, one))
    // Beside other views, a view is one stop.
    assertEquals(listOf("Security", "Other"), stops(412f, one, view("Other", "Rooms")))
  }

  @Test
  fun theStopBeingReadIsTheLastOneStarted() {
    val items = listOf(0, 4, 4, 9)
    assertEquals(0, currentStop(items, first = 3, atEnd = false))
    // The second stop at item 4 is folded away in the first.
    assertEquals(1, currentStop(items, first = 5, atEnd = false))
    assertEquals(3, currentStop(items, first = 9, atEnd = false))
    assertEquals(3, currentStop(items, first = 5, atEnd = true))
  }
}
