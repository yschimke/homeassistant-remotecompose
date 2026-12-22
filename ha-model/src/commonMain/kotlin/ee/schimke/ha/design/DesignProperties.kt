package ee.schimke.ha.design

/**
 * The generation properties a card declares for its design: the small set of **discrete** values
 * that change the document its converter emits — a domain, a `device_class`, an icon name, an
 * enum-like state index. Their canonical encoding ([shape]) is the template part of a [DesignKey],
 * so each distinct combination indexes its own template, on the server and in the local library
 * alike.
 *
 * Only strings and enum ints belong here, never continuous values: a float such as `numeric_state`
 * would create a template per reading. Anything continuous, and any text the card merely shows, is
 * a named binding instead. Hosts that can't receive pushed bindings (launcher widgets) pick the
 * template by these properties and then write the remaining binding values into the document (spike
 * S1).
 */
class DesignProperties private constructor(val values: Map<String, String>) {

  /** Canonical encoding: `name=value` pairs sorted by name, joined with `;`. */
  val shape: String
    get() = values.entries.joinToString(";") { (k, v) -> "$k=$v" }

  operator fun get(name: String): String? = values[name]

  /**
   * Whether a design published with these properties draws a card with [card]'s: the same names,
   * each value equal or [ANY]. A design that doesn't follow a property (a device pack's drawing
   * ignores the tile's state icon) publishes it as [ANY], so one key serves every value of it.
   */
  fun accepts(card: DesignProperties): Boolean =
    values.keys == card.values.keys && values.all { (k, v) -> v == ANY || v == card.values[k] }

  /** These properties with every one but [kept] set to [ANY]: see [accepts]. */
  fun anyExcept(kept: Set<String>): DesignProperties =
    DesignProperties(values.mapValues { (k, v) -> if (k in kept) v else ANY })

  /** These properties with [name], when they have it, set to [ANY]: see [accepts]. */
  fun anyOf(name: String): DesignProperties =
    if (name in values) DesignProperties(values + (name to ANY)) else this

  override fun equals(other: Any?): Boolean = other is DesignProperties && other.values == values

  override fun hashCode(): Int = values.hashCode()

  override fun toString(): String = "DesignProperties($shape)"

  /** Collects properties; only discrete kinds are offered. */
  class Builder internal constructor() {
    internal val values = mutableMapOf<String, String>()

    /** A string-valued property, such as a domain or an icon name. Null leaves it out. */
    fun string(name: String, value: String?) {
      if (value != null) values[checkName(name)] = checkValue(value)
    }

    /** An enum-like property, such as a state index. */
    fun enum(name: String, value: Int) {
      values[checkName(name)] = value.toString()
    }
  }

  companion object {
    /** The property holding the glyph a tile's entity draws in its state now. */
    const val STATE_ICON: String = "state_icon"

    /**
     * A published value meaning "any": the design draws a card whatever its value of that property
     * ([accepts]). Only a design chosen by id is matched this way; a card's own key never carries
     * it, and an automatic lookup stays exact.
     */
    const val ANY: String = "*"

    fun build(block: Builder.() -> Unit): DesignProperties =
      DesignProperties(sorted(Builder().apply(block).values))

    /** Decode a [shape]. */
    fun parse(shape: String): DesignProperties =
      DesignProperties(
        sorted(
          shape
            .split(';')
            .filter { it.isNotEmpty() }
            .associate { part ->
              val i = part.indexOf('=')
              require(i > 0) { "not a property: $part" }
              part.substring(0, i) to part.substring(i + 1)
            },
        ),
      )

    /** Sorted by name; `associate` keeps insertion order, so the result iterates in that order. */
    private fun sorted(values: Map<String, String>): Map<String, String> =
      values.entries.sortedBy { it.key }.associate { it.key to it.value }

    private fun checkName(name: String): String = name.also {
      require(it.isNotEmpty() && it.none { c -> c == ';' || c == '=' }) { "bad name: $it" }
    }

    private fun checkValue(value: String): String = value.also {
      require(it.none { c -> c == ';' }) { "bad value: $it" }
    }
  }
}
