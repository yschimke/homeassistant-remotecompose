package ee.schimke.terrazzo.dashboard

import android.app.Application
import android.graphics.Bitmap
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
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.previews.Screen_DashboardView_SectionTabs
import java.nio.ByteBuffer
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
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

  /**
   * Robolectric's native code looks up the `java.nio` classes once, on whichever thread first hands
   * it a buffer, and aborts the JVM when that is one of the board's background threads. So hand it
   * one here, on the main thread.
   */
  @BeforeTest
  fun loadNativeBuffers() =
    Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888).copyPixelsToBuffer(ByteBuffer.allocate(4))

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
}
