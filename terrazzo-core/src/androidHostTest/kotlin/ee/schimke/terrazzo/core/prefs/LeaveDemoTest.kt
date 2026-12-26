package ee.schimke.terrazzo.core.prefs

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.core.prefs.PreferencesStore.Companion.LeaveDemo
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Updating from a version that offered a demo home to one that doesn't. */
val LeaveDemoTest by testSuite {
  test("someone in the demo is taken out of it, and only the look they chose stays") {
    val left =
      LeaveDemo.migrate(preferencesOf(demo to true, lastViewed to "security", design to "lcars"))
    assertEquals(preferencesOf(leftDemo to true, design to "lcars"), left)
  }

  test("someone signed in keeps their dashboard") {
    val kept = LeaveDemo.migrate(preferencesOf(demo to false, lastViewed to "security"))
    assertEquals("security", kept[lastViewed])
    assertEquals(false, kept[leftDemo])
  }

  test("it happens once, so a test build can turn the demo on afterwards") {
    assertTrue(LeaveDemo.shouldMigrate(emptyPreferences()))
    val after = LeaveDemo.migrate(emptyPreferences()).toMutablePreferences()
    after[demo] = true
    assertFalse(LeaveDemo.shouldMigrate(after))
  }
}

private val demo = booleanPreferencesKey("demo_mode")
private val leftDemo = booleanPreferencesKey("left_demo")
private val lastViewed = stringPreferencesKey("last_viewed_dashboard")
private val design = stringPreferencesKey("theme_design")
