package ee.schimke.ha.model

/**
 * A Lovelace `navigate` path (`/dashboard-bambu/p2s`, `/lovelace/0`, `/config/areas`) split into
 * the dashboard and view it names. HA serves the default dashboard at `lovelace`, which the app
 * keys as a null url path; the query string and fragment are dropped.
 */
data class LovelacePath(val dashboard: String, val view: String?) {
  /** The app's url path for [dashboard]: null for HA's default dashboard. */
  val dashboardUrlPath: String?
    get() = dashboard.takeIf { it != DEFAULT_DASHBOARD }

  /** Whether this path is inside the dashboard the app keys as [urlPath]. */
  fun isIn(urlPath: String?): Boolean = dashboardUrlPath == urlPath

  companion object {
    const val DEFAULT_DASHBOARD = "lovelace"

    /** Null for a path that isn't app-relative (`https://…`, `//host/…`) or names nothing. */
    fun parse(path: String): LovelacePath? {
      if (!path.startsWith("/") || path.startsWith("//")) return null
      val segments =
        path.substringBefore('#').substringBefore('?').split('/').filter { it.isNotEmpty() }
      val dashboard = segments.firstOrNull() ?: return null
      return LovelacePath(dashboard, segments.getOrNull(1))
    }
  }
}
