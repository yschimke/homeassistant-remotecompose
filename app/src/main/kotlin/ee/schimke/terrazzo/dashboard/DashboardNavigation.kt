package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.model.Dashboard

/**
 * The index of the view [segment] names in this dashboard, as HA resolves it: a view's `path`, else
 * its position. A null segment is the first view.
 */
fun Dashboard.viewIndexOf(segment: String?): Int? {
  if (views.isEmpty()) return null
  if (segment == null) return 0
  views
    .indexOfFirst { it.path == segment }
    .takeIf { it >= 0 }
    ?.let {
      return it
    }
  return segment.toIntOrNull()?.takeIf { it in views.indices }
}

/**
 * An app-relative [path] (`/history`) against the Home Assistant [baseUrl], null when there is no
 * http(s) base to resolve it against; any other link is returned as it is.
 */
fun resolveAgainstBase(baseUrl: String?, path: String): String? {
  if (!path.startsWith("/") || path.startsWith("//")) return path
  val base =
    baseUrl?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return null
  return base.trimEnd('/') + path
}
