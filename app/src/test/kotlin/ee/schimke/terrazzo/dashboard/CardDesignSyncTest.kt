package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.client.design.RefreshResult
import ee.schimke.terrazzo.designRefreshStatusMessage
import kotlin.test.Test
import kotlin.test.assertEquals

class CardDesignSyncTest {

  @Test
  fun combineRefreshResultsPrefersUpdatesAndSurfacesFallbackFailures() {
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

  @Test
  fun designRefreshStatusMessageMapsEveryRefreshResult() {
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
