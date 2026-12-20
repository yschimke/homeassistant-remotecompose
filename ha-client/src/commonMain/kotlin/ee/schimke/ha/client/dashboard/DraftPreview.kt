package ee.schimke.ha.client.dashboard

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * [draftId]'s changed part, as the sessions list's [AgentEditSession.preview] names the latest
 * draft's (`edit_sessions.overview` in the integration): the first section it changed against the
 * session's baseline (a section session's own section), else, for views without sections, the first
 * view whose cards changed. Worked out here from the configs [AgentEditSession] carries when read
 * through [AgentEdits.get] or [AgentEdits.watch], so any draft of the session (not only the newest)
 * can be drawn small, and an integration older than the list's preview still gets one. Null when
 * the draft isn't in the session (or was read without configs) or changed nothing that can be
 * drawn.
 */
fun AgentEditSession.draftPreview(draftId: String): AgentEditSession.Preview? {
  val draft = drafts.firstOrNull { it.id == draftId }?.config ?: return null
  val views = draft.views()
  val before = baseline.views()
  val places =
    scope?.takeIf { it.isSection }?.let { listOf(it.view!! to it.section!!) }
      ?: changedSections(before, views)
  for ((v, s) in places) {
    val section = views.getOrNull(v)?.sections()?.getOrNull(s) ?: continue
    return AgentEditSession.Preview(
      view = v,
      section = s,
      title = sectionLabel(section, s),
      cards = section.cards(),
    )
  }
  if (scope?.isSection == true) return null
  views.forEachIndexed { v, view ->
    val cards = view["cards"] as? JsonArray ?: return@forEachIndexed
    if (cards.isEmpty()) return@forEachIndexed
    if (before.getOrNull(v)?.get("cards") != cards)
      return AgentEditSession.Preview(
        view = v,
        section = null,
        title = viewLabel(views, v),
        cards = view.cards(),
      )
  }
  return null
}

/** How many sections [draftId] changed against the session's baseline: 0 when unknown. */
fun AgentEditSession.changedSectionCount(draftId: String): Int {
  val draft = drafts.firstOrNull { it.id == draftId }?.config ?: return 0
  return changedSections(baseline.views(), draft.views()).size
}

/** The (view, section) positions whose config differs, in order; an added section counts. */
private fun changedSections(before: List<JsonObject>, after: List<JsonObject>) = buildList {
  after.forEachIndexed { v, view ->
    val old = before.getOrNull(v)?.sections().orEmpty()
    view.sections().forEachIndexed { s, section ->
      if (s >= old.size || old[s] != section) add(v to s)
    }
  }
}

private fun JsonObject?.views(): List<JsonObject> =
  (this?.get("views") as? JsonArray)?.map { it as? JsonObject ?: JsonObject(emptyMap()) }.orEmpty()

private fun JsonObject.sections(): List<JsonObject> =
  (this["sections"] as? JsonArray)?.map { it as? JsonObject ?: JsonObject(emptyMap()) }.orEmpty()

private fun JsonObject.cards(): List<JsonObject> =
  (this["cards"] as? JsonArray)?.filterIsInstance<JsonObject>()?.take(MAX_PREVIEW_CARDS).orEmpty()

private fun JsonObject.string(name: String): String? =
  (this[name] as? JsonPrimitive)
    ?.takeIf { it.isString }
    ?.content
    ?.trim()
    ?.takeIf { it.isNotEmpty() }

/** A section's heading card's text, else its title, else its position. */
private fun sectionLabel(section: JsonObject, index: Int): String =
  section.cards().firstOrNull { it.string("type") == "heading" }?.string("heading")
    ?: section.string("title")
    ?: "Section ${index + 1}"

/** A view's name, only on a dashboard with more than one view. */
private fun viewLabel(views: List<JsonObject>, index: Int): String? =
  if (views.size < 2) null else views.getOrNull(index)?.string("title") ?: "View ${index + 1}"

/** As many cards as the list's preview carries. */
private const val MAX_PREVIEW_CARDS = 8
