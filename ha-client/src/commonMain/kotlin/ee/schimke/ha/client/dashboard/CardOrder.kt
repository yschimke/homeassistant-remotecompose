package ee.schimke.ha.client.dashboard

import kotlinx.serialization.json.JsonObject

/** Only a fixed vocabulary leaves the editor, even for custom cards and unusual entity IDs. */
class CardOrder(cards: List<JsonObject>) {
  private val categories = cards.map { card ->
    val domain = DashboardDraft.primaryEntity(card)?.substringBefore('.')
    when (domain) {
      "light",
      "switch",
      "fan",
      "climate",
      "cover",
      "media_player",
      "weather",
      "sensor",
      "binary_sensor",
      "scene",
      "button",
      "input_boolean" -> domain
      else -> "other"
    }
  }

  val original = (1..cards.size).toList()
  val grouped = original.groupBy { categories[it - 1] }.values.flatten()
  val controlsFirst = original.sortedBy { categories[it - 1] in readings }
  val prompt = buildString {
    appendLine("Suggest a better phone dashboard order. Group similar controls together.")
    appendLine("Reply only with comma-separated card numbers, using every number once.")
    categories.forEachIndexed { i, category -> appendLine("${i + 1}. $category") }
  }

  fun parse(reply: String): List<Int>? {
    if (reply.length > original.size * 12) return null
    val order = reply.split(',').map { it.trim().toIntOrNull() ?: return null }
    return order.takeIf { it.sorted() == original }
  }

  private companion object {
    val readings = setOf("sensor", "binary_sensor", "weather", "other")
  }
}
