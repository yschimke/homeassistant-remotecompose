package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

val RenderableDashboardsTest by testSuite {
  test("picker includes any explicit lovelace dashboard without inventing home") {
    val dashboards =
      listOf(
        DashboardSummary("wall-panel", "Wall panel"),
        DashboardSummary("hidden-yaml", "Home"),
        DashboardSummary("generated-home", "Generated home"),
        DashboardSummary("admin-only", "Private"),
      )
    val result =
      resolveRenderableDashboards(dashboards) { path ->
        when (path) {
          null,
          "generated-home" -> config("""{"strategy":{"type":"home"}}""")
          "admin-only" -> throw HaCommandException("lovelace/config", "unauthorized", "forbidden")
          else -> config("""{"views":[{"title":"Lights","cards":[]}]}""")
        }
      }
    assertEquals(listOf("wall-panel", "hidden-yaml"), result.map { it.urlPath })
  }

  test("default is offered only when it has explicit views and is not duplicated") {
    val explicit = config("""{"views":[]}""")
    assertEquals(
      listOf(null),
      resolveRenderableDashboards(emptyList()) { explicit }.map { it.urlPath },
    )
    val named = listOf(DashboardSummary("lovelace", "Overview"))
    assertEquals(named, resolveRenderableDashboards(named) { explicit })
    assertTrue(
      resolveRenderableDashboards(emptyList()) {
          throw HaCommandException("lovelace/config", "config_not_found", "missing")
        }
        .isEmpty(),
    )
  }

  for (failedPath in listOf(null, "office")) {
    test(
      "transport failure aborts both empty and partially resolved lists: ${failedPath ?: "home"}",
    ) {
      val named =
        listOf(DashboardSummary("climate", "Climate"), DashboardSummary("office", "Office"))
      val probed = mutableListOf<String?>()
      val failure = CommandNotSentException("socket disconnected during config probing")
      val thrown =
        assertFailsWith<CommandNotSentException> {
          resolveRenderableDashboards(named) { path ->
            probed += path
            if (path == failedPath) throw failure
            config("""{"views":[]}""")
          }
        }
      assertTrue(thrown === failure)
      assertEquals(failedPath, probed.last())
    }
  }

  test("unexpected config read failures are not silently classified as unsupported") {
    assertFailsWith<IllegalStateException> {
      resolveRenderableDashboards(emptyList()) { error("WebSocket read failed") }
    }
  }

  test("generated or non lovelace configs are rejected instead of rendering blank") {
    assertTrue(config("""{"views":[{"type":"sections","sections":[]}]}""").hasRenderableViews())
    for (value in
      listOf(
        """{"strategy":{"type":"original-states"}}""",
        """{"views":[{"strategy":{"type":"home"}}]}""",
        """{"views":"not a view list"}""",
        """{"views":[null]}""",
        """{}""",
      )) assertFalse(config(value).hasRenderableViews(), value)
  }

  test("cancellation is not mistaken for an unsupported dashboard") {
    assertFailsWith<CancellationException> {
      resolveRenderableDashboards(emptyList()) { throw CancellationException() }
    }
  }
}

private fun config(value: String) = Json.parseToJsonElement(value).jsonObject
