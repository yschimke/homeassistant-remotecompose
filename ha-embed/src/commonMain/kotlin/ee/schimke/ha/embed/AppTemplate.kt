package ee.schimke.ha.embed

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * An app's screen as data: which of the home's devices to look for, and the cards to draw for each.
 * It ships in the app; a maker who wants to change it between versions can also serve it.
 * [planHome] turns it into cards for one home. `docs/embedding.md` describes the format.
 *
 * It is data, not code: it picks among the entities the app's [HomeScope] allows and says how they
 * look. Nothing in it can add to that scope.
 */
@Serializable
data class AppTemplate(
  /** Which app this is for: a template for another is refused. */
  val id: String,
  /** The format's version. An app keeps the template it has when it can't read a newer one. */
  val schema: Int = SCHEMA,
  /** This template's own version, for a person to read. */
  val version: String? = null,
  val title: String? = null,
  /** The card style ([ee.schimke.ha.rc.components.HaUberTheme]) cards are drawn in. */
  val style: String = DEFAULT_STYLE,
  val groups: List<TemplateGroup> = emptyList(),
  /** Said when no group finds anything. */
  val empty: String? = null,
) {
  companion object {
    /** The newest format this library reads. */
    const val SCHEMA = 1

    /**
     * Home Assistant's own look, and the one style whose colours follow the app's [HomeCardColors].
     */
    const val DEFAULT_STYLE = "home-assistant"

    private val json = Json {
      ignoreUnknownKeys = true
      isLenient = true
    }

    /**
     * The template in [text], for the app [appId].
     *
     * @throws TemplateException when it isn't one this app can use.
     */
    fun parse(text: String, appId: String): AppTemplate {
      val template =
        try {
          json.decodeFromString(serializer(), text)
        } catch (e: IllegalArgumentException) {
          throw TemplateException("not a template: ${e.message}")
        }
      if (template.schema > SCHEMA) {
        throw TemplateException("schema ${template.schema} needs a newer app (it reads $SCHEMA)")
      }
      if (template.id != appId) {
        throw TemplateException("a template for ${template.id}, not $appId")
      }
      template.groups.forEachIndexed { index, group -> group.check(index) }
      return template
    }
  }
}

class TemplateException(message: String) : IllegalArgumentException(message)

/** One kind of thing on the screen, and the cards each of it gets. */
@Serializable
data class TemplateGroup(
  val title: String? = null,
  /** What [cards] are repeated for. */
  val each: Each = Each.Device,
  /** Which entities count. A device counts when one of its entities does. */
  val match: EntityMatch = EntityMatch(),
  /**
   * The entities [cards] name, by the name they use. For [Each.Device], each is looked for among
   * the device's entities, and a device without one that isn't optional is left out.
   */
  val entities: Map<String, EntityMatch> = emptyMap(),
  /** Tests an item has to pass to be shown, on its state now. */
  val where: List<StateTest> = emptyList(),
  val sort: Sort? = null,
  val limit: Int? = null,
  /** Lovelace card configs, with placeholders. */
  val cards: List<JsonObject>,
) {
  /** The names [cards] may use before the dot in `{light.name}`. */
  internal val names: Set<String>
    get() =
      entities.keys +
        when (each) {
          Each.Device -> setOf(DEVICE, AREA)
          Each.Entity -> setOf(ENTITY, DEVICE, AREA)
          Each.All -> setOf(ENTITIES)
        }

  internal fun check(index: Int) {
    val where = "group ${index + 1}"
    if (cards.isEmpty()) throw TemplateException("$where has no cards")
    if (limit != null && limit < 0) throw TemplateException("$where has a limit below 0")
    if (each != Each.Device && entities.isNotEmpty()) {
      throw TemplateException("$where: only a group for each device names entities")
    }
    val used = buildSet { cards.forEach { collectPlaceholders(it) } }
    val unknown = used.map { it.substringBefore('.') }.firstOrNull { it !in names }
    if (unknown != null) throw TemplateException("$where uses {$unknown}, which it doesn't name")
    val tested = this.where.mapNotNull { it.entity } + listOfNotNull(sort?.entity)
    tested.firstOrNull { it !in names }?.let { throw TemplateException("$where tests $it") }
  }

  internal companion object {
    const val DEVICE = "device"
    const val AREA = "area"
    const val ENTITY = "entity"
    const val ENTITIES = "entities"

    /**
     * A key any card may have, whose placeholders only have to be there: a picture card with
     * `"require": "{entity.entity_picture}"` is left out while there is no picture.
     */
    const val REQUIRE = "require"
  }
}

@Serializable
enum class Each {
  /** Once for each device. */
  @SerialName("device") Device,
  /** Once for each entity, `{entity}`. */
  @SerialName("entity") Entity,
  /** Once, for all of them: `{entities}` is their list. */
  @SerialName("all") All,
}

/**
 * An entity by what it is; every field that is set has to fit. Text compares without case, and
 * `!bambu_lab` fits anything but `bambu_lab`.
 */
@Serializable
data class EntityMatch(
  val integration: String? = null,
  val domain: String? = null,
  @SerialName("device_class") val deviceClass: String? = null,
  /** The integration's own name for what this entity is (`print_progress`), in any language. */
  @SerialName("translation_key") val translationKey: String? = null,
  val manufacturer: String? = null,
  /** The device's model, with `*` for any text. */
  val model: String? = null,
  /** The entity's id, with `*` for any text: for an integration that sets no translation key. */
  @SerialName("entity_id") val entityId: String? = null,
  /** For a named entity: whether an item without it is shown anyway, without what names it. */
  val optional: Boolean = false,
)

/** A test of a state: of [entity], or the item's own when it is null. */
@Serializable
data class StateTest(
  val entity: String? = null,
  /** One of these states. */
  val state: List<String>? = null,
  /** None of these states. */
  val not: List<String>? = null,
  val above: Double? = null,
  val below: Double? = null,
)

@Serializable
data class Sort(val by: By = By.Name, val entity: String? = null, val descending: Boolean = false) {
  @Serializable
  enum class By {
    @SerialName("name") Name,
    @SerialName("state") State,
    @SerialName("area") Area,
    @SerialName("changed") Changed,
  }
}

/**
 * `{name}` or `{name.part}`, but not Jinja's `{{ … }}`, which a markdown card may hold. Written
 * without look-behind, which not every target's regex has.
 */
internal val PLACEHOLDER = Regex("""(\{\{.*?\}\})|\{([a-z][a-z0-9_]*(?:\.[a-z_]+)?)\}""")

private fun MutableSet<String>.collectPlaceholders(element: JsonElement) {
  when (element) {
    is JsonObject -> element.values.forEach { collectPlaceholders(it) }
    is JsonArray -> element.forEach { collectPlaceholders(it) }
    is JsonPrimitive ->
      if (element.isString) {
        PLACEHOLDER.findAll(element.contentOrNull.orEmpty()).forEach { found ->
          found.groups[2]?.value?.let(::add)
        }
      }
  }
}
