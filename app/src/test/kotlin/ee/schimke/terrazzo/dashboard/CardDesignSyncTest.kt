package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.terrazzo.designRefreshStatusMessage
import kotlin.test.assertEquals

val CardDesignSyncTest by testSuite {
  test("combine refresh results prefers updates and surfaces fallback failures") {
    assertEquals(
      RefreshResult.Updated,
      CardDesignSync.combineRefreshResults(RefreshResult.NotModified, RefreshResult.Updated),
    )
    assertEquals(
      RefreshResult.Updated,
      CardDesignSync.combineRefreshResults(RefreshResult.Updated, RefreshResult.Failed),
    )
    assertEquals(
      RefreshResult.Filled,
      CardDesignSync.combineRefreshResults(RefreshResult.NotModified, RefreshResult.Filled),
    )
    assertEquals(
      RefreshResult.Failed,
      CardDesignSync.combineRefreshResults(RefreshResult.NotModified, RefreshResult.Failed),
    )
    assertEquals(
      RefreshResult.Rejected,
      CardDesignSync.combineRefreshResults(RefreshResult.NotModified, RefreshResult.Rejected),
    )
    assertEquals(
      RefreshResult.NotModified,
      CardDesignSync.combineRefreshResults(RefreshResult.NotModified, null),
    )
  }

  test("design refresh status message maps every refresh result") {
    assertEquals("Designs updated", designRefreshStatusMessage(RefreshResult.Updated))
    assertEquals("Designs updated", designRefreshStatusMessage(RefreshResult.Filled))
    assertEquals("Designs are up to date", designRefreshStatusMessage(RefreshResult.NotModified))
    assertEquals("Designs are up to date", designRefreshStatusMessage(RefreshResult.NotDue))
    assertEquals(
      "Design server rejected the manifest",
      designRefreshStatusMessage(RefreshResult.Rejected),
    )
    assertEquals("Couldn't reach design server", designRefreshStatusMessage(RefreshResult.Failed))
    assertEquals("Card design server is off", designRefreshStatusMessage(RefreshResult.Disabled))
  }
}
