package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import kotlin.test.assertEquals
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Which places a dashboard's section tabs name, and which of them is being read. */
val SectionStopsTest by testSuite {
  test("stops name sections and single section views") {
    assertEquals(listOf("Rooms", "Outside"), stops(412f, view("Home", "Rooms", "Outside")))
    assertEquals(
      listOf("P2s", "A1 Mini"),
      stops(412f, view("P2s", "Current print"), view("A1 Mini", "Current print")),
    )
    // Side by side, a view's sections are on screen together.
    assertEquals(listOf("Home"), stops(1200f, view("Home", "Rooms", "Outside")))
  }

  test("headings inside a section are stops too") {
    val cards =
      listOf(heading("Garage door"), heading("Cameras"), heading("Motion", style = "subtitle"))
    val one = ViewLayout("Security", "", emptyList(), listOf(SectionLayout(null, cards)))
    assertEquals(listOf("Garage door", "Cameras"), stops(412f, one))
    // Beside other views, a view is one stop.
    assertEquals(listOf("Security", "Other"), stops(412f, one, view("Other", "Rooms")))
  }

  test("the stop being read is the last one started") {
    val items = listOf(0, 4, 4, 9)
    assertEquals(0, currentStop(items, first = 3, atEnd = false))
    // The second stop at item 4 is folded away in the first.
    assertEquals(1, currentStop(items, first = 5, atEnd = false))
    assertEquals(3, currentStop(items, first = 9, atEnd = false))
    assertEquals(3, currentStop(items, first = 5, atEnd = true))
  }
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
