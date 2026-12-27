package ee.schimke.ha.design.adapter

import ee.schimke.ha.design.CardDesignSlots
import ee.schimke.ha.design.adapter.CardAdapter.Limits
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Evaluates a [CardAdapter]'s expressions over [variables]. A value is a string, a [Double], a
 * boolean, a list, a map, or null; an operation on something it can't use is null, never an error,
 * since a home's data may lack any field. Running out of [Limits] is an [AdapterException].
 *
 * Lists and maps are shared, not copied, so a few of them can stand for more than fits in memory.
 * Nothing here compares, hashes or prints one, which would walk all of it.
 */
internal class AdapterScope(
  private val home: AdapterHome,
  variables: Map<String, JsonElement>,
) {
  // The data is converted once, here: an expression only ever points into it.
  private val variables: MutableMap<String, Any?> =
    variables.mapValuesTo(HashMap()) { value(it.value) }
  /** The paths `get` looked up, and whether each has found anything yet. */
  private val found = LinkedHashMap<String, Boolean>()
  val neverFound: List<String>
    get() = found.filterValues { !it }.keys.toList()

  private var steps = 0
  private var depth = 0

  /** Evaluates each of [lets] in order and names it for those after it. */
  fun define(lets: JsonObject, path: String) {
    for ((name, expr) in lets) variables[name] = eval(expr, "$path.$name")
  }

  /** Runs [block] with [name] standing for [value], and whatever [block] defines gone after. */
  fun <T> with(name: String, value: Any?, lets: JsonObject = NO_LETS, block: () -> T): T {
    val names = lets.keys + name
    val saved = names.filter { it in variables }.associateWith { variables[it] }
    variables[name] = value
    try {
      return block()
    } finally {
      variables -= names
      variables += saved
    }
  }

  fun eval(expr: JsonElement?, path: String): Any? {
    if (++steps > Limits.STEPS) throw AdapterException(path, "takes too long")
    if (++depth > Limits.DEPTH) throw AdapterException(path, "is nested too deeply")
    try {
      return when (expr) {
        null -> null
        is JsonPrimitive -> value(expr)
        is JsonArray -> expr.map { eval(it, path) }
        is JsonObject -> {
          val (name, argument) = expr.entries.single()
          operate(name, argument, "$path.$name")
        }
      }
    } finally {
      depth--
    }
  }

  private fun operate(name: String, argument: JsonElement, path: String): Any? {
    fun args(): List<Any?> = (argument as JsonArray).map { eval(it, path) }
    fun numbers(): List<Double>? = args().map { number(it) ?: return null }
    return when (name) {
      "get" -> lookUp((argument as JsonPrimitive).content)
      "at" -> args().let { all -> all.drop(1).fold(all.first(), ::member) }
      "first" -> (argument as JsonArray).firstNotNullOfOrNull { eval(it, path) }
      "if" -> {
        val (condition, then, otherwise) = argument as JsonArray
        eval(if (truthy(eval(condition, path))) then else otherwise, path)
      }
      "and" -> (argument as JsonArray).all { truthy(eval(it, path)) }
      "or" -> (argument as JsonArray).any { truthy(eval(it, path)) }
      "not" -> !truthy(eval(argument, path))
      "eq" -> args().let { (a, b) -> !isContainer(a) && !isContainer(b) && a == b }
      "lt" -> numbers()?.let { (a, b) -> a < b } ?: false
      "in" ->
        args().let { (item, list) ->
          item != null && !isContainer(item) && list(list)?.contains(item) == true
        }
      "add" -> numbers()?.sum()
      "mul" -> numbers()?.reduce(Double::times)
      "sub" -> numbers()?.let { (a, b) -> a - b }
      "div" -> numbers()?.let { (a, b) -> if (b == 0.0) null else a / b }
      "min" -> numbers()?.min()
      "max" -> numbers()?.max()
      "cos" -> number(eval(argument, path))?.let { kotlin.math.cos(it * RADIANS) }
      "sin" -> number(eval(argument, path))?.let { kotlin.math.sin(it * RADIANS) }
      "concat" -> args().map { text(it) ?: return null }.joinToString("").take(MAX_STRING)
      "after" ->
        args().let { (whole, prefix) ->
          val start = prefix as? String
          (whole as? String)?.takeIf { start != null && it.startsWith(start) }?.drop(start!!.length)
        }
      "match" -> match(argument as JsonObject, path)
      "len" -> list(eval(argument, path))?.size?.toDouble()
      "flat" ->
        list(eval(argument, path))?.let { outer ->
          room(outer.sumOf { list(it)?.size?.toLong() ?: 1L }, path)
          outer.flatMap { list(it) ?: listOf(it) }
        }
      "map" -> each(argument, path) { list, item -> list.map { item(it, "to") } }
      "filter" -> each(argument, path) { list, item -> list.filter { truthy(item(it, "where")) } }
      "find" -> each(argument, path) { list, item -> list.find { truthy(item(it, "where")) } }
      "index" ->
        each(argument, path) { list, item -> list.associateBy { item(it, "by") as? String } - null }
      "entries" ->
        (eval(argument, path) as? Map<*, *>)?.let { data ->
          room(data.size.toLong(), path)
          data.map { (key, value) -> mapOf("key" to key, "value" to value) }
        }
      "box" ->
        list(eval(argument, path))?.let { points ->
          room(points.size.toLong(), path)
          box(points)
        }
      "entities" -> entities(argument as JsonObject, path)
      "entity" -> args().let { (id, field) -> entityField(id as? String, field as? String) }
      "device" -> args().let { (id, field) -> deviceField(id as? String, field as? String) }
      else -> throw AdapterException(path, "isn't an expression")
    }
  }

  private fun lookUp(path: String): Any? {
    val parts = path.split('.')
    return parts.drop(1).fold(variables[parts.first()], ::member).also {
      if (found[path] != true) found[path] = it != null
    }
  }

  /** [container]'s field, or its item, that [key] names. */
  private fun member(container: Any?, key: Any?): Any? =
    when (container) {
      is Map<*, *> -> (key as? String)?.let(container::get)
      is List<*> ->
        (key as? Double ?: (key as? String)?.toDoubleOrNull())?.toInt()?.let {
          container.getOrNull(it)
        }
      else -> null
    }

  private fun <T> each(
    argument: JsonElement,
    path: String,
    block: (list: List<Any?>, item: (value: Any?, field: String) -> Any?) -> T,
  ): T? {
    val spec = argument as JsonObject
    val list = list(eval(spec["in"], "$path.in")) ?: return null
    room(list.size.toLong(), path)
    val name = (spec["as"] as? JsonPrimitive)?.contentOrNull ?: "item"
    return block(list) { value, field ->
      with(name, value) { eval(spec[field], "$path.$field") }
    }
  }

  /** The value of the first of `cases` with a word that `text` contains, whatever its case. */
  private fun match(spec: JsonObject, path: String): Any? {
    val text = text(eval(spec["text"], "$path.text"))?.lowercase() ?: return null
    val case =
      (spec["cases"] as JsonArray).firstOrNull { case ->
        ((case as JsonArray)[0] as JsonArray).any { (it as JsonPrimitive).content in text }
      }
    return (case as? JsonArray)?.let { eval(it[1], path) }
  }

  /** The rectangle around a list of points: `x`, `y`, `w`, `h` and its centre `cx`, `cy`. */
  private fun box(points: List<Any?>): Map<String, Double>? {
    val all = points.mapNotNull(::point).takeIf { it.isNotEmpty() } ?: return null
    val x = all.minOf { it.first }
    val y = all.minOf { it.second }
    val w = all.maxOf { it.first } - x
    val h = all.maxOf { it.second } - y
    return mapOf("x" to x, "y" to y, "w" to w, "h" to h, "cx" to x + w / 2, "cy" to y + h / 2)
  }

  /**
   * The ids of the home's entities of a `device` or in an `area`, those of one `device_class` if it
   * is given, and with `domains` only those, in that order. An entity that only configures or
   * diagnoses its device comes last.
   */
  private fun entities(spec: JsonObject, path: String): List<String> {
    fun field(name: String) = spec[name]?.let { eval(it, "$path.$name") }
    val candidates =
      when {
        "device" in spec -> (field("device") as? String)?.let { home.entitiesByDevice[it] }
        "area" in spec ->
          (field("area") as? String)?.let { area -> home.entities.filter { it.areaId == area } }
        else -> null
      }.orEmpty()
    val deviceClass = field("device_class")
    val domains = list(field("domains"))
    return candidates
      .filter { deviceClass == null || it.deviceClass == deviceClass }
      .map { it to domains?.indexOf(CardDesignSlots.domainOf(it.entityId)) }
      .filter { (_, rank) -> rank == null || rank >= 0 }
      .sortedWith(compareBy({ (entity, _) -> entity.category != null }, { (_, rank) -> rank ?: 0 }))
      .map { (entity, _) -> entity.entityId }
  }

  private fun entityField(id: String?, field: String?): String? {
    val entity = home.entitiesById[id] ?: return null
    return when (field) {
      "id" -> entity.entityId
      "domain" -> CardDesignSlots.domainOf(entity.entityId)
      "device_class" -> entity.deviceClass
      "name" -> entity.name
      "icon" -> entity.icon
      "device" -> entity.deviceId
      "area" -> entity.areaId
      "category" -> entity.category
      else -> null
    }
  }

  private fun deviceField(id: String?, field: String?): String? {
    val device = home.devices[id] ?: return null
    return when (field) {
      "id" -> device.id
      "name" -> device.name
      "model" -> device.model
      "area" -> device.areaId
      else -> null
    }
  }

  fun number(value: Any?): Double? = (value as? Double)?.takeIf { it.isFinite() }

  fun text(value: Any?): String? =
    when (value) {
      is String -> value
      is Double -> if (value % 1.0 == 0.0) value.toLong().toString() else value.toString()
      else -> null
    }

  fun list(value: Any?): List<Any?>? = value as? List<Any?>

  /** A point: `[x, y]`, or an object with an `x` and a `y`. */
  fun point(value: Any?): Pair<Double, Double>? {
    val (x, y) =
      when (value) {
        is List<*> -> value.getOrNull(0) to value.getOrNull(1)
        else -> member(value, "x") to member(value, "y")
      }
    return (number(x) ?: return null) to (number(y) ?: return null)
  }

  fun truthy(value: Any?): Boolean =
    when (value) {
      null,
      false,
      0.0,
      "" -> false
      is List<*> -> value.isNotEmpty()
      else -> true
    }

  private fun isContainer(value: Any?): Boolean = value is List<*> || value is Map<*, *>

  /** Counts a walk over [size] items, before it is made. */
  private fun room(size: Long, path: String) {
    if (size > Limits.LIST) throw AdapterException(path, "is too long a list")
    steps += size.toInt()
  }

  companion object {
    private val NO_LETS = JsonObject(emptyMap())
    private const val RADIANS = 0.017453292519943295
    private const val MAX_STRING = 1_000

    /** How many arguments each expression that takes a list of them must have. */
    private val ARGUMENTS =
      mapOf(
        "at" to 2..8,
        "first" to 1..32,
        "if" to 3..3,
        "and" to 1..32,
        "or" to 1..32,
        "eq" to 2..2,
        "lt" to 2..2,
        "in" to 2..2,
        "add" to 1..32,
        "mul" to 1..32,
        "sub" to 2..2,
        "div" to 2..2,
        "min" to 1..32,
        "max" to 1..32,
        "concat" to 1..32,
        "after" to 2..2,
        "entity" to 2..2,
        "device" to 2..2,
      )

    /** Expressions of one argument. */
    private val SINGLE = setOf("not", "cos", "sin", "len", "flat", "entries", "box")

    /** The fields of expressions that take an object, and which of them they need. */
    private val OBJECTS =
      mapOf(
        "map" to (setOf("in", "as", "to") to setOf("in", "to")),
        "filter" to (setOf("in", "as", "where") to setOf("in", "where")),
        "find" to (setOf("in", "as", "where") to setOf("in", "where")),
        "index" to (setOf("in", "as", "by") to setOf("in", "by")),
        "entities" to (setOf("device", "area", "device_class", "domains") to emptySet()),
      )

    /** Throws [AdapterException] unless [expr] is an expression [eval] can run. */
    fun check(expr: JsonElement, path: String, depth: Int = 0) {
      if (depth > Limits.DEPTH) throw AdapterException(path, "is nested too deeply")
      if (expr is JsonPrimitive) return
      if (expr is JsonArray) {
        expr.forEachIndexed { i, item -> check(item, "$path[$i]", depth + 1) }
        return
      }
      val (name, argument) =
        (expr as JsonObject).entries.singleOrNull()
          ?: throw AdapterException(path, "isn't one expression")
      val here = "$path.$name"
      fun need(condition: Boolean, problem: String) {
        if (!condition) throw AdapterException(here, problem)
      }
      when (name) {
        "get" -> need((argument as? JsonPrimitive)?.isString == true, "isn't a path")
        "match" -> {
          val spec = argument as? JsonObject
          need(spec?.keys == setOf("text", "cases"), "needs a text and cases")
          check(spec!!.getValue("text"), "$here.text", depth + 1)
          val cases = spec["cases"] as? JsonArray
          need(cases != null, "needs a list of cases")
          for (case in cases!!) {
            val pair = case as? JsonArray
            need(
              pair?.size == 2 &&
                (pair[0] as? JsonArray)?.all { (it as? JsonPrimitive)?.isString == true } == true,
              "has a case that isn't [[words], value]",
            )
            check(pair!![1], here, depth + 1)
          }
        }
        in ARGUMENTS -> {
          val args = argument as? JsonArray
          val count = ARGUMENTS.getValue(name)
          need(args != null && args.size in count, "needs ${count.first} arguments")
          args!!.forEachIndexed { i, item -> check(item, "$here[$i]", depth + 1) }
        }
        in SINGLE -> check(argument, here, depth + 1)
        in OBJECTS -> {
          val (allowed, needed) = OBJECTS.getValue(name)
          val spec = argument as? JsonObject
          need(spec != null && allowed.containsAll(spec.keys), "takes only $allowed")
          need(spec!!.keys.containsAll(needed), "needs $needed")
          for ((field, value) in spec) {
            if (field == "as") need((value as? JsonPrimitive)?.isString == true, "has no name")
            else check(value, "$here.$field", depth + 1)
          }
        }
        else -> throw AdapterException(here, "isn't an expression")
      }
    }

    private fun value(json: JsonElement): Any? =
      when (json) {
        JsonNull -> null
        is JsonPrimitive ->
          if (json.isString) json.content
          else json.booleanOrNull ?: json.contentOrNull?.toDoubleOrNull()
        is JsonArray -> json.map(::value)
        is JsonObject -> json.mapValues { value(it.value) }
      }
  }
}
