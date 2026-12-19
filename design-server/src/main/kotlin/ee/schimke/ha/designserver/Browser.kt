package ee.schimke.ha.designserver

import ee.schimke.ha.design.CardDesignFiles
import ee.schimke.ha.design.DesignKey
import io.ktor.http.Parameters
import java.net.URLEncoder
import java.time.Instant
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * A design's theme, split: baked themes are `baked:<style>:<light|dark>`, card styles with their
 * own palette `style:<card style>:<light|dark>`, which the browser lists as that style.
 */
data class ThemeParts(val style: String, val mode: String?) {
  /** Host modes where this palette is available; console uses its fixed look in either mode. */
  val availableModes: List<String>
    get() =
      if (style == "console" && mode == "dark") listOf("light", "dark") else listOfNotNull(mode)

  companion object {
    fun of(key: DesignKey): ThemeParts {
      val parts = key.theme.split(':')
      return if (parts.size == 3 && (parts[0] == "baked" || parts[0] == "style"))
        ThemeParts(parts[1], parts[2])
      else ThemeParts(key.theme, null)
    }
  }
}

/**
 * The browser's filter, from query parameters: card type, theme style, light/dark, a text search
 * over type and properties, which preview to show, and whether to show it on approximate watch
 * screens too ([wear]: [Pages.wearPanes]). With [defaults], an unset style and mode pick the
 * library's first style and that style's first mode, so the first page shows each shape once,
 * including for styles that only have a dark palette.
 *
 * On a pull request's channel, [changes] keeps only the designs that differ from the published
 * library ([LibraryDiff]) in that way, and [compare] shows the published picture beside each
 * changed one.
 */
data class BrowserFilter(
  val cardType: String?,
  val style: String?,
  val mode: String?,
  val query: String?,
  val preview: Preview,
  val wear: Boolean = false,
  val changes: Changes? = null,
  val compare: Boolean = false,
  /** Play each design in the browser's player instead of showing its picture ([Pages.live]). */
  val live: Boolean = false,
) {
  enum class Preview {
    Example,
    Template,
  }

  /** Which of a pull request's designs to keep, by how they differ from the published ones. */
  enum class Changes(val param: String, val label: String) {
    Changed("changed", "Any change"),
    Picture("picture", "Picture changed"),
    Document("document", "Document only"),
    Added("added", "New"),
    Removed("removed", "Removed"),
  }

  /** [library]'s designs this filter keeps; [diff] is what [changes] reads, absent on main. */
  fun apply(library: DesignLibrary, diff: LibraryDiff? = null): List<LibraryDesign> =
    library.designs.filter { design -> matches(design) && keepsChange(diff?.of(design)) }

  /** The published designs [diff] removes that this filter keeps. */
  fun removed(diff: LibraryDiff?): List<LibraryDesign> =
    if (diff == null || changes !in setOf(null, Changes.Changed, Changes.Removed)) emptyList()
    else diff.removed.filter(::matches)

  private fun matches(design: LibraryDesign): Boolean {
    val theme = ThemeParts.of(design.key)
    return (cardType == null || design.key.cardType == cardType) &&
      (style == null || theme.style == style) &&
      (mode == null || mode in theme.availableModes) &&
      (query == null ||
        design.key.cardType.contains(query, ignoreCase = true) ||
        design.key.shape.contains(query, ignoreCase = true))
  }

  private fun keepsChange(change: LibraryDiff.Change?): Boolean =
    when (changes) {
      null -> true
      Changes.Changed -> change != null && change != LibraryDiff.Change.Unchanged
      Changes.Picture -> change == LibraryDiff.Change.Picture
      Changes.Document -> change == LibraryDiff.Change.Document
      Changes.Added -> change == LibraryDiff.Change.Added
      Changes.Removed -> false
    }

  /** This filter as a query string, with [change] applied: for links that keep the rest. */
  fun query(change: BrowserFilter.() -> BrowserFilter = { this }): String {
    val f = change()
    val params =
      listOfNotNull(
        "type" to (f.cardType ?: ALL),
        "style" to (f.style ?: ALL),
        "mode" to (f.mode ?: ALL),
        f.query?.let { "q" to it },
        ("preview" to "template").takeIf { f.preview == Preview.Template },
        ("wear" to "1").takeIf { f.wear },
        f.changes?.let { "changes" to it.param },
        ("compare" to "1").takeIf { f.compare },
        ("live" to "1").takeIf { f.live },
      )
    return params.joinToString("&") { (k, v) -> "$k=${URLEncoder.encode(v, Charsets.UTF_8)}" }
  }

  companion object {
    const val ALL = "all"

    /** The query keys the browser reads. */
    val KEYS = setOf("type", "style", "mode", "q", "preview", "wear", "changes", "compare", "live")

    fun from(params: Parameters, library: DesignLibrary, defaults: Boolean): BrowserFilter {
      fun param(name: String, default: String?): String? =
        when (val value = params[name]?.trim()) {
          null,
          "" -> default
          ALL -> null
          else -> value
        }
      val firstStyle = library.designs.firstOrNull()?.let { ThemeParts.of(it.key).style }
      val style = param("style", firstStyle.takeIf { defaults })
      val firstMode =
        library.designs
          .map { ThemeParts.of(it.key) }
          .firstOrNull { (style == null || it.style == style) && it.mode != null }
          ?.mode
      return BrowserFilter(
        cardType = param("type", null),
        style = style,
        mode = param("mode", firstMode.takeIf { defaults }),
        query = param("q", null),
        preview = if (params["preview"] == "template") Preview.Template else Preview.Example,
        wear = params["wear"] == "1",
        changes = Changes.entries.firstOrNull { it.param == params["changes"] },
        compare = params["compare"] == "1",
        live = params["live"] == "1",
      )
    }
  }
}

/** The JSON API: the browser's data for tools and scripts. */
object Api {
  private val json = Json { prettyPrint = true }

  fun list(library: DesignLibrary, designs: List<LibraryDesign>): String =
    json.encodeToString(
      JsonObject.serializer(),
      buildJsonObject {
        put("serial", library.manifest.serial)
        put("count", designs.size)
        putJsonArray("designs") { designs.forEach { add(summary(it)) } }
      },
    )

  fun detail(library: DesignLibrary, design: LibraryDesign): String {
    val decoded = library.decode(design)
    return json.encodeToString(
      JsonObject.serializer(),
      buildJsonObject {
        summary(design).forEach { (k, v) -> put(k, v) }
        putJsonArray("bindings") {
          decoded.bindings.forEach { b ->
            add(
              buildJsonObject {
                put("name", b.name)
                put("type", b.type)
              },
            )
          }
        }
        put("operations", decoded.operations)
        putJsonArray("violations") { decoded.violations.forEach { add(JsonPrimitive(it)) } }
        decoded.error?.let { put("error", it) }
        design.catalog?.example?.let { example ->
          putJsonObject("example") {
            put("source", example.source)
            put("card", example.card)
          }
        }
      },
    )
  }

  private fun summary(design: LibraryDesign): JsonObject = buildJsonObject {
    put("id", design.id)
    put("sha256", design.entry.sha256)
    put("blob", "${design.paths.api}/blobs/${design.entry.sha256}.rc")
    put("source", design.paths.page("/api/designs/${design.id}/source.uid"))
    put("key", Json.encodeToJsonElement(DesignKey.serializer(), design.key))
    putJsonObject("properties") { design.properties.forEach { (k, v) -> put(k, v) } }
    put("slots", design.entry.slots)
    put("bytes", design.entry.bytes)
    put("revoked", design.entry.revoked)
    putJsonObject("previews") {
      design.catalog?.previews?.example?.let { put("example", "${design.paths.api}/$it") }
      design.catalog?.previews?.template?.let { put("template", "${design.paths.api}/$it") }
    }
  }
}

/** The template browser's HTML. Server-rendered, no scripts: it works from a phone too. */
object Pages {
  fun browser(
    library: DesignLibrary,
    filter: BrowserFilter,
    /** Every channel the server serves ([LibraryChannels]): the in-flight pull requests to pick. */
    channels: List<LibraryChannels.ChannelInfo> = emptyList(),
    /** How this channel differs from the published library; null on main. */
    diff: LibraryDiff? = null,
    /**
     * UI Builder's page for the served catalog ([UiBuilderConfig.catalogUrl]), where the server has
     * one: the one way in from the Home Assistant add-on's panel, which always opens `/designs`.
     */
    uiBuilderUrl: String? = null,
  ): String {
    val paths = library.paths
    val designs = filter.apply(library, diff)
    val removed = filter.removed(diff)
    val all = library.designs
    val types = all.map { it.key.cardType }.distinct().sorted()
    val styles = all.map { ThemeParts.of(it.key).style }.distinct()
    val modes = all.flatMap { ThemeParts.of(it.key).availableModes }.distinct()
    val shapes = all.map { it.key.cardType to it.key.shape }.distinct().size
    return page("Card designs") {
      append(
        "<nav><a href=\"/\">← Terrazzo</a></nav><header><h1>Card designs</h1><p class=\"stats\">",
      )
      append("${all.size} designs · $shapes shapes · ${types.size} card types · ")
      append(
        "${all.map { it.entry.sha256 }.distinct().size} blobs (${kib(library.totalBlobBytes)}) · ",
      )
      append(
        "serial ${library.manifest.serial} · generated ${date(library.manifest.generatedAtEpochMs)}",
      )
      append(
        "</p><p class=\"hint\">App design server URL: <code>&lt;this host&gt;${esc(paths.api)}</code> · " +
          "<a href=\"/schema\">Schema from a card's JSON</a></p>",
      )
      uiBuilderUrl?.let {
        append("<p class=\"ui-builder\"><a href=\"${esc(it)}\">Open UI Builder</a></p>")
      }
      channelBanner(library)
      diff?.let { changeSummary(it, filter) }
      channelPicker(channels, paths.channel)
      append("</header>")

      append("<form class=\"filters\" method=\"get\" action=\"/designs\">")
      if (!paths.isMain)
        append("<input type=\"hidden\" name=\"channel\" value=\"${esc(paths.channel)}\">")
      select("type", "Card", types, filter.cardType)
      select("style", "Theme", styles, filter.style)
      select("mode", "Mode", modes, filter.mode)
      append(
        "<label>Search <input type=\"search\" name=\"q\" value=\"${esc(filter.query.orEmpty())}\" placeholder=\"type or property\"></label>",
      )
      append("<label>Preview <select name=\"preview\">")
      option("example", "With example values", filter.preview == BrowserFilter.Preview.Example)
      option("template", "Template placeholders", filter.preview == BrowserFilter.Preview.Template)
      append("</select></label>")
      append(
        "<label><input type=\"checkbox\" name=\"wear\" value=\"1\"" +
          (if (filter.wear) " checked" else "") +
          "> On a watch</label>",
      )
      append(
        "<label><input type=\"checkbox\" name=\"live\" value=\"1\"" +
          (if (filter.live) " checked" else "") +
          "> Live</label>",
      )
      if (diff != null) {
        append("<label>Changes <select name=\"changes\">")
        option(BrowserFilter.ALL, "All", filter.changes == null)
        BrowserFilter.Changes.entries.forEach { option(it.param, it.label, it == filter.changes) }
        append("</select></label>")
        append(
          "<label><input type=\"checkbox\" name=\"compare\" value=\"1\"" +
            (if (filter.compare) " checked" else "") +
            "> Before and after</label>",
        )
      }
      append("<button type=\"submit\">Apply</button></form>")

      append(
        "<p class=\"count\">${designs.size} shown" +
          (if (removed.isNotEmpty()) " · ${removed.size} removed" else "") +
          "</p>",
      )
      if (filter.live) liveControls()
      if (designs.isEmpty() && removed.isEmpty()) {
        append("<p class=\"empty\">No designs match.</p>")
        val styleModes =
          all
            .map { ThemeParts.of(it.key) }
            .filter { it.style == filter.style }
            .flatMap { it.availableModes }
            .distinct()
        if (filter.mode != null && styleModes.isNotEmpty() && filter.mode !in styleModes) {
          append(
            "<p class=\"mode-hint\">Theme <b>${esc(filter.style.orEmpty())}</b> has no " +
              "${esc(filter.mode)} designs in this library. Available modes: ",
          )
          append(
            styleModes.joinToString(", ") { mode ->
              "<a href=\"${esc(paths.page("/designs", filter.query { copy(mode = mode) }))}\">${esc(mode)}</a>"
            },
          )
          append(".</p>")
        }
        append(
          "<p><a href=\"${esc(paths.page("/designs", "type=all&style=all&mode=all"))}\">Clear all filters</a></p>",
        )
      }
      for ((type, group) in designs.groupBy { it.key.cardType }.toSortedMap()) {
        append(
          "<section><h2 id=\"${esc(type)}\">${esc(type)} <span>${group.size}</span></h2><div class=\"grid\">",
        )
        for (design in group) {
          val change = diff?.of(design)
          tile(
            design,
            filter.preview,
            wear = filter.wear,
            live = library.takeIf { filter.live },
            change = change,
            before =
              // Only a picture change has a different picture to show beside it.
              diff?.before(design).takeIf {
                filter.compare && change == LibraryDiff.Change.Picture
              },
          )
        }
        append("</div></section>")
      }
      if (removed.isNotEmpty()) {
        append(
          "<section><h2 id=\"removed\">Removed <span>${removed.size}</span></h2>" +
            "<p class=\"muted\">In the published library, with no design for the same key here: " +
            "merging this pull request takes them away.</p><div class=\"grid\">",
        )
        for (design in removed) tile(design, filter.preview, removed = true)
        append("</div></section>")
      }
      if (filter.live) liveScript()
    }
  }

  fun detail(
    library: DesignLibrary,
    design: LibraryDesign,
    editor: EditorState = EditorState.Off,
    /** Whether [editor] may edit the library's own designs ([LibrarySources.mayEdit]). */
    libraryEditor: Boolean = false,
    wear: Boolean = false,
    /** How this channel differs from the published library; null on main. */
    diff: LibraryDiff? = null,
  ): String {
    val decoded = library.decode(design)
    val key = design.key
    val theme = ThemeParts.of(key)
    val paths = library.paths
    return page("${key.cardType} · card design") {
      append(
        "<nav><a href=\"${esc(paths.page("/designs", "type=${enc(key.cardType)}&style=all&mode=all"))}\">← ${esc(key.cardType)} designs</a></nav>",
      )
      channelBanner(library)
      val change = diff?.of(design)
      append("<h1>${esc(key.cardType)}</h1>")
      if (change != null) append("<p>${badge(change)}</p>")
      append("<p class=\"chips\">")
      design.properties.forEach { (k, v) -> append(chip(k, v)) }
      if (design.properties.isEmpty())
        append("<span class=\"muted\">no generation properties</span>")
      append("</p>")

      append("<div class=\"previews\">")
      design.catalog?.previews?.example?.let { figure("${paths.api}/$it", "With example values") }
      design.catalog?.previews?.template?.let {
        figure("${paths.api}/$it", "Template placeholders")
      }
      if (design.catalog == null)
        append("<p class=\"muted\">No previews: this library has no catalog.</p>")
      append("</div>")
      append(
        "<h2>Live</h2><p class=\"muted\">This design in the web player with its example values. " +
          "<b>Change values</b> swaps them for others and back, so you see how it moves when a " +
          "card's data changes. <b>Ambient</b> sets the host's ambient flag, as a watch in " +
          "always-on would (<a href=\"https://github.com/yschimke/homeassistant-remotecompose/" +
          "blob/main/docs/architecture/ambient-mode.md\">ambient mode</a>).</p>",
      )
      liveControls()
      append("<div class=\"live big\"${liveAttributes(library, design)}>")
      design.catalog?.previews?.example?.let {
        append("<img src=\"${paths.api}/$it\" alt=\"${esc(key.cardType)} preview\">")
      }
      append("</div>")
      liveScript()
      val before = diff?.before(design)
      if (before != null && change != LibraryDiff.Change.Unchanged) {
        append("<h2>Published</h2><div class=\"previews\">")
        before.catalog?.previews?.example?.let {
          figure("${before.paths.api}/$it", "With example values, published")
        }
        before.catalog?.previews?.template?.let {
          figure("${before.paths.api}/$it", "Template placeholders, published")
        }
        append("</div>")
        if (before.entry.sha256 != design.entry.sha256)
          append(
            "<p class=\"muted\">Document <a href=\"${before.paths.api}/blobs/${before.entry.sha256}.rc\">" +
              "<code>${before.entry.sha256.take(12)}</code></a> · ${kib(before.entry.bytes.toLong())} " +
              "→ <code>${design.entry.sha256.take(12)}</code> · ${kib(design.entry.bytes.toLong())}</p>",
          )
      }
      design.catalog?.previews?.example?.let { example ->
        if (wear) {
          append("<h2>On a watch</h2>")
          wearPanes("${paths.api}/$example", key.cardType)
          append(
            "<p class=\"muted\"><a href=\"${esc(paths.design(design.id))}\">Hide the watch</a></p>",
          )
        } else {
          append(
            "<p class=\"muted\"><a href=\"${esc(paths.design(design.id, "wear=1"))}\">On a watch</a>: " +
              "this design as Small and Large Wear widgets, roughly</p>",
          )
        }
      }

      append("<h2>Key</h2><table>")
      row("Card type", esc(key.cardType))
      row("Variant", esc(key.variant))
      row("Surface", esc(key.surface.wire))
      row("Theme", esc(theme.style) + (theme.mode?.let { " · ${esc(it)}" } ?: ""))
      row("RemoteCompose API level", key.rcApiLevel.toString())
      row("Shape", "<code>${esc(key.shape.ifEmpty { "(none)" })}</code>")
      row("Slots", design.entry.slots.toString())
      row(
        "Blob",
        "<a href=\"${paths.api}/blobs/${design.entry.sha256}.rc\"><code>${design.entry.sha256}</code></a> · ${kib(design.entry.bytes.toLong())}",
      )
      if (design.entry.revoked) row("Status", "<strong>revoked</strong>")
      append("</table>")

      val siblings = library.siblings(design)
      if (siblings.isNotEmpty()) {
        append("<h2>Other themes</h2><div class=\"grid small\">")
        for (sibling in siblings) tile(sibling, BrowserFilter.Preview.Example, compact = true)
        append("</div>")
      }

      append("<h2>Bindings <span>${decoded.bindings.size}</span></h2>")
      append(
        "<p class=\"muted\">Named values a client pushes to show a card's values. <code>&lt;domain&gt;.s&lt;N&gt;</code> is slot N's entity; <code>card.*</code> is the card's own config.</p>",
      )
      if (decoded.error != null)
        append("<p class=\"error\">Couldn't decode the template: ${esc(decoded.error)}</p>")
      if (decoded.bindings.isNotEmpty()) {
        append("<table><tr><th>Name</th><th>Type</th></tr>")
        for (b in decoded.bindings) append(
          "<tr><td><code>${esc(b.name)}</code></td><td>${esc(b.type)}</td></tr>",
        )
        append("</table>")
      }

      append("<h2>Document</h2><table>")
      row("Operations", decoded.operations.toString())
      row(
        "Mobile-app op set",
        if (decoded.violations.isEmpty()) "valid"
        else
          "<span class=\"error\">${decoded.violations.size} violations</span><ul>" +
            decoded.violations.take(20).joinToString("") { "<li>${esc(it)}</li>" } +
            "</ul>",
      )
      append("</table>")
      if (decoded.sizeByOperation.isNotEmpty()) {
        append("<details><summary>Bytes by operation</summary><table>")
        decoded.sizeByOperation.forEach { (op, bytes) ->
          append("<tr><td>${esc(op)}</td><td>$bytes</td></tr>")
        }
        append("</table></details>")
      }

      design.catalog?.example?.let { example ->
        append(
          "<h2>Example card</h2><p class=\"muted\">From <code>${esc(example.source)}</code>: a card whose generation properties give this shape.</p>",
        )
        append(
          "<pre>${esc(prettyJson.encodeToString(JsonObject.serializer(), example.card))}</pre>",
        )
      }
      append("<h2>Design it</h2>")
      val drawnFromSource = key.cardType in library.sources
      append(
        "<p class=\"muted\">The card's data contract — its slots and every binding with an example " +
          "value — as <a href=\"${esc(paths.page("/api/designs/${design.id}/schema"))}\">JSON</a>. " +
          "Its editable source, to fork in UI Builder: " +
          "<a href=\"${esc(paths.page("/api/designs/${design.id}/source.uid"))}\">" +
          "<code>source.uid</code></a>" +
          (if (drawnFromSource)
            " (the UI Builder design this card type is drawn from: every theme of it).</p>"
          else
            " (rebuilt from Home Assistant card components in this design's theme, so close to " +
              "it rather than identical).</p>"),
      )
      // A pull request's designs are a preview: forking and editing start from main's.
      if (paths.isMain)
        designButton(editor, "design", design.id, CardSchema.fromDesign(library, design))
      if (paths.isMain && drawnFromSource && libraryEditor) {
        append(
          "<form method=\"post\" action=\"/library/${enc(key.cardType)}/edit\">" +
            "<button type=\"submit\">Edit the library design</button> <span class=\"muted\">" +
            "Each save is published to every ${esc(key.cardType)} in the library within a minute, " +
            "and imported into the repository as a pull request " +
            "(<a href=\"/api/library/sources/${enc(CardDesignFiles.fileName(key.cardType))}\">" +
            "current source</a>)." +
            "</span></form>",
        )
      }
      append(
        "<p class=\"muted\"><a href=\"${esc(paths.page("/api/designs/${design.id}"))}\">JSON</a></p>",
      )
    }
  }

  /**
   * The schema page: paste a card's Lovelace config (optionally with its entities' states) and see
   * its data contract, then seed a UI Builder design from it.
   */
  fun schema(input: String?, schema: CardSchema?, error: String?, editor: EditorState): String =
    page("Card schema") {
      append("<nav><a href=\"/designs\">← Card designs</a></nav><h1>Card schema</h1>")
      append(
        "<p class=\"muted\">Paste a card's Lovelace config, or <code>{\"card\": {…}, \"states\": " +
          "{\"light.kitchen\": {\"state\": \"on\", \"attributes\": {…}}}}</code>. The schema is what a " +
          "design for it can bind: one slot per entity, named by position, and the values a client " +
          "pushes for each.</p>",
      )
      append("<form method=\"post\" action=\"/schema\" class=\"stack\">")
      append(
        "<textarea name=\"card\" rows=\"10\" spellcheck=\"false\" placeholder=\"{&quot;type&quot;: &quot;entities&quot;, &quot;entities&quot;: [&quot;light.kitchen&quot;]}\">",
      )
      append(esc(input.orEmpty()))
      append("</textarea><button type=\"submit\">Show schema</button></form>")
      if (error != null) append("<p class=\"error\">${esc(error)}</p>")
      if (schema != null) {
        schemaTables(schema)
        designButton(editor, "card", input.orEmpty(), schema)
      }
    }

  private fun StringBuilder.schemaTables(schema: CardSchema) {
    for (note in schema.notes) append("<p class=\"muted\">${esc(note)}</p>")
    append("<h2>Slots <span>${schema.slots.size}</span></h2>")
    if (schema.slots.isEmpty())
      append("<p class=\"muted\">No entities: only card-level bindings.</p>")
    else {
      append("<table><tr><th>Slot</th><th>Entity</th></tr>")
      for (slot in schema.slots) append(
        "<tr><td><code>${esc(slot.slot)}</code></td><td>${esc(slot.entity ?: "")}${slot.name?.let { " · " + esc(it) } ?: ""}</td></tr>",
      )
      append("</table>")
    }
    append(
      "<h2>Bindings <span>${schema.bindings.size}</span></h2><table><tr><th>Name</th><th>Type</th><th>Example</th></tr>",
    )
    for (b in schema.bindings) {
      val type =
        b.type.name.lowercase() +
          if (UiBuilderSeed.supports(b.type)) ""
          else " <span class=\"muted\">(not in UI Builder yet)</span>"
      append(
        "<tr><td><code>${esc(b.name)}</code></td><td>$type</td><td>${esc(b.example?.content ?: "")}</td></tr>",
      )
    }
    append("</table>")
    append(
      "<h2>Shared values <span>${schema.shared.size}</span></h2><p class=\"muted\">Any design may also read these: entities every Home Assistant has under the same id.</p><table><tr><th>Name</th><th>Type</th><th>Meaning</th></tr>",
    )
    for (b in schema.shared) append(
      "<tr><td><code>${esc(b.name)}</code></td><td>${b.type.name.lowercase()}</td><td>${esc(b.description ?: "")}</td></tr>",
    )
    append("</table>")
  }

  /** "Design in UI Builder" for a library design or a card: a form that seeds and opens one. */
  private fun StringBuilder.designButton(
    editor: EditorState,
    field: String,
    value: String,
    schema: CardSchema,
  ) {
    when {
      !editor.enabled ->
        append(
          "<p class=\"muted\">Run the server with UI Builder (<code>UI_BUILDER_BINARY</code> or <code>UI_BUILDER_URL</code>) to design this card's content there.</p>",
        )
      !editor.authorized && editor.signInPath != null ->
        append(
          "<p><a href=\"${esc(editor.signInPath)}\">Sign in with GitHub</a> " +
            "<span class=\"muted\">to design this card in UI Builder. Your designs are yours: " +
            "shared with your GitHub account and nobody else.</span></p>",
        )
      !editor.authorized ->
        append(
          "<p class=\"muted\">UI Builder is available: open the edit link the server printed at startup to design this card there.</p>",
        )
      else -> {
        append("<form method=\"post\" action=\"$SEED_PATH\">")
        append("<input type=\"hidden\" name=\"$field\" value=\"${esc(value)}\">")
        val fork = field == "design"
        append(
          "<button type=\"submit\">${if (fork) "Fork in UI Builder" else "Design in UI Builder"}</button> ",
        )
        editor.login?.let {
          append(
            "<span class=\"muted\">as <b>${esc(it)}</b>" +
              (if (editor.signOutPath == null) "</span> "
              else
                " · <button form=\"sign-out\" class=\"link\" type=\"submit\">sign out</button>" +
                  "</span> "),
          )
        }
        append(
          "<span class=\"muted\">" +
            (if (fork)
              "Starts from this design's source: Home Assistant card components in its theme, " +
                "bound to these values."
            else "Seeds an adaptive RemoteCompose layout bound to these values.") +
            "</span></form>",
        )
        editor.signOutPath
          ?.takeIf { editor.login != null }
          ?.let { append("<form id=\"sign-out\" method=\"post\" action=\"${esc(it)}\"></form>") }
        val unsupported = UiBuilderSeed.unsupported(schema)
        if (unsupported.isNotEmpty())
          append(
            "<p class=\"muted\">Left out of the design: UI Builder has no state for " +
              unsupported.joinToString {
                "<code>${esc(it.name)}</code> (${it.type.name.lowercase()})"
              } +
              ", so nothing in it can bind them yet.</p>",
          )
      }
    }
  }

  /**
   * On a channel other than `main`: which pull request it previews, what it was built from, and the
   * app URL that plays it.
   */
  private fun StringBuilder.channelBanner(library: DesignLibrary) {
    val paths = library.paths
    if (paths.isMain) return
    val published = LibraryChannels.readPublished(library.dir)
    val pr = published?.pullRequest
    append("<div class=\"channel\"><p><b>Preview: ")
    if (pr != null) {
      val title = "#${pr.number}" + (pr.title?.let { " ${esc(it)}" } ?: "")
      append(pr.url?.let { "<a href=\"${esc(it)}\">$title</a>" } ?: title)
      pr.branch?.let { append(" <span class=\"muted\">(${esc(it)})</span>") }
    } else append(esc(paths.channel))
    append("</b>, not yet merged.")
    published?.commit?.let { append(" Built from <code>${esc(it.take(12))}</code>") }
    published?.let { append(" · published ${date(it.publishedAtEpochMs)}") }
    append(
      "</p><p class=\"muted\">To try it in the app, set the card design server to " +
        "<code>&lt;this host&gt;${esc(paths.api)}</code>. " +
        "<a href=\"/designs\">Back to the published library</a></p></div>",
    )
  }

  /**
   * How this pull request changes the published library, as counts that link to the browser
   * filtered to each, and a link to see those changes before and after.
   */
  private fun StringBuilder.changeSummary(diff: LibraryDiff, filter: BrowserFilter) {
    val paths = diff.library.paths
    fun link(changes: BrowserFilter.Changes, count: Int, label: String): String {
      val query =
        "type=all&style=all&mode=all&changes=${changes.param}" +
          (if (changes == BrowserFilter.Changes.Picture) "&compare=1" else "")
      val text = "$count $label"
      return if (count == 0) "<span class=\"muted\">$text</span>"
      else if (filter.changes == changes) "<b>$text</b>"
      else "<a href=\"${esc(paths.page("/designs", query))}\">$text</a>"
    }
    val counts = diff.counts
    fun count(change: LibraryDiff.Change) = counts[change] ?: 0
    append("<p class=\"changes\">Against the published library: ")
    append(
      listOf(
          link(
            BrowserFilter.Changes.Picture,
            count(LibraryDiff.Change.Picture),
            "pictures changed",
          ),
          link(
            BrowserFilter.Changes.Document,
            count(LibraryDiff.Change.Document),
            "documents changed, same picture",
          ),
          link(BrowserFilter.Changes.Added, count(LibraryDiff.Change.Added), "new"),
          link(BrowserFilter.Changes.Removed, diff.removed.size, "removed"),
          "<span class=\"muted\">${count(LibraryDiff.Change.Unchanged)} unchanged</span>",
        )
        .joinToString(" · "),
    )
    append("</p>")
  }

  private fun badge(change: LibraryDiff.Change): String =
    "<span class=\"change ${change.name.lowercase()}\">${esc(change.label)}</span>"

  /** Links to every channel, the current one marked: the published library and each open PR. */
  private fun StringBuilder.channelPicker(
    channels: List<LibraryChannels.ChannelInfo>,
    current: String,
  ) {
    val previews = channels.filter { it.channel != LibraryPaths.MAIN }
    if (previews.isEmpty()) return
    append("<p class=\"channels\">In-flight pull requests: ")
    append(
      (listOf(LibraryPaths.Main to "published") +
          previews.map { info ->
            LibraryPaths(info.channel) to
              (info.published?.pullRequest?.let { pr ->
                "#${pr.number}" + (pr.title?.let { " ${it.take(60)}" } ?: "")
              } ?: info.channel)
          })
        .joinToString(" · ") { (paths, label) ->
          if (paths.channel == current) "<b>${esc(label)}</b>"
          else "<a href=\"${esc(paths.page("/designs"))}\">${esc(label)}</a>"
        },
    )
    append("</p>")
  }

  private fun StringBuilder.tile(
    design: LibraryDesign,
    preview: BrowserFilter.Preview,
    compact: Boolean = false,
    wear: Boolean = false,
    /** Its library, to play it live ([liveAttributes]) rather than show its picture. */
    live: DesignLibrary? = null,
    /** How it differs from the published library, on a pull request's channel. */
    change: LibraryDiff.Change? = null,
    /** The published design it replaces, to show beside it. */
    before: LibraryDesign? = null,
    /** A published design the channel takes away. */
    removed: Boolean = false,
  ) {
    val theme = ThemeParts.of(design.key)
    fun imageOf(d: LibraryDesign) =
      when (preview) {
        BrowserFilter.Preview.Example -> d.catalog?.previews?.example
        BrowserFilter.Preview.Template -> d.catalog?.previews?.template
      }
    val image = imageOf(design)
    append(
      "<a class=\"tile${if (change != null && change != LibraryDiff.Change.Unchanged || removed) " changed" else ""}\" href=\"${esc(design.paths.design(design.id))}\">",
    )
    val beforeImage = before?.let(::imageOf)
    if (beforeImage != null) {
      append("<div class=\"compare\"><figure>")
      append(
        "<img loading=\"lazy\" src=\"${before.paths.api}/$beforeImage\" alt=\"published ${esc(design.key.cardType)} preview\">",
      )
      append("<figcaption>Published</figcaption></figure><figure>")
    }
    // Live: the picture until the player takes its place, and if scripts are off.
    if (live != null) append("<div class=\"live\"${liveAttributes(live, design)}>")
    if (image != null)
      append(
        "<img loading=\"lazy\" src=\"${design.paths.api}/$image\" alt=\"${esc(design.key.cardType)} preview\">",
      )
    else append("<div class=\"noimage\">no preview</div>")
    if (live != null) append("</div>")
    if (beforeImage != null) append("<figcaption>This pull request</figcaption></figure></div>")
    if (wear && image != null) wearPanes("${design.paths.api}/$image", design.key.cardType)
    append("<div class=\"meta\">")
    if (removed) append("<div>${"<span class=\"change removed\">removed</span>"}</div>")
    else if (change != null && change != LibraryDiff.Change.Unchanged)
      append("<div>${badge(change)}</div>")
    if (!compact) {
      append("<div class=\"chips\">")
      design.properties.entries.take(6).forEach { (k, v) -> append(chip(k, v)) }
      if (design.properties.size > 6)
        append("<span class=\"muted\">+${design.properties.size - 6}</span>")
      append("</div>")
    }
    append(
      "<div class=\"facts\">${esc(theme.style)}${theme.mode?.let { " · ${esc(it)}" } ?: ""} · ${design.entry.slots} slots · ${kib(design.entry.bytes.toLong())}</div>",
    )
    append("</div></a>")
  }

  /**
   * What [liveScript] needs to play [design]: its blob, its library (channel and all), its mode and
   * its example values as named bindings (`{strings, floats, ints, booleans}`), from the catalog's
   * example. Values the host owns (`host.*`) are the controls', not the card's.
   */
  private fun liveAttributes(library: DesignLibrary, design: LibraryDesign): String {
    val schema = CardSchema.fromDesign(library, design)
    val values = buildJsonObject {
      putJsonObject("strings") {
        for (b in schema.bindings) if (b.type == BindingType.Text)
          b.example?.let { put(b.name, it.content) }
      }
      putJsonObject("floats") {
        for (b in schema.bindings) if (b.type == BindingType.Float && !b.name.startsWith("host."))
          b.example?.floatOrNull?.takeIf { it.isFinite() }?.let { put(b.name, it) }
      }
      putJsonObject("ints") {
        for (b in schema.bindings) if (b.type == BindingType.Int)
          b.example?.intOrNull?.let { put(b.name, it) }
      }
      putJsonObject("booleans") {
        for (b in schema.bindings) if (b.type == BindingType.Bool)
          (b.example?.booleanOrNull ?: b.example?.intOrNull?.let { it != 0 })?.let {
            put(b.name, it)
          }
      }
    }
    val card = design.catalog?.example?.card ?: buildJsonObject { put("type", design.key.cardType) }
    val theme = ThemeParts.of(design.key).mode ?: "auto"
    return " data-design=\"${design.entry.sha256}\" data-library=\"${esc(design.paths.api)}/\"" +
      " data-theme=\"${esc(theme)}\" data-card=\"${esc(card.toString())}\"" +
      " data-values=\"${esc(values.toString())}\""
  }

  /** The Ambient switch and the Change values button for the page's live designs. */
  private fun StringBuilder.liveControls() {
    append(
      "<div class=\"live-controls\"><label><input type=\"checkbox\" id=\"live-ambient\"> " +
        "Ambient</label> <button type=\"button\" id=\"live-change\">Change values</button>" +
        " <span class=\"muted\" id=\"live-state\">example values</span></div>",
    )
  }

  /**
   * Plays each `.live` placeholder in the `<ha-card>` embed's player once it scrolls into view,
   * with its design's example values and no Home Assistant, and wires [liveControls] to all of
   * them: the ambient flag pushed into the running cards, and the values swapped for
   * `changedValues` and back, so a design's own animations play. Pictures stay without scripts.
   */
  private fun StringBuilder.liveScript() {
    append(
      """<script type="module">
import { changedValues } from '/embed/v1/ha-card.js';
const ambient = document.getElementById('live-ambient');
const change = document.getElementById('live-change');
const state = document.getElementById('live-state');
const cards = [];
let changed = false;
const valuesOf = (card) => (changed ? changedValues(card.values) : card.values);
function play(placeholder) {
  const d = placeholder.dataset;
  const el = document.createElement('ha-card');
  el.setAttribute('read-only', '');
  el.setAttribute('library', new URL(d.library, location.href).href);
  if (d.theme !== 'auto') el.setAttribute('theme', d.theme);
  el.setAttribute('card', d.card);
  el.setAttribute('ambient', String(ambient.checked));
  const card = { el, values: JSON.parse(d.values) };
  el.setValues(valuesOf(card));
  el.setAttribute('design', d.design);
  cards.push(card);
  placeholder.replaceChildren(el);
}
const seen = new IntersectionObserver((entries) => {
  for (const entry of entries) {
    if (!entry.isIntersecting) continue;
    seen.unobserve(entry.target);
    play(entry.target);
  }
}, { rootMargin: '200px' });
document.querySelectorAll('.live[data-design]').forEach((p) => seen.observe(p));
ambient.addEventListener('change', () => {
  for (const { el } of cards) el.setAttribute('ambient', String(ambient.checked));
});
change.addEventListener('click', () => {
  changed = !changed;
  state.textContent = changed ? 'changed values' : 'example values';
  for (const card of cards) card.el.setValues(valuesOf(card));
});
</script>""",
    )
  }

  private fun StringBuilder.select(
    name: String,
    label: String,
    values: List<String>,
    selected: String?,
  ) {
    append("<label>$label <select name=\"$name\">")
    option(BrowserFilter.ALL, "All", selected == null)
    values.forEach { option(it, it, it == selected) }
    append("</select></label>")
  }

  private fun StringBuilder.option(value: String, label: String, selected: Boolean) {
    append(
      "<option value=\"${esc(value)}\"${if (selected) " selected" else ""}>${esc(label)}</option>",
    )
  }

  /**
   * [src], a design's preview, as Wear widgets would show it, roughly: on a round and a square
   * watch screen, in the Small (200×60 dp) and Large (200×112 dp) widget containers a watch's
   * widget host draws (26 dp corners, 8 dp padding, its default surface), fitted. An approximation
   * from the phone-sized preview, not a Wear render: the card's own Wear tiers can lay it out
   * differently.
   */
  internal fun StringBuilder.wearPanes(src: String, cardType: String) {
    append("<div class=\"wear\">")
    for ((screen, screenLabel) in listOf("round" to "Round", "square" to "Square")) {
      for ((pane, paneLabel) in listOf("small" to "Small", "large" to "Large")) {
        val caption = "$screenLabel · $paneLabel"
        append("<figure class=\"watch $screen\"><div class=\"screen\"><div class=\"pane $pane\">")
        append(
          "<img loading=\"lazy\" src=\"$src\" alt=\"${esc(cardType)} on a " +
            "${screen} watch, ${pane} widget\">",
        )
        append("</div></div><figcaption>$caption</figcaption></figure>")
      }
    }
    append("</div>")
  }

  private fun StringBuilder.figure(src: String, caption: String) {
    append(
      "<figure><img src=\"$src\" alt=\"${esc(caption)}\"><figcaption>${esc(caption)}</figcaption></figure>",
    )
  }

  private fun StringBuilder.row(label: String, html: String) {
    append("<tr><th>${esc(label)}</th><td>$html</td></tr>")
  }

  private fun chip(name: String, value: String) =
    "<span class=\"chip\"><b>${esc(name)}</b> ${esc(value)}</span>"

  private fun page(title: String, body: StringBuilder.() -> Unit): String = buildString {
    append("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<title>${esc(title)}</title><style>$CSS</style></head><body><main>")
    body()
    append("</main></body></html>")
  }

  private val prettyJson = Json { prettyPrint = true }

  private fun kib(bytes: Long) = if (bytes < 1024) "$bytes B" else "%.1f KiB".format(bytes / 1024.0)

  private fun date(epochMs: Long) =
    Instant.ofEpochMilli(epochMs).toString().take(16).replace('T', ' ') + " UTC"

  private fun enc(value: String) = URLEncoder.encode(value, Charsets.UTF_8)

  fun esc(value: String): String =
    buildString(value.length) {
      for (c in value) {
        when (c) {
          '&' -> append("&amp;")
          '<' -> append("&lt;")
          '>' -> append("&gt;")
          '"' -> append("&quot;")
          '\'' -> append("&#39;")
          else -> append(c)
        }
      }
    }

  private const val CSS =
    """
:root{--bg:#f6f7f9;--fg:#1b1d21;--muted:#5f6670;--card:#fff;--line:#dfe2e7;--chip:#eef1f5;--accent:#1f6feb;--err:#b42318}
@media (prefers-color-scheme:dark){:root{--bg:#121417;--fg:#e8eaed;--muted:#9aa1ab;--card:#1c1f24;--line:#2c3138;--chip:#262a31;--accent:#6ea8fe;--err:#ff8a80}}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--fg);font:15px/1.45 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
main{max-width:1200px;margin:0 auto;padding:20px 16px 48px}a{color:var(--accent);text-decoration:none}a:hover{text-decoration:underline}
h1{margin:0 0 4px;font-size:26px}h2{margin:28px 0 10px;font-size:18px}h2 span{color:var(--muted);font-weight:normal;font-size:14px}
.changes{margin:6px 0 0;font-size:14px}.change{display:inline-block;border-radius:999px;padding:1px 8px;font-size:12px;font-weight:600;background:#e6a700;color:#1b1d21}.change.added{background:#2da44e;color:#fff}.change.removed{background:var(--err);color:#fff}.change.document{background:var(--chip);color:var(--fg)}
.live-controls{display:flex;flex-wrap:wrap;gap:8px 14px;align-items:center;margin:8px 0;padding:8px 12px;background:var(--card);border:1px solid var(--line);border-radius:10px;position:sticky;top:0;z-index:1}.live-controls label{display:flex;gap:6px;align-items:center}
.live{margin:8px 8px 0}.live img{margin:0!important;width:100%!important}.live.big{max-width:420px;margin:0 0 16px}ha-card{display:block}
.tile.changed{border-color:#e6a700}.compare{display:flex;flex-direction:column;gap:2px;padding:0 8px}.compare figure{max-width:none}.tile .compare img{width:100%;margin:8px 0 0;padding:0;border:0}.compare figcaption{margin:2px 0 0}
.channel{border:2px solid #e6a700;border-radius:8px;padding:8px 12px;margin:8px 0}.channel p{margin:4px 0}.channels{font-size:13px;margin:6px 0 0}.stats,.hint,.count,.muted{color:var(--muted)}.stats{margin:0}.hint{margin:4px 0 0;font-size:13px}code{font:13px ui-monospace,SFMono-Regular,Menlo,monospace;overflow-wrap:anywhere}
.filters{display:flex;flex-wrap:wrap;gap:10px 14px;align-items:end;margin:18px 0 6px;padding:12px;background:var(--card);border:1px solid var(--line);border-radius:10px}
.filters label{display:flex;flex-direction:column;gap:4px;font-size:12px;color:var(--muted)}select,input,button{font:inherit;padding:6px 8px;border:1px solid var(--line);border-radius:6px;background:var(--bg);color:var(--fg)}
button{background:var(--accent);border-color:var(--accent);color:#fff;cursor:pointer}
button.link{background:none;border:none;color:var(--accent);padding:0;text-decoration:underline}
.grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:12px;align-items:start}.grid.small{grid-template-columns:repeat(auto-fill,minmax(170px,1fr))}
.tile{display:flex;flex-direction:column;background:var(--card);border:1px solid var(--line);border-radius:10px;color:inherit}.tile:hover{border-color:var(--accent);text-decoration:none}
.tile img{display:block;width:calc(100% - 16px);height:auto;margin:8px 8px 0;background:repeating-conic-gradient(var(--chip) 0 25%,transparent 0 50%) 0 0/16px 16px}
.noimage{padding:30px;text-align:center;color:var(--muted)}.meta{padding:8px 10px;display:flex;flex-direction:column;gap:6px}.facts{font-size:12px;color:var(--muted)}
.chips{display:flex;flex-wrap:wrap;gap:4px;margin:0}.chip{background:var(--chip);border-radius:999px;padding:1px 8px;font-size:12px;overflow-wrap:anywhere}.chip b{font-weight:600}
.previews{display:flex;flex-wrap:wrap;gap:16px;margin:16px 0}figure{margin:0;max-width:380px;width:100%}figure img{display:block;width:100%;padding:8px;border:1px solid var(--line);border-radius:10px;background:repeating-conic-gradient(var(--chip) 0 25%,transparent 0 50%) 0 0/16px 16px}
figcaption{font-size:12px;color:var(--muted);margin-top:4px}table{border-collapse:collapse;width:100%;background:var(--card);border:1px solid var(--line);border-radius:10px;overflow:hidden}
th,td{text-align:left;padding:7px 10px;border-bottom:1px solid var(--line);vertical-align:top}th{width:220px;color:var(--muted);font-weight:500}
textarea{width:100%;font:13px ui-monospace,SFMono-Regular,Menlo,monospace;padding:10px;border:1px solid var(--line);border-radius:8px;background:var(--card);color:var(--fg)}.stack{display:flex;flex-direction:column;gap:8px;align-items:flex-start}
pre{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:12px;overflow:auto;font-size:13px}.error{color:var(--err)}nav{margin-bottom:8px}details{margin-top:10px}
.wear{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px;padding:8px;max-width:520px}.watch{margin:0;text-align:center}.watch figcaption{font-size:12px;color:var(--muted);margin-top:4px}
.watch .screen{container-type:inline-size;aspect-ratio:1;background:#000;display:flex;align-items:center;justify-content:center}.round .screen{border-radius:50%}.square .screen{border-radius:20%}
.pane{box-sizing:border-box;width:88cqi;padding:3.5cqi;border-radius:11.5cqi;background:rgb(39,36,48);display:flex}.square .pane{width:95cqi}.pane.small{height:26.5cqi}.pane.large{height:49.5cqi}.pane img{width:100%;height:100%;object-fit:contain;border:0;background:none}
@media (max-width:600px){th{width:auto}.grid{grid-template-columns:1fr}.filters label{max-width:100%}select,input{max-width:100%}.stats,.hint{overflow-wrap:anywhere}}
"""
}
