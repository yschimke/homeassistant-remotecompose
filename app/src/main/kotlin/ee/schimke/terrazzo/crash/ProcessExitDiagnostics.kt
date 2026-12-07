package ee.schimke.terrazzo.crash

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build

/**
 * Inspects [ActivityManager.getHistoricalProcessExitReasons] on startup and reports memory- or
 * resource-triggered terminations once each to [CrashReporter.logEvent]. Covers Android 17 QPR2's
 * [ApplicationExitInfo.REASON_MEMORY_LIMITER] and [ApplicationExitInfo.REASON_ANOMALY], Android
 * 17's pre-QPR2 `REASON_OTHER` `"MemoryLimiter:..."` descriptions, and standard low-memory /
 * excessive-resource kills.
 */
internal object ProcessExitDiagnostics {
  private const val PREFS_NAME = "process_exit_diagnostics"
  private const val KEY_LAST_TIMESTAMP = "last_reported_timestamp"
  private const val MAX_EXITS = 5

  // Stable integer values from Android 17 QPR2 (SDK 37.2) ApplicationExitInfo so classification
  // works consistently across all API levels without referencing 37.2-only constants directly on
  // older builds.
  internal const val REASON_MEMORY_LIMITER = 17
  internal const val REASON_ANOMALY = 18

  /**
   * Call from a background thread during startup so SharedPreferences + ActivityManager I/O stay
   * off main.
   */
  fun reportRecentMemoryExits(context: Context, crashReporter: CrashReporter) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
    val am = context.getSystemService(ActivityManager::class.java) ?: return
    val exits =
      runCatching { am.getHistoricalProcessExitReasons(context.packageName, 0, MAX_EXITS) }
        .getOrNull() ?: return
    if (exits.isEmpty()) return

    val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val lastReported = prefs.getLong(KEY_LAST_TIMESTAMP, 0L)
    var newest = lastReported

    exits.asReversed().forEach { info ->
      val ts = info.timestamp
      if (ts <= lastReported) return@forEach
      if (ts > newest) newest = ts
      val kind = classifyExitReason(info.reason, info.description) ?: return@forEach
      crashReporter.logEvent(
        "process_exit_memory",
        mapOf(
          "reason" to kind,
          "pss_kb" to info.pss,
          "rss_kb" to info.rss,
          "importance" to info.importance.toLong(),
          "status" to info.status.toLong(),
        ),
      )
    }

    if (newest > lastReported) {
      prefs.edit().putLong(KEY_LAST_TIMESTAMP, newest).apply()
    }
  }

  internal fun classifyExitReason(reason: Int, description: String?): String? =
    when (reason) {
      REASON_MEMORY_LIMITER -> "memory_limiter"
      REASON_ANOMALY -> "anomaly"
      ApplicationExitInfo.REASON_LOW_MEMORY -> "low_memory"
      ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "excessive_resource_usage"
      ApplicationExitInfo.REASON_OTHER ->
        if (description?.contains("MemoryLimiter", ignoreCase = true) == true) {
          "memory_limiter_legacy"
        } else {
          null
        }
      else -> null
    }
}
