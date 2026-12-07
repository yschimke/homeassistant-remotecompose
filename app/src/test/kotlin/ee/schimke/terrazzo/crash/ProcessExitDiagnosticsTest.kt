package ee.schimke.terrazzo.crash

import android.app.ApplicationExitInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ProcessExitDiagnosticsTest {
  @Test
  fun classifiesMemoryAndAnomalyExitReasons() {
    assertEquals(
      "memory_limiter",
      ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_MEMORY_LIMITER, null),
    )
    assertEquals(
      "anomaly",
      ProcessExitDiagnostics.classifyExitReason(ProcessExitDiagnostics.REASON_ANOMALY, "fd leak"),
    )
    assertEquals(
      "low_memory",
      ProcessExitDiagnostics.classifyExitReason(ApplicationExitInfo.REASON_LOW_MEMORY, null),
    )
    assertEquals(
      "excessive_resource_usage",
      ProcessExitDiagnostics.classifyExitReason(
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE,
        null,
      ),
    )
    assertEquals(
      "memory_limiter_legacy",
      ProcessExitDiagnostics.classifyExitReason(
        ApplicationExitInfo.REASON_OTHER,
        "MemoryLimiter:AnonSwap",
      ),
    )
  }

  @Test
  fun ignoresNonMemoryExitReasons() {
    assertNull(
      ProcessExitDiagnostics.classifyExitReason(ApplicationExitInfo.REASON_EXIT_SELF, null),
    )
    assertNull(
      ProcessExitDiagnostics.classifyExitReason(ApplicationExitInfo.REASON_USER_REQUESTED, null),
    )
    assertNull(
      ProcessExitDiagnostics.classifyExitReason(
        ApplicationExitInfo.REASON_OTHER,
        "system update",
      ),
    )
  }
}
