@file:Suppress("RestrictedApi")

package ee.schimke.ha.designs

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import ee.schimke.composeai.rccreation.compose.layout.RemoteAlignment
import ee.schimke.composeai.rccreation.compose.layout.RemoteArrangement
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.layout.RemoteCanvas
import ee.schimke.composeai.rccreation.compose.layout.RemoteCollapsibleColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteCollapsibleRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteColumn
import ee.schimke.composeai.rccreation.compose.layout.RemoteContentScale
import ee.schimke.composeai.rccreation.compose.layout.RemoteImage
import ee.schimke.composeai.rccreation.compose.layout.RemoteOffset
import ee.schimke.composeai.rccreation.compose.layout.RemoteRow
import ee.schimke.composeai.rccreation.compose.layout.RemoteSize
import ee.schimke.composeai.rccreation.compose.layout.RemoteText
import ee.schimke.composeai.rccreation.compose.layout.remoteComponent
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.background
import ee.schimke.composeai.rccreation.compose.modifier.clip
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxHeight
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.modifier.graphicsLayer
import ee.schimke.composeai.rccreation.compose.modifier.height
import ee.schimke.composeai.rccreation.compose.modifier.offset
import ee.schimke.composeai.rccreation.compose.modifier.padding
import ee.schimke.composeai.rccreation.compose.modifier.size
import ee.schimke.composeai.rccreation.compose.modifier.visibility
import ee.schimke.composeai.rccreation.compose.modifier.width
import ee.schimke.composeai.rccreation.compose.shapes.RemoteRoundedCornerShape
import ee.schimke.composeai.rccreation.compose.state.RemoteBoolean
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.composeai.rccreation.compose.state.RemoteDp
import ee.schimke.composeai.rccreation.compose.state.RemoteFloat
import ee.schimke.composeai.rccreation.compose.state.RemoteImageBitmap
import ee.schimke.composeai.rccreation.compose.state.RemotePaint
import ee.schimke.composeai.rccreation.compose.state.RemotePaintingStyle
import ee.schimke.composeai.rccreation.compose.state.RemoteString
import ee.schimke.composeai.rccreation.compose.state.RemoteTimeVariables
import ee.schimke.composeai.rccreation.compose.state.RemoteValue
import ee.schimke.composeai.rccreation.compose.state.abs as rAbs
import ee.schimke.composeai.rccreation.compose.state.acos as rAcos
import ee.schimke.composeai.rccreation.compose.state.asin as rAsin
import ee.schimke.composeai.rccreation.compose.state.atan as rAtan
import ee.schimke.composeai.rccreation.compose.state.ceil as rCeil
import ee.schimke.composeai.rccreation.compose.state.cos as rCos
import ee.schimke.composeai.rccreation.compose.state.floor as rFloor
import ee.schimke.composeai.rccreation.compose.state.max as rMax
import ee.schimke.composeai.rccreation.compose.state.min as rMin
import ee.schimke.composeai.rccreation.compose.state.rc
import ee.schimke.composeai.rccreation.compose.state.rdp
import ee.schimke.composeai.rccreation.compose.state.rf
import ee.schimke.composeai.rccreation.compose.state.ri
import ee.schimke.composeai.rccreation.compose.state.round as rRound
import ee.schimke.composeai.rccreation.compose.state.rs
import ee.schimke.composeai.rccreation.compose.state.rsp
import ee.schimke.composeai.rccreation.compose.state.sin as rSin
import ee.schimke.composeai.rccreation.compose.state.sqrt as rSqrt
import ee.schimke.composeai.rccreation.compose.state.tan as rTan
import ee.schimke.composeai.rccreation.compose.state.toDeg
import ee.schimke.composeai.rccreation.compose.state.toRad
import ee.schimke.composeai.rccreation.compose.state.toRemoteDp
import ee.schimke.ha.cards.HaCardButton
import ee.schimke.ha.cards.HaCardIcons
import ee.schimke.ha.design.CardEntityActions
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.HaSharedValues
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaLiveBindings
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.FramedCard
import ee.schimke.ha.rc.HaStateColor
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.HaCellSize
import ee.schimke.ha.rc.components.HaEntityAction
import ee.schimke.ha.rc.components.HaType
import ee.schimke.ha.rc.components.LocalGridCellWidthPx
import ee.schimke.ha.rc.components.RemoteHaOverlayButton
import ee.schimke.ha.rc.components.RemoteHaOverlayText
import ee.schimke.ha.rc.components.RemoteHaTheme
import ee.schimke.ha.rc.components.RemoteHaToggleSwitch
import ee.schimke.ha.rc.components.animateRemoteFloat
import ee.schimke.ha.rc.components.currentRemoteHaTheme
import ee.schimke.ha.rc.components.haClickable
import ee.schimke.ha.rc.components.haMotion
import ee.schimke.ha.rc.components.haNeutralAccent
import ee.schimke.ha.rc.components.overlayGlyphFor
import ee.schimke.ha.rc.components.rememberExpressionName
import ee.schimke.ha.rc.components.rememberLocalNamedRemoteBitmap
import ee.schimke.ha.rc.components.toDecimalRemoteString
import ee.schimke.ha.rc.components.toRemoteAction
import ee.schimke.rc.m3.RcEasing
import ee.schimke.rc.m3.RcMotionSpec
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Rect
import org.jetbrains.skia.SamplingMode

/**
 * Compiles a person's UI Builder design (`ha-cards`) to a Remote Compose template here, for when UI
 * Builder can't export one (`export.rc` is a build feature of the builder, and the hosted one
 * doesn't serve it). It covers what a hand-made card is drawn with: boxes, columns and rows, the
 * design's own pictures (`asset/image`) and text, with size, offset, padding, alpha, scale and
 * rotation; and what the design server seeds a card with: collapsible rows and columns (a child
 * that doesn't fit drops out as the card narrows, rather than overflowing), a child's `weight`, and
 * a switch (`remote-switch-button`) whose `checked` reads a slot's `is_on` ([SWITCH]).
 *
 * A property or modifier value may read a state variable (`{"type": "state"}`), or pick between two
 * numbers by a boolean one (`{"type": "expr", "op": "select"}`). State variables become named
 * values in the `USER` domain, so a variable named for a card binding (`cover.s0.is_on`) is the
 * value the app pushes, and the card follows Home Assistant without a re-encode. A transform that
 * reads state (an offset, a scale, a rotation, alpha) tweens when it changes, never on the first
 * frame (the host seeds it first); a size that reads state snaps.
 *
 * Anything else is refused by [problems], naming the node, rather than drawn approximately.
 */
class UiBuilderDesignCompiler(
  private val host: CommonCaptureHost = CommonCaptureHost(LibraryCaptureProfile.OPERATIONS),
) {
  /** Every reason [document] can't be compiled here, by node; empty when it can. */
  fun problems(document: JsonObject, assets: Set<String>): List<String> =
    Design(document, emptyMap()).problems(assets)

  /**
   * [document] as a template for [key] (the library design it varies), drawing [assets] (an asset
   * key's image bytes) within [imageBudgetBytes] ([fitPictures]): by default its surface's
   * ([imageBudget]). Throws [IllegalArgumentException] naming each problem when it can't. It
   * composes and captures on the calling thread: a server runs one at a time.
   */
  fun compile(
    document: JsonObject,
    assets: Map<String, ByteArray>,
    key: DesignKey,
    imageBudgetBytes: Int = imageBudget(key.surface),
    wearFrame: Boolean = false,
  ): ByteArray {
    // The covers whose position the key's hosts push (its recipe's `$i.current_position`).
    val positions =
      CardDesignTemplates.recipeFor(key)
        ?.floats
        ?.keys
        .orEmpty()
        .mapNotNull { Regex("""^\$(\d+)\.current_position$""").find(it)?.groupValues?.get(1) }
        .map { "cover.s$it" }
        .toSet()
    val design =
      Design(document, fitPictures(assets, imageBudgetBytes), dark = isDark(key), positions)
    val problems = design.problems(assets.keys)
    require(problems.isEmpty()) { problems.joinToString("; ") }
    return CardDesignTemplates.captureWith(host, key) { card, snapshot, modifier ->
        if (wearFrame) {
          val horizontal =
            RemoteDp.createNamedRemoteDp(
              "wear.container.horizontal_padding",
              8f,
              RemoteValue.Domain.User,
            )
          val vertical =
            RemoteDp.createNamedRemoteDp(
              "wear.container.vertical_padding",
              8f,
              RemoteValue.Domain.User,
            )
          RemoteBox(modifier.fillMaxSize().padding(horizontal, vertical)) {
            design.Render(RemoteModifier.fillMaxSize())
          }
        } else
          FramedCard(card, snapshot, modifier, fade = !design.drawsLayers) { design.Render(it) }
      }
      .bytes
  }

  private class Design(
    document: JsonObject,
    private val images: Map<String, ImageBitmap>,
    /** Whether the theme it is captured for is dark: what [NIGHT] resolves by. */
    private val dark: Boolean = false,
    /** The cover slots (`cover.s0`) whose `current_position` the host pushes. */
    private val positions: Set<String> = emptySet(),
  ) {
    private val nodes: Map<String, JsonObject> =
      document["nodes"]?.jsonObject.orEmpty().mapValues { it.value.jsonObject }
    private val roots: List<String> =
      document["roots"]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private val variables: Map<String, JsonObject> =
      document["stateVariables"]?.jsonObject.orEmpty().mapValues { it.value.jsonObject }
    private val catalog: String? =
      document["catalogPin"]?.jsonObject?.get("systemId")?.jsonPrimitive?.contentOrNull

    // A fixed illustrated scene is authored in one coordinate space. Keep that space's aspect
    // ratio when the card is played at a different width; ordinary adaptive cards keep their own
    // layout behavior. Restrict this to image/box scenes so text and controls are not shrunk.
    private data class Scene(val root: String, val width: Float, val height: Float)

    private fun hasLayerModifier(node: JsonObject): Boolean =
      modifiersOf(node).any { m ->
        when (m.string("type")) {
          "scale",
          "rotate",
          "alpha",
          "remoteCall" -> true
          "offset" -> m["xDp"] is JsonObject || m["yDp"] is JsonObject
          else -> false
        }
      }

    /**
     * Whether a part draws a graphics layer of its own (a transform or alpha, or one reading
     * state): its card isn't faded round it when its entity is unavailable, only labelled, since
     * the AndroidX and platform players draw one layer at a time ([FramedCard]'s `fade`).
     */
    val drawsLayers: Boolean = nodes.values.any(::hasLayerModifier)

    private val sceneSize: Scene? = run {
      var rootId = roots.singleOrNull() ?: return@run null
      val wrappers = setOf("ha-cards/dashboard-card", "ha-cards/remote-card")
      val seen = mutableSetOf<String>()
      while (seen.add(rootId)) {
        val node = nodes[rootId] ?: return@run null
        if (node.string("componentId") !in wrappers) break
        rootId = children(rootId).singleOrNull() ?: return@run null
      }
      if (
        nodes.any { (id, node) -> id !in seen && node.string("componentId") !in setOf(BOX, IMAGE) }
      )
        return@run null
      if (nodes.values.none { it.string("componentId") == IMAGE }) return@run null
      val root = nodes[rootId] ?: return@run null
      if (root.string("componentId") != BOX) return@run null
      val size =
        (root["modifiers"] as? JsonArray)
          ?.map { it.jsonObject }
          ?.singleOrNull { it.string("type") == "size" } ?: return@run null
      val width = (size["widthDp"] as? JsonPrimitive)?.floatOrNull ?: return@run null
      val height = (size["heightDp"] as? JsonPrimitive)?.floatOrNull ?: return@run null
      if (width <= 0f || height <= 0f) null else Scene(rootId, width, height)
    }

    /**
     * A **photo with controls**: a stage (a sized box) holding a scene of pictures and boxes, and
     * buttons (a column or row of `ha-cards/button`s, or a button on its own) beside it. Drawn by
     * [PhotoWithControls], which keeps the scene whole in its own proportions and lays the buttons
     * over it for the cell it is given, rather than scaling the stage.
     */
    private data class Overlay(
      val scene: List<String>,
      val buttons: List<String>,
      val width: Float,
      val height: Float,
      /** The scene as it is drawn: its parts laid out on the stage, by layer ([layOut]). */
      val groups: List<SceneGroup>,
    )

    /** A scene part where the stage has it, in the stage's dp. */
    private class Part(val id: String, val x: Float, val y: Float, val w: Float, val h: Float)

    /**
     * Scene parts drawn together: in one graphics layer, [layer]'s own (a door tilting open), or,
     * with no [layer], in none.
     */
    private class SceneGroup(val layer: Part?, val parts: List<Part>)

    /**
     * [scene] laid out on a [width] × [height] stage aligned by [align] (a box's
     * `contentAlignment`), each part where Compose would put it, in drawing order and grouped by
     * the graphics layer each is drawn in. Null when a part's place isn't fixed (a size from state
     * or from its content, padding) or a layer is drawn within another, which the AndroidX and
     * platform players can't: [PhotoWithControls] then isn't used.
     */
    private fun layOut(
      scene: List<String>,
      width: Float,
      height: Float,
      align: String?,
    ): List<SceneGroup>? {
      val groups = mutableListOf<SceneGroup>()
      var plain = mutableListOf<Part>()
      fun place(
        id: String,
        px: Float,
        py: Float,
        pw: Float,
        ph: Float,
        parentAlign: String?,
        into: MutableList<Part>?,
      ): Boolean {
        val node = nodes[id] ?: return false
        var w: Float? = null
        var h: Float? = null
        var dx = 0f
        var dy = 0f
        var layered = false
        for (m in modifiersOf(node)) {
          when (m.string("type")) {
            "size" -> {
              w = (m["widthDp"] as? JsonPrimitive)?.floatOrNull ?: return false
              h = (m["heightDp"] as? JsonPrimitive)?.floatOrNull ?: return false
            }
            "width" -> w = (m["widthDp"] as? JsonPrimitive)?.floatOrNull ?: return false
            "height" -> h = (m["heightDp"] as? JsonPrimitive)?.floatOrNull ?: return false
            "fillMaxSize" -> {
              w = pw
              h = ph
            }
            "fillMaxWidth" -> w = pw
            "fillMaxHeight" -> h = ph
            "offset" -> {
              val x = m["xDp"]
              val y = m["yDp"]
              if (x is JsonPrimitive && y is JsonPrimitive) {
                dx += x.floatOrNull ?: 0f
                dy += y.floatOrNull ?: 0f
              } else layered = true
            }
            "scale",
            "rotate",
            "alpha",
            "remoteCall" -> layered = true
            "background" -> Unit
            else -> return false
          }
        }
        // As the player measures it: no bigger than its parent.
        val cw = minOf(w ?: return false, pw)
        val ch = minOf(h ?: return false, ph)
        val (ax, ay) = alignmentFractions(parentAlign)
        val part = Part(id, px + (pw - cw) * ax + dx, py + (ph - ch) * ay + dy, cw, ch)
        val inner = literal(node.properties()["contentAlignment"])?.contentOrNull
        if (layered) {
          // A layer within a layer: the AndroidX player draws one at a time.
          if (into != null) return false
          val own = mutableListOf(part)
          if (!children(id).all { place(it, part.x, part.y, cw, ch, inner, own) }) return false
          if (plain.isNotEmpty()) groups += SceneGroup(null, plain)
          plain = mutableListOf()
          groups += SceneGroup(part, own)
          return true
        }
        (into ?: plain) += part
        return children(id).all { place(it, part.x, part.y, cw, ch, inner, into) }
      }
      if (!scene.all { place(it, 0f, 0f, width, height, align, null) }) return null
      if (plain.isNotEmpty()) groups += SceneGroup(null, plain)
      return groups
    }

    /**
     * Where a box's `contentAlignment` puts a child in the room left: 0 start … 1 end, each way.
     */
    private fun alignmentFractions(name: String?): Pair<Float, Float> =
      when (name) {
        "topCenter" -> 0.5f to 0f
        "topEnd" -> 1f to 0f
        "centerStart" -> 0f to 0.5f
        "center" -> 0.5f to 0.5f
        "centerEnd" -> 1f to 0.5f
        "bottomStart" -> 0f to 1f
        "bottomCenter" -> 0.5f to 1f
        "bottomEnd" -> 1f to 1f
        else -> 0f to 0f
      }

    private val overlay: Overlay? = run {
      var rootId = roots.singleOrNull() ?: return@run null
      val wrappers = setOf("ha-cards/dashboard-card", "ha-cards/remote-card")
      val seen = mutableSetOf<String>()
      while (seen.add(rootId)) {
        val node = nodes[rootId] ?: return@run null
        if (node.string("componentId") !in wrappers) break
        if (
          modifiersOf(node).any {
            it.string("type") !in setOf("fillMaxSize", "fillMaxWidth", "fillMaxHeight")
          }
        ) {
          return@run null
        }
        rootId = children(rootId).singleOrNull() ?: return@run null
      }
      val root = nodes[rootId] ?: return@run null
      if (root.string("componentId") != BOX) return@run null
      if (modifiersOf(root).any { it.string("type") != "size" }) return@run null
      val (stageWidth, stageHeight) = literalSize(root) ?: return@run null
      val buttons = mutableListOf<String>()
      val scene = mutableListOf<String>()
      for (child in children(rootId)) {
        val node = nodes[child] ?: return@run null
        val component = node.string("componentId")
        val inner = children(child)
        when {
          component == BUTTON -> {
            if (hasLayerModifier(node)) return@run null
            buttons += child
          }
          component in setOf(COLUMN, ROW) &&
            inner.isNotEmpty() &&
            inner.all { nodes[it]?.string("componentId") == BUTTON } -> {
            if (hasLayerModifier(node) || inner.any { hasLayerModifier(nodes.getValue(it)) }) {
              return@run null
            }
            buttons += inner
          }
          else -> scene += child
        }
      }
      if (buttons.isEmpty() || scene.isEmpty()) return@run null
      // The scene is pictures and boxes only, at least one picture: the illustrated kind.
      val sceneNodes = scene.flatMap(::subtree)
      if (sceneNodes.any { nodes[it]?.string("componentId") !in setOf(BOX, IMAGE) }) {
        return@run null
      }
      if (sceneNodes.none { nodes[it]?.string("componentId") == IMAGE }) return@run null
      val align = literal(root.properties()["contentAlignment"])?.contentOrNull
      val rawGroups = layOut(scene, stageWidth, stageHeight, align) ?: return@run null
      val allParts = rawGroups.flatMap { it.parts }
      if (allParts.isEmpty()) return@run null
      // What the scene covers of the stage: derived from laid-out positions (including alignment)
      // and normalized to (0, 0) so Scene() crops the scene itself with no blank margin.
      val minX = allParts.minOf { it.x }.coerceIn(0f, stageWidth)
      val minY = allParts.minOf { it.y }.coerceIn(0f, stageHeight)
      val maxX = allParts.maxOf { it.x + it.w }.coerceIn(0f, stageWidth)
      val maxY = allParts.maxOf { it.y + it.h }.coerceIn(0f, stageHeight)
      val width = maxX - minX
      val height = maxY - minY
      if (width <= 0f || height <= 0f) return@run null
      val groups =
        if (minX == 0f && minY == 0f) rawGroups
        else
          rawGroups.map { group ->
            fun shift(part: Part) = Part(part.id, part.x - minX, part.y - minY, part.w, part.h)
            SceneGroup(group.layer?.let(::shift), group.parts.map(::shift))
          }
      Overlay(scene, buttons, width, height, groups)
    }

    private fun subtree(id: String): List<String> = listOf(id) + children(id).flatMap(::subtree)

    private fun modifiersOf(node: JsonObject): List<JsonObject> =
      (node["modifiers"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }

    /** A node's `size` in dp when it is a literal one. */
    private fun literalSize(node: JsonObject): Pair<Float, Float>? {
      val size = modifiersOf(node).lastOrNull { it.string("type") == "size" } ?: return null
      val w = (size["widthDp"] as? JsonPrimitive)?.floatOrNull ?: return null
      val h = (size["heightDp"] as? JsonPrimitive)?.floatOrNull ?: return null
      return w to h
    }

    fun problems(assets: Set<String>): List<String> = buildList {
      if (catalog != CATALOG) add("its catalog is `$catalog`, not `$CATALOG`")
      if (roots.size != 1) add("a card design has one root, not ${roots.size}")
      roots.filter { it !in nodes }.forEach { add("root $it is not a node") }
      // A card's own values are bare (USER); the only other domain a host pushes is the shared one.
      variables.keys
        .filter { ':' in it && !HaSharedValues.isShared(it) }
        .forEach {
          add("state `$it`: `${it.substringBefore(':')}:` isn't a domain a card is pushed")
        }
      nodes.forEach { (id, node) ->
        val component = node.string("componentId")
        if (component !in COMPONENTS) add("$id: `$component` isn't drawn here yet")
        (node["modifiers"] as? JsonArray).orEmpty().forEach { modifier ->
          val type = (modifier as? JsonObject)?.string("type")
          if (type !in MODIFIERS) add("$id: modifier `$type` isn't drawn here yet")
          if (type == "remoteCall") {
            val call = modifier as JsonObject
            val name = call.string("name")
            if (name != GRAPHICS_LAYER) add("$id: remote call `$name` isn't drawn here yet")
            call["args"]?.jsonObject?.forEach { (arg, value) ->
              if (arg !in GRAPHICS_LAYER_ARGS) {
                add("$id.$GRAPHICS_LAYER: `$arg` isn't drawn here yet")
              }
              valueProblem(value)?.let { add("$id.$GRAPHICS_LAYER.$arg: $it") }
            }
            return@forEach
          }
          (modifier as? JsonObject)?.forEach { (field, value) ->
            if (field != "type") valueProblem(value)?.let { add("$id.$type.$field: $it") }
          }
        }
        node["properties"]?.jsonObject?.forEach { (name, value) ->
          val type = (value as? JsonObject)?.string("type")
          when {
            // Only a text's text is drawn live; any other property is captured as it is.
            component == SWITCH && name == "checked" ->
              switchProblem(value)?.let { add("$id.checked: $it") }
            type in DYNAMIC && !(component == TEXT && name == "text") ->
              add("$id.$name: a property reading state isn't drawn live here yet")
            type == "colorToken" && name != "color" ->
              add("$id.$name: a colour token is only drawn for a colour")
            else -> valueProblem(value)?.let { add("$id.$name: $it") }
          }
        }
        if (component == BUTTON) buttonProblem(node.properties())?.let { add("$id: $it") }
        if (component == IMAGE) {
          val key = literal(node.properties()["assetKey"])?.contentOrNull
          if (key == null || key !in assets) add("$id: no picture for asset `$key`")
        }
        node["eventBindings"]
          ?.jsonObject
          ?.takeIf { it.isNotEmpty() }
          ?.let { add("$id: events (${it.keys.joinToString()}) aren't drawn here yet") }
        node["predicate"]
          ?.takeIf { it !is kotlinx.serialization.json.JsonNull }
          ?.let { add("$id: a predicate isn't drawn here yet") }
        children(id).filter { it !in nodes }.forEach { add("$id: missing child $it") }
      }
    }

    /**
     * Why a switch's `checked` can't be drawn: it must read a slot's `is_on` (`light.s0.is_on`), a
     * boolean the host pushes, so the switch follows Home Assistant and its tap names the slot.
     */
    private fun switchProblem(value: JsonElement): String? {
      val variable =
        (value as? JsonObject)?.takeIf { it.string("type") == "state" }?.string("variable")
      return when {
        variable == null -> "a switch's checked reads a slot's `is_on`, not a fixed value"
        variable !in variables -> "no state `$variable`"
        slotEntity(variable) == null -> "`$variable` isn't a slot's `is_on`"
        else -> null
      }
    }

    /**
     * Why a button can't be drawn: its entity, when it names one, must be a slot (`cover.s0`), so
     * the host runs its tap on the card's own entity; its action, when it names one, must be one
     * that slot's domain lists ([CardEntityActions]), so no design names a service.
     */
    private fun buttonProblem(properties: Map<String, JsonElement>): String? {
      val entity = literal(properties["entityId"])?.contentOrNull?.trim().orEmpty()
      val action = literal(properties["action"])?.contentOrNull?.trim().orEmpty()
      if (entity.isNotEmpty() && !SLOT_ENTITY.matches(entity)) {
        return "a button's entityId names a slot (`cover.s0`), not `$entity`"
      }
      if (action.isEmpty()) return null
      if (entity.isEmpty()) return "a button's action `$action` needs its slot's entityId"
      val domain = entity.substringBefore('.')
      return if (action in CardEntityActions.actionsFor(domain)) null
      else
        "`$action` isn't an action a `$domain` slot takes " +
          "(${CardEntityActions.actionsFor(domain).joinToString().ifEmpty { "none" }})"
    }

    private fun valueProblem(value: JsonElement): String? {
      val obj = value as? JsonObject ?: return null
      return when (val type = obj.string("type")) {
        "state" -> obj.string("variable").takeIf { it !in variables }?.let { "no state `$it`" }
        "expr" -> {
          val args = obj["args"]?.jsonArray.orEmpty()
          val op = obj.string("op")
          val arity = EXPRESSIONS[op]
          when {
            arity == null -> "expression `$op` isn't drawn here yet"
            args.size != arity -> "`$op` takes $arity values, not ${args.size}"
            else -> args.firstNotNullOfOrNull(::valueProblem)
          }
        }
        "system" ->
          obj
            .string("value")
            .takeIf { it !in SYSTEM_VALUES }
            ?.let { "system value `$it` isn't drawn here yet" }
        "colorToken" ->
          obj
            .string("value")
            .takeIf { it !in COLOR_TOKENS }
            ?.let { "colour token `$it` isn't one of ${COLOR_TOKENS.joinToString()}" }
        in LITERALS -> null
        else -> "a `$type` value isn't drawn here yet"
      }
    }

    @Composable
    fun Render(modifier: RemoteModifier) {
      // A door follows its real one: a short, even glide between reports. The card style's own
      // tween starts slowly and starts again at each report, so a moving door fell ever behind.
      val follow = if (haMotion().spatialSlow == RcMotionSpec.Snap) RcMotionSpec.Snap else FOLLOW
      coverSlots.forEach { slot ->
        openFractions[slot] = animateRemoteFloat(openFraction(slot), follow)
      }
      overlay?.let {
        PhotoWithControls(it, modifier)
        return
      }
      val scene = sceneSize
      if (scene == null) {
        Node(roots.single(), modifier, null)
        return
      }
      val gridCellWidthPx = LocalGridCellWidthPx.current
      val sceneWidthName = rememberExpressionName("__terrazzo_scene_width_")
      RemoteBox(modifier = modifier.fillMaxWidth()) {
        val widthPx =
          gridCellWidthPx
            ?: RemoteFloat.createNamedRemoteFloat(
              name = sceneWidthName,
              defaultValue = remoteComponent().width,
              domain = RemoteValue.Domain.User,
            )
        val scale = widthPx / scene.width.rdp.toPx()
        RemoteBox(
          modifier =
            RemoteModifier.fillMaxWidth()
              .height((widthPx * (scene.height / scene.width)).toRemoteDp()),
        ) {
          Node(scene.root, RemoteModifier, scale)
        }
      }
    }

    /**
     * [overlay] for the cell it is given. Its size is [HaCellSize]'s named values: on a dashboard
     * their defaults, the card's width and the height the scene's proportions give it (the card
     * looks as it was designed); on a launcher widget the cell's own, which the host writes in.
     *
     * - **The photo always fills the cell**, cropped and never stretched: the scene is laid out
     *   whole at the scale that fits it ([fit]), then enlarged about its middle to the scale that
     *   covers the cell, and the cell clips it. Its parts (a door over a doorway) keep their places
     *   on the photo at every size.
     * - **The buttons lie over the photo**, with no panel behind them ([RemoteHaOverlayButton]): in
     *   a wide cell along its right edge, one over the other where each gets [MIN_TARGET_DP] of
     *   height, else side by side; in a square or tall cell along its bottom, side by side. Each is
     *   at least [MIN_TARGET_DP] each way where the cell has room, and inside the cell always.
     *
     * Everything here is worked out in the document from the two sizes, so the player lays it out
     * again when they change, with no breakpoint and no re-encode.
     */
    @Composable
    private fun PhotoWithControls(overlay: Overlay, modifier: RemoteModifier) {
      val gridCellWidthPx = LocalGridCellWidthPx.current
      RemoteBox(modifier = modifier.fillMaxWidth()) {
        val pxPerDp = 1f.rdp.toPx()
        val measured = (gridCellWidthPx ?: remoteComponent().width) / pxPerDp
        val w =
          RemoteFloat.createNamedRemoteFloat(
            HaCellSize.WIDTH_DP,
            measured,
            RemoteValue.Domain.User,
          )
        val h =
          RemoteFloat.createNamedRemoteFloat(
            HaCellSize.HEIGHT_DP,
            w * (overlay.height / overlay.width),
            RemoteValue.Domain.User,
          )
        RemoteBox(
          modifier =
            RemoteModifier.size(RemoteDp(w), RemoteDp(h)).clip(RemoteRoundedCornerShape(0.rdp)),
        ) {
          Scene(overlay, w, h)
          coverSlots.firstOrNull()?.let { OpenPercent(it) }
          val places = buttonPlaces(w, h, overlay.buttons.size)
          overlay.buttons.forEachIndexed { index, id ->
            val place = places[index]
            // The place is an outer box's padding: on the button itself it would be part of its
            // tap target, and the last button would take every tap on the photo.
            RemoteBox(
              RemoteModifier.padding(start = RemoteDp(place.x), top = RemoteDp(place.y)),
            ) {
              OverlayButton(id, place.width, place.height)
            }
          }
        }
      }
    }

    /**
     * [overlay]'s scene drawn over the whole [w] × [h] cell at the scale that covers it, centred:
     * the cell crops what overflows. A player lays a child out no bigger than its parent, so the
     * scene isn't a box larger than the cell; each part is drawn instead, on a canvas the size of
     * the cell, where the covering scale puts it ([layOut] places it on the stage). A part with a
     * graphics layer (a door tilting open, a scrim fading at night) is drawn in a cell-sized box
     * with that layer, its pivot moved to where the part is in the cell, so it turns about the same
     * line of the photo at every size. Layers are never nested: the AndroidX player draws one at a
     * time.
     */
    @Composable
    private fun Scene(overlay: Overlay, w: RemoteFloat, h: RemoteFloat) {
      val cover = rMax(w / overlay.width, h / overlay.height)
      // The stage's top left in the cell, in dp.
      val left = (w - cover * overlay.width) / 2f
      val top = (h - cover * overlay.height) / 2f
      overlay.groups.forEach { group ->
        val draws = group.parts.flatMap { partDraws(it) }
        val layer = group.layer
        // A layered part turns about its pivot, in the cell's dp; a plain group has none.
        val origin = layer?.let { layerOrigin(it.id) }
        val pivotX = layer?.let {
          val ox = origin!!.first
          val local =
            ox.constantValueOrNull?.let { c -> (c * it.w + it.x).rf } ?: (ox * it.w + it.x)
          left + cover * local
        }
        val pivotY = layer?.let {
          val oy = origin!!.second
          val local =
            oy.constantValueOrNull?.let { c -> (c * it.h + it.y).rf } ?: (oy * it.h + it.y)
          top + cover * local
        }
        // A canvas draws only within the cell, but a part cropped by it (a door reaching below
        // the cell) may turn into view: drawn [shrink] times its size about its pivot, so the
        // whole of it is on the canvas, and enlarged back by its layer, which scales before it
        // turns. 1 when it fits.
        val shrink =
          if (layer == null) null
          else {
            val l = left + cover * layer.x
            val t = top + cover * layer.y
            val r = l + cover * layer.w
            val b = t + cover * layer.h
            rMin(
              rMin(towards(pivotX!!, l, 0f.rf), towards(pivotX, r, w)),
              rMin(towards(pivotY!!, t, 0f.rf), towards(pivotY, b, h)),
            )
          }
        val canvas: @Composable () -> Unit = {
          RemoteCanvas(RemoteModifier.fillMaxSize()) {
            // The canvas is the cell: its pixels per dp are its width over the cell's.
            val px = width / w
            fun x(dp: Float): RemoteFloat {
              val at = left + cover * dp
              return (if (shrink == null) at else pivotX!! + (at - pivotX) * shrink) * px
            }
            fun y(dp: Float): RemoteFloat {
              val at = top + cover * dp
              return (if (shrink == null) at else pivotY!! + (at - pivotY) * shrink) * px
            }
            fun size(dp: Float): RemoteFloat =
              (if (shrink == null) cover * dp else cover * dp * shrink) * px
            draws.forEach { draw ->
              when (draw) {
                is SceneDraw.Fill ->
                  drawRect(
                    scenePaint(draw.color),
                    RemoteOffset(x(draw.x), y(draw.y)),
                    RemoteSize(size(draw.w), size(draw.h)),
                  )
                is SceneDraw.Picture -> {
                  // The player draws a bitmap with the paint the last draw left: an opaque,
                  // empty rect resets it so the picture draws solid.
                  drawRect(
                    scenePaint(Color.White.rc),
                    RemoteOffset(0f.rf, 0f.rf),
                    RemoteSize(0f.rf, 0f.rf),
                  )
                  drawScaledBitmap(
                    image = draw.bitmap,
                    srcOffset = RemoteOffset(draw.srcX.rf, draw.srcY.rf),
                    srcSize = RemoteSize(draw.srcW.rf, draw.srcH.rf),
                    dstOffset = RemoteOffset(x(draw.x), y(draw.y)),
                    dstSize = RemoteSize(size(draw.w), size(draw.h)),
                  )
                }
              }
            }
          }
        }
        if (layer == null) {
          canvas()
        } else {
          val modifiers = nodes.getValue(layer.id)["modifiers"] as? JsonArray
          RemoteBox(
            applyModifiers(
              RemoteModifier.fillMaxSize(),
              modifiers,
              cover,
              pivot = (pivotX!! / w) to (pivotY!! / h),
              enlarge = 1f.rf / shrink!!,
            ),
          ) {
            canvas()
          }
        }
      }
    }

    /**
     * How far a part's edge at [edge] may be drawn from [pivot] towards it and stay inside [bound]
     * (the cell's edge on that side), as a fraction of the way: 1 when it is inside already, or
     * when the pivot itself is beyond the bound (what lies between stays out of view as the part
     * turns). Never below [MIN_SHRINK].
     */
    private fun towards(pivot: RemoteFloat, edge: RemoteFloat, bound: RemoteFloat): RemoteFloat {
      val room = rAbs(bound - pivot)
      val reach = rAbs(edge - pivot)
      val outward = (edge - pivot) * (bound - pivot)
      val fits = reach.isLessThanOrEqualTo(room).or(outward.isLessThanOrEqualTo(0f.rf))
      return fits.select(1f.rf, rMax(room / rMax(reach, 0.001f.rf), MIN_SHRINK.rf))
    }

    /** A layered part's transform origin, fractions of it: the design's, else its middle. */
    private fun layerOrigin(id: String): Pair<RemoteFloat, RemoteFloat> {
      var x = 0.5f.rf
      var y = 0.5f.rf
      modifiersOf(nodes.getValue(id))
        .filter { it.string("type") == "remoteCall" }
        .forEach { call ->
          val args = call["args"]?.jsonObject.orEmpty()
          number(args["transformOriginX"])?.let { x = it }
          number(args["transformOriginY"])?.let { y = it }
        }
      return x to y
    }

    /** What a scene part draws: its background, then its picture. */
    @Composable
    private fun partDraws(part: Part): List<SceneDraw> {
      val node = nodes.getValue(part.id)
      val fills =
        modifiersOf(node)
          .filter { it.string("type") == "background" }
          .mapNotNull { color(it["color"]) }
          .map { SceneDraw.Fill(it, part.x, part.y, part.w, part.h) }
      if (node.string("componentId") != IMAGE) return fills
      val properties = node.properties()
      val key = literal(properties["assetKey"])!!.content
      val image = images.getValue(key)
      val bitmap = rememberLocalNamedRemoteBitmap(assetName(key)) { image }
      return fills + picture(bitmap, image.width, image.height, part, properties)
    }

    /**
     * [bitmap] ([iw] × [ih] pixels) in [part] as its `contentScale` puts it: stretched to fill
     * (`fillBounds`), cropped to fill (`crop`), or whole and centred (`fit`, and `inside` when it
     * is larger than the part).
     */
    private fun picture(
      bitmap: RemoteImageBitmap,
      iw: Int,
      ih: Int,
      part: Part,
      properties: Map<String, JsonElement>,
    ): SceneDraw.Picture {
      val scale = literal(properties["contentScale"])?.contentOrNull
      val imageAspect = iw.toFloat() / ih
      val partAspect = part.w / part.h
      fun whole(): SceneDraw.Picture {
        val fit =
          minOf(part.w / iw, part.h / ih).let { if (scale == "inside") minOf(it, 1f) else it }
        val dw = iw * fit
        val dh = ih * fit
        return SceneDraw.Picture(
          bitmap,
          0f,
          0f,
          iw.toFloat(),
          ih.toFloat(),
          part.x + (part.w - dw) / 2f,
          part.y + (part.h - dh) / 2f,
          dw,
          dh,
        )
      }
      return when (scale) {
        "fillBounds" ->
          SceneDraw.Picture(
            bitmap,
            0f,
            0f,
            iw.toFloat(),
            ih.toFloat(),
            part.x,
            part.y,
            part.w,
            part.h,
          )
        "crop" ->
          if (imageAspect > partAspect) {
            val sw = ih * partAspect
            SceneDraw.Picture(
              bitmap,
              (iw - sw) / 2f,
              0f,
              sw,
              ih.toFloat(),
              part.x,
              part.y,
              part.w,
              part.h,
            )
          } else {
            val sh = iw / partAspect
            SceneDraw.Picture(
              bitmap,
              0f,
              (ih - sh) / 2f,
              iw.toFloat(),
              sh,
              part.x,
              part.y,
              part.w,
              part.h,
            )
          }
        else -> whole()
      }
    }

    /** One thing a scene canvas draws, in the stage's dp ([Scene] maps it into the cell). */
    private sealed interface SceneDraw {
      class Fill(val color: RemoteColor, val x: Float, val y: Float, val w: Float, val h: Float) :
        SceneDraw

      class Picture(
        val bitmap: RemoteImageBitmap,
        val srcX: Float,
        val srcY: Float,
        val srcW: Float,
        val srcH: Float,
        val x: Float,
        val y: Float,
        val w: Float,
        val h: Float,
      ) : SceneDraw
    }

    /**
     * How far open [slot] (a cover) says it is, `42%`, over the photo's top left corner: the
     * position as reported, not eased, and nothing while it reports none.
     */
    @Composable
    private fun OpenPercent(slot: String) {
      val position = coverPosition(slot)
      RemoteBox(
        RemoteModifier.padding(8.rdp)
          .visibility(position.isGreaterThan(POSITION_PRESENT_ABOVE.rf).select(1.ri, 0.ri)),
      ) {
        RemoteHaOverlayText(position.toDecimalRemoteString(0) + "%", HaType.Title)
      }
    }

    /** A button over the photo: its tap the design's (an entity action, else its slot's tap). */
    @Composable
    private fun OverlayButton(
      id: String,
      width: RemoteFloat,
      height: RemoteFloat,
    ) {
      val properties = nodes.getValue(id).properties()
      val entity = literal(properties["entityId"])?.contentOrNull?.trim().orEmpty()
      val named = literal(properties["action"])?.contentOrNull?.trim().orEmpty()
      val toggleable = literal(properties["toggleable"])?.booleanOrNull ?: false
      val action =
        when {
          entity.isEmpty() -> null
          named.isNotEmpty() -> HaEntityAction(entity, named).toRemoteAction()
          toggleable -> HaAction.Toggle(entity).toRemoteAction()
          else -> HaAction.MoreInfo(entity).toRemoteAction()
        }
      RemoteHaOverlayButton(
        label = literal(properties["name"])?.contentOrNull.orEmpty(),
        icon =
          overlayGlyphFor(
            named.ifEmpty { null },
            HaCardIcons.vector(literal(properties["icon"])?.contentOrNull ?: "light"),
          ),
        action = action,
        widthDp = width,
        heightDp = height,
      )
    }

    @Composable
    private fun Node(
      id: String,
      outer: RemoteModifier,
      sceneScale: RemoteFloat?,
      weigh: ((RemoteModifier, Float) -> RemoteModifier)? = null,
    ) {
      val node = nodes.getValue(id)
      val properties = node.properties()
      // A child's `weight` is its share of what its row or column leaves; elsewhere it means
      // nothing.
      val weighted =
        literal(properties["weight"])
          ?.floatOrNull
          ?.takeIf { it > 0f && weigh != null }
          ?.let { weigh!!(outer, it) } ?: outer
      val modifier = applyModifiers(weighted, node["modifiers"] as? JsonArray, sceneScale)
      when (node.string("componentId")) {
        BOX ->
          RemoteBox(modifier = modifier, contentAlignment = alignment(properties)) {
            children(id).forEach { Node(it, RemoteModifier, sceneScale) }
          }
        COLUMN ->
          RemoteColumn(
            modifier = modifier,
            verticalArrangement = verticalArrangement(properties),
            horizontalAlignment = horizontalAlignment(properties),
          ) {
            children(id).forEach { Node(it, RemoteModifier, sceneScale) { m, w -> m.weight(w.rf) } }
          }
        COLLAPSIBLE_COLUMN ->
          RemoteCollapsibleColumn(
            modifier = modifier,
            verticalArrangement = verticalArrangement(properties),
            horizontalAlignment = horizontalAlignment(properties),
          ) {
            children(id).forEach { Node(it, RemoteModifier, sceneScale) { m, w -> m.weight(w.rf) } }
          }
        COLLAPSIBLE_ROW ->
          RemoteCollapsibleRow(
            modifier = modifier,
            horizontalArrangement = horizontalArrangement(properties),
            verticalAlignment = verticalAlignment(properties),
          ) {
            children(id).forEach { Node(it, RemoteModifier, sceneScale) { m, w -> m.weight(w.rf) } }
          }
        SWITCH -> Switch(id, properties, modifier, sceneScale)
        BUTTON -> {
          val entity = literal(properties["entityId"])?.contentOrNull.orEmpty()
          HaCardButton(
            name = literal(properties["name"])?.contentOrNull.orEmpty(),
            modifier = modifier,
            entityId = entity,
            icon = literal(properties["icon"])?.contentOrNull ?: "light",
            showName = literal(properties["showName"])?.booleanOrNull ?: true,
            toggleable = literal(properties["toggleable"])?.booleanOrNull ?: false,
            isOn = literal(properties["isOn"])?.booleanOrNull ?: false,
            action = literal(properties["action"])?.contentOrNull.orEmpty(),
          )
        }
        ROW ->
          RemoteRow(
            modifier = modifier,
            horizontalArrangement = horizontalArrangement(properties),
            verticalAlignment = verticalAlignment(properties),
          ) {
            children(id).forEach { Node(it, RemoteModifier, sceneScale) { m, w -> m.weight(w.rf) } }
          }
        IMAGE -> {
          val key = literal(properties["assetKey"])!!.content
          // Baked in, under a name of the design's own (no dot): no card binding reads it.
          val bitmap = rememberLocalNamedRemoteBitmap(assetName(key)) { images.getValue(key) }
          RemoteImage(
            bitmap = bitmap,
            contentDescription = literal(properties["contentDescription"])?.contentOrNull?.rs,
            modifier = modifier,
            contentScale = contentScale(literal(properties["contentScale"])?.contentOrNull),
          )
        }
        TEXT -> {
          val theme = currentRemoteHaTheme()
          RemoteText(
            text = string(properties["text"]) ?: "".rs,
            modifier = modifier,
            color = color(properties["color"]) ?: theme.primaryText,
            fontSize =
              literal(properties["fontSize"])?.floatOrNull?.roundToInt()?.rsp ?: HaType.Body,
            maxLines = literal(properties["maxLines"])?.intOrNull ?: Int.MAX_VALUE,
          )
        }
        // A card's own surface: the app draws the card's frame, so it is only its content.
        else -> children(id).forEach { Node(it, modifier, sceneScale) }
      }
    }

    /**
     * A switch: its label (and icon) beside a toggle drawn from the slot's live `is_on`, the whole
     * of it one tap target. The tap is a toggle of the slot's entity (`light.s0`), which the host
     * resolves to the card's own action for that slot (`CardTemplatePlayback.resolveTap`): a design
     * never names a real entity or a service. The switch follows the pushed `is_on` only, with no
     * optimistic flip, as the converters' switches do.
     */
    @Composable
    private fun Switch(
      id: String,
      properties: Map<String, JsonElement>,
      modifier: RemoteModifier,
      sceneScale: RemoteFloat?,
    ) {
      val checked = properties.getValue("checked")
      val variable = checked.jsonObject.string("variable")!!
      val entity = slotEntity(variable)!!
      val isOn = boolean(checked)!!
      val tap = HaAction.Toggle(entity).toRemoteAction()
      val slots = nodes.getValue(id)["slots"]?.jsonObject.orEmpty()
      fun slot(name: String) =
        (slots[name] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
      RemoteRow(
        modifier = if (tap != null) modifier.haClickable(tap) else modifier,
        horizontalArrangement = RemoteArrangement.spacedBy(8.rdp),
        verticalAlignment = RemoteAlignment.CenterVertically,
      ) {
        slot("icon").forEach { Node(it, RemoteModifier, sceneScale) }
        val labels = slot("label") + slot("secondaryLabel")
        if (labels.isNotEmpty()) {
          RemoteColumn { labels.forEach { Node(it, RemoteModifier, sceneScale) } }
        }
        RemoteHaToggleSwitch(
          isOn = isOn,
          activeAccent = HaStateColor.activeFor(EntityState(entity, "on")).rc,
          inactiveAccent = haNeutralAccent(),
        )
      }
    }

    /**
     * [modifiers] after [start]. A size reading state snaps to its new value: the player measures
     * when a value changes, so a tween there would be measured at its old value. A state-driven
     * offset, a scale, a rotation and alpha are drawn instead, which tween: together one
     * `graphicsLayer` (a player takes one per element) where the first of them is, so what follows
     * it (a background, the content) is drawn moved, scaled and faded. Translations add, scales and
     * alphas multiply, rotations add. A layer draws its translation unscaled, as an offset before a
     * scale does.
     */
    @Composable
    private fun applyModifiers(
      start: RemoteModifier,
      modifiers: JsonArray?,
      sceneScale: RemoteFloat?,
      /**
       * Given, only the layer is applied, turning about this point (fractions of what it is applied
       * to) rather than the design's transform origin, and scaled by [enlarge] more.
       */
      pivot: Pair<RemoteFloat, RemoteFloat>? = null,
      enlarge: RemoteFloat? = null,
    ): RemoteModifier {
      val all = modifiers.orEmpty().map { it.jsonObject }
      var translationX: RemoteFloat? = null
      var translationY: RemoteFloat? = null
      var scaleX: RemoteFloat? = null
      var scaleY: RemoteFloat? = null
      var rotation: RemoteFloat? = null
      var rotationXAxis: RemoteFloat? = null
      var rotationYAxis: RemoteFloat? = null
      var originX: RemoteFloat? = null
      var originY: RemoteFloat? = null
      var cameraDistance: RemoteFloat? = null
      var alpha: RemoteFloat? = null
      fun fit(value: RemoteFloat): RemoteFloat = sceneScale?.let { value * it } ?: value
      fun RemoteFloat?.plus(other: RemoteFloat) = this?.let { it + other } ?: other
      fun RemoteFloat?.times(other: RemoteFloat) = this?.let { it * other } ?: other
      fun isLayer(m: JsonObject): Boolean =
        when (m.string("type")) {
          "scale",
          "rotate",
          "alpha" -> true
          "remoteCall" -> m.string("name") == GRAPHICS_LAYER
          "offset" ->
            number(m["xDp"])?.constantValueOrNull == null ||
              number(m["yDp"])?.constantValueOrNull == null
          else -> false
        }
      all.filter(::isLayer).forEach { m ->
        when (m.string("type")) {
          "offset" -> {
            translationX =
              translationX.plus(RemoteDp(fit(animated(number(m["xDp"]) ?: 0f.rf))).toPx())
            translationY =
              translationY.plus(RemoteDp(fit(animated(number(m["yDp"]) ?: 0f.rf))).toPx())
          }
          "scale" -> {
            scaleX = scaleX.times(animated(number(m["scaleX"]) ?: 1f.rf))
            scaleY = scaleY.times(animated(number(m["scaleY"]) ?: 1f.rf))
          }
          "rotate" -> rotation = rotation.plus(animated(number(m["degrees"]) ?: 0f.rf))
          "remoteCall" -> {
            val args = m["args"]?.jsonObject.orEmpty()
            number(args["rotationX"])?.let { rotationXAxis = rotationXAxis.plus(animated(it)) }
            number(args["rotationY"])?.let { rotationYAxis = rotationYAxis.plus(animated(it)) }
            number(args["rotationZ"])?.let { rotation = rotation.plus(animated(it)) }
            number(args["scaleX"])?.let { scaleX = scaleX.times(animated(it)) }
            number(args["scaleY"])?.let { scaleY = scaleY.times(animated(it)) }
            number(args["alpha"])?.let { alpha = alpha.times(animated(it)) }
            originX = number(args["transformOriginX"]) ?: originX
            originY = number(args["transformOriginY"]) ?: originY
            cameraDistance = number(args["cameraDistance"]) ?: cameraDistance
          }
          "alpha" -> alpha = alpha.times(animated(number(m["alpha"]) ?: 1f.rf))
        }
      }
      var applied = start
      var layered = false
      all.forEach { m ->
        if (isLayer(m)) {
          if (!layered) {
            layered = true
            applied = applied.graphicsLayer {
              translationX?.let { this.translationX = it }
              translationY?.let { this.translationY = it }
              (enlarge?.let { e -> scaleX?.let { it * e } ?: e } ?: scaleX)?.let {
                this.scaleX = it
              }
              (enlarge?.let { e -> scaleY?.let { it * e } ?: e } ?: scaleY)?.let {
                this.scaleY = it
              }
              rotation?.let { rotationZ = it }
              rotationXAxis?.let { rotationX = it }
              rotationYAxis?.let { rotationY = it }
              if (pivot != null) {
                transformOriginX = pivot.first
                transformOriginY = pivot.second
              } else {
                originX?.let { transformOriginX = it }
                originY?.let { transformOriginY = it }
              }
              cameraDistance?.let { this.cameraDistance = it }
              alpha?.let { this.alpha = it }
            }
          }
          return@forEach
        }
        if (pivot != null) return@forEach
        applied =
          when (m.string("type")) {
            "fillMaxWidth" -> applied.fillMaxWidth()
            "fillMaxHeight" -> applied.fillMaxHeight()
            "fillMaxSize" -> applied.fillMaxSize()
            "size" ->
              applied.size(
                RemoteDp(fit(size(m["widthDp"]))),
                RemoteDp(fit(size(m["heightDp"]))),
              )
            "width" -> applied.width(RemoteDp(fit(size(m["widthDp"]))))
            "height" -> applied.height(RemoteDp(fit(size(m["heightDp"]))))
            "offset" ->
              applied.offset(
                RemoteDp(fit(size(m["xDp"]))),
                RemoteDp(fit(size(m["yDp"]))),
              )
            "padding" ->
              applied.padding(
                start = RemoteDp(fit(size(m["startDp"]))),
                top = RemoteDp(fit(size(m["topDp"]))),
                end = RemoteDp(fit(size(m["endDp"]))),
                bottom = RemoteDp(fit(size(m["bottomDp"]))),
              )
            "background" -> color(m["color"])?.let { applied.background(it) } ?: applied
            else -> applied
          }
      }
      return applied
    }

    /** A layout number: a literal, a state variable or a select, applied as it changes. */
    private fun size(value: JsonElement?): RemoteFloat = number(value) ?: 0f.rf

    /** [number], tweened when it changes; a constant as it is. */
    @Composable
    private fun animated(number: RemoteFloat): RemoteFloat =
      if (number.constantValueOrNull != null || number in eased) number
      else animateRemoteFloat(number)

    /**
     * The covers whose `is_on` the design picks numbers by (`cover.s0`): each such pick follows the
     * cover's position instead ([openFraction]).
     */
    private val coverSlots: List<String> =
      variables.keys
        .mapNotNull { COVER_IS_ON.find(it)?.groupValues?.get(1) }
        .filter { it in positions }
        .distinct()

    /** Each of [coverSlots]' [openFraction], eased by the card style's motion: set by [Render]. */
    private val openFractions = HashMap<String, RemoteFloat>()

    /** Numbers already eased ([openFractions] picks), which [animated] doesn't tween again. */
    private val eased: MutableSet<RemoteFloat> =
      java.util.Collections.newSetFromMap(java.util.IdentityHashMap())

    /**
     * How far open [slot] (a cover) is, 0 closed to 1 open: its `current_position` over 100 while
     * it reports one, held there while it is `opening` or `closing` until it reports the next, and
     * only when it reports none its `is_on` (1 open, 0 closed). The host pushes the position as
     * `<slot>.current_position` (the tile's cover recipe, [HaLiveBindings.ABSENT] without one), so
     * a door drawn half up stays half up rather than snapping to the end of its travel.
     */
    private fun openFraction(slot: String): RemoteFloat {
      val position = coverPosition(slot)
      val name = "$slot.is_on"
      val initial = variables[name]?.get("initialValue")?.jsonPrimitive?.booleanOrNull ?: false
      val isOn = RemoteBoolean.createNamedRemoteBoolean(name, initial, RemoteValue.Domain.User)
      return position
        .isGreaterThan(POSITION_PRESENT_ABOVE.rf)
        .select(rMin(rMax(position / 100f, 0f.rf), 1f.rf), isOn.select(1f.rf, 0f.rf))
    }

    /** [slot]'s `current_position` as the host pushes it, [HaLiveBindings.ABSENT] without one. */
    private fun coverPosition(slot: String): RemoteFloat =
      RemoteFloat.createNamedRemoteFloat(
        "$slot.${HaLiveBindings.CURRENT_POSITION}",
        HaLiveBindings.ABSENT,
        RemoteValue.Domain.User,
      )

    /**
     * A pick between two numbers by a cover's `is_on` (`select(cover.s0.is_on, 86, 0)`, a door's
     * tilt): the closed number moving to the open one as the cover opens ([openFraction]), or null
     * when [condition] isn't a cover's `is_on`.
     */
    private fun coverPick(
      condition: JsonElement,
      open: RemoteFloat,
      closed: RemoteFloat,
    ): RemoteFloat? {
      val variable =
        (condition as? JsonObject)?.takeIf { it.string("type") == "state" }?.string("variable")
      val slot =
        variable?.let { COVER_IS_ON.find(it)?.groupValues?.get(1) }?.takeIf { it in positions }
          ?: return null
      val eased = openFractions[slot]
      val fraction = eased ?: openFraction(slot)
      val picked = closed + (open - closed) * fraction
      if (eased != null && picked.constantValueOrNull == null) this.eased += picked
      return picked
    }

    private fun number(value: JsonElement?): RemoteFloat? {
      if (value == null || value is kotlinx.serialization.json.JsonNull) return null
      if (value is JsonPrimitive) return value.floatOrNull?.rf
      val obj = value.jsonObject
      return when (obj.string("type")) {
        "state" -> namedFloat(obj.string("variable")!!)
        "system" -> system(obj.string("value"))
        "expr" -> expression(obj.string("op"), obj.getValue("args").jsonArray)
        else -> literal(obj)?.floatOrNull?.rf
      }
    }

    /**
     * A number expression, in Remote Compose's own operations so the player evaluates it live: a
     * state change, or the clock (`time.*`), moves it with no re-encode.
     */
    private fun expression(op: String?, args: JsonArray): RemoteFloat? {
      fun at(i: Int): RemoteFloat = number(args.getOrNull(i)) ?: 0f.rf
      return when (op) {
        "select" -> coverPick(args[0], at(1), at(2)) ?: boolean(args[0])?.select(at(1), at(2))
        "add" -> at(0) + at(1)
        "mul" -> at(0) * at(1)
        "sub" -> at(0) - at(1)
        "div" -> at(0) / at(1)
        "mod" -> at(0).rem(at(1))
        "neg" -> -at(0)
        "min" -> rMin(at(0), at(1))
        "max" -> rMax(at(0), at(1))
        "clamp" -> rMin(rMax(at(0), at(1)), at(2))
        "abs" -> rAbs(at(0))
        "floor" -> rFloor(at(0))
        "ceil" -> rCeil(at(0))
        "round" -> rRound(at(0))
        "sqrt" -> rSqrt(at(0))
        "sin" -> rSin(at(0))
        "cos" -> rCos(at(0))
        "tan" -> rTan(at(0))
        "asin" -> rAsin(at(0))
        "acos" -> rAcos(at(0))
        "atan" -> rAtan(at(0))
        "radians" -> toRad(at(0))
        "degrees" -> toDeg(at(0))
        "lerp" -> at(0) + (at(1) - at(0)) * at(2)
        // GLSL's: 0 at or below edge0, 1 at or above edge1, smooth between.
        "smoothstep" -> {
          val t = rMin(rMax((at(2) - at(0)) / (at(1) - at(0)), 0f.rf), 1f.rf)
          t * t * (3f.rf - t * 2f)
        }
        else -> null
      }
    }

    /** A clock value the player keeps current: local time, the date and the UTC offset. */
    private fun system(name: String?): RemoteFloat? =
      when (name) {
        "time.hour" -> RemoteTimeVariables.hourOfDay.toRemoteFloat()
        "time.minuteOfDay" -> RemoteTimeVariables.minuteOfDay.toRemoteFloat()
        "time.secondOfHour" -> RemoteTimeVariables.secondOfHour.toRemoteFloat()
        "time.dayOfWeek" -> RemoteTimeVariables.dayOfWeek.toRemoteFloat()
        "time.dayOfMonth" -> RemoteTimeVariables.dayOfMonth.toRemoteFloat()
        "time.month" -> RemoteTimeVariables.month.toRemoteFloat()
        "time.dayOfYear" -> RemoteTimeVariables.dayOfYear.toRemoteFloat()
        "time.year" -> RemoteTimeVariables.year.toRemoteFloat()
        "time.utcOffset" -> RemoteTimeVariables.utcOffsetSeconds.toRemoteFloat()
        else -> null
      }

    private fun boolean(value: JsonElement): RemoteBoolean? {
      if (value is JsonPrimitive) return value.booleanOrNull?.let { RemoteBoolean(it) }
      val obj = value.jsonObject
      return when (obj.string("type")) {
        "state" -> {
          val name = obj.string("variable")!!
          val initial = variables[name]?.get("initialValue")?.jsonPrimitive?.booleanOrNull ?: false
          RemoteBoolean.createNamedRemoteBoolean(bare(name), initial, domainOf(name))
        }
        "expr" -> {
          val args = obj.getValue("args").jsonArray
          val a = number(args.getOrNull(0)) ?: return null
          val b = number(args.getOrNull(1)) ?: return null
          when (obj.string("op")) {
            "lt" -> a.isLessThan(b)
            "le" -> a.isLessThanOrEqualTo(b)
            "gt" -> a.isGreaterThan(b)
            "ge" -> a.isGreaterThanOrEqualTo(b)
            "eq" -> a.isEqualTo(b)
            "ne" -> a.isNotEqualTo(b)
            else -> null
          }
        }
        else -> literal(obj)?.booleanOrNull?.let { RemoteBoolean(it) }
      }
    }

    private fun namedFloat(name: String): RemoteFloat {
      val declaration = variables.getValue(name)
      val initial = declaration["initialValue"]?.jsonPrimitive
      return when (declaration["valueType"]?.jsonPrimitive?.contentOrNull) {
        "bool" ->
          RemoteBoolean.createNamedRemoteBoolean(
              bare(name),
              initial?.booleanOrNull ?: false,
              domainOf(name),
            )
            .select(1f.rf, 0f.rf)
        else ->
          RemoteFloat.createNamedRemoteFloat(
            bare(name),
            initial?.floatOrNull ?: 0f,
            domainOf(name),
          )
      }
    }

    private fun string(value: JsonElement?): RemoteString? {
      val obj = value as? JsonObject ?: return null
      if (obj.string("type") != "state") return literal(obj)?.contentOrNull?.rs
      val name = obj.string("variable")!!
      val initial = variables[name]?.get("initialValue")?.jsonPrimitive?.contentOrNull.orEmpty()
      return RemoteString.createNamedRemoteString(bare(name), initial, domainOf(name))
    }

    /**
     * A state variable's named-value domain: a shared value's own (`HA:sun.sun.elevation`, pushed
     * by every host as [HaSharedValues]), else `USER`, where a card's own values are pushed.
     */
    private fun domainOf(name: String): RemoteValue.Domain =
      if (HaSharedValues.isShared(name)) SHARED_DOMAIN else RemoteValue.Domain.User

    /** [name] without its domain: the domain prefixes it again in the document. */
    private fun bare(name: String): String =
      if (HaSharedValues.isShared(name)) name.removePrefix(HaSharedValues.PREFIX) else name

    /**
     * A colour value: a literal (`#RRGGBB`, `#AARRGGBB`), or a theme role (`colorToken`) resolved
     * in the theme the design is captured for, so each published theme draws its own: light, dark
     * and every palette. [NIGHT] is black in a dark theme and clear in a light one, for a scrim
     * that only darkens at night.
     */
    @Composable
    private fun color(value: JsonElement?): RemoteColor? {
      val obj = value as? JsonObject
      val name = (obj?.get("value") as? JsonPrimitive)?.contentOrNull ?: return null
      if (obj.string("type") != "colorToken") return hexColor(name)
      return tokenColor(name, currentRemoteHaTheme(), dark)
    }

    private fun children(id: String): List<String> =
      nodes[id]?.get("slots")?.jsonObject.orEmpty().values.flatMap { slot ->
        (slot as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
      }
  }

  /**
   * What a draft may use, as [problems] checks it: every component (with what it draws), modifier,
   * literal and dynamic value type, expression (with its arity), clock value, remote call and its
   * arguments, and colour token. An agent session's guide shows it, so an agent learns what this
   * compiler draws rather than guessing and being refused.
   */
  data class Capabilities(
    val catalog: String,
    /** Component id to a line on what it draws. */
    val components: Map<String, String>,
    val modifiers: List<String>,
    val literalTypes: List<String>,
    /** The value types that read state: drawn live only in [dynamicLiveIn]. */
    val dynamicTypes: List<String>,
    /** Where a [dynamicTypes] value is drawn live; anywhere else it is refused. */
    val dynamicLiveIn: List<String>,
    /** Expression op to the number of values it takes. */
    val expressions: Map<String, Int>,
    val systemValues: List<String>,
    /** The `remoteCall` modifiers drawn, to the arguments each takes. */
    val remoteCalls: Map<String, List<String>>,
    val colorTokens: List<String>,
  )

  companion object {
    const val CATALOG = "ha-cards"

    /**
     * Bumped when a compiler change should recompile existing unpinned UI Builder publications
     * without waiting for a new revision (e.g. a newly supported component or layout fix). Stored
     * publications written before this version existed default to `0`.
     */
    const val COMPILER_VERSION: Int = 3

    /** What a draft may use: see [Capabilities]. */
    fun capabilities(): Capabilities =
      Capabilities(
        catalog = CATALOG,
        components = COMPONENTS,
        modifiers = MODIFIERS.toList(),
        literalTypes = LITERALS.toList(),
        dynamicTypes = DYNAMIC.toList(),
        dynamicLiveIn =
          listOf(
            "any modifier's values",
            "a $TEXT's text",
            "a $SWITCH's checked (a slot's is_on only)",
          ),
        expressions = EXPRESSIONS,
        systemValues = SYSTEM_VALUES.toList(),
        remoteCalls = mapOf(GRAPHICS_LAYER to GRAPHICS_LAYER_ARGS.toList()),
        colorTokens = COLOR_TOKENS.toList(),
      )

    /** How a door moves to each position its cover reports: see [Design.Render]. */
    private val FOLLOW = RcMotionSpec.Tween(0.25f, RcEasing.Linear)

    private val SHARED_DOMAIN = RemoteValue.Domain(HaSharedValues.DOMAIN)
    private const val BOX = "layout/box"
    private const val COLUMN = "layout/column"
    private const val ROW = "layout/row"
    private const val IMAGE = "asset/image"
    private const val TEXT = "ha-cards/remote-text"
    private const val COLLAPSIBLE_ROW = "layout/collapsible-row"
    private const val COLLAPSIBLE_COLUMN = "layout/collapsible-column"

    /**
     * `ha-cards/button`: a Home Assistant button. Its `entityId` names a slot (`cover.s0`) and its
     * `action` one of that domain's entity actions (`open_cover`); its tap sends that action, which
     * the host runs on the card's own entity. Over a photo it is drawn as [RemoteHaOverlayButton].
     */
    const val BUTTON = "ha-cards/button"

    /** A slot entity: `<domain>.s<N>`. */
    private val SLOT_ENTITY = Regex("^[a-z_]+\\.s\\d+$")

    /** The smallest a button over a photo is made each way, where its cell has room: 48 dp. */
    const val MIN_TARGET_DP = 48f

    /** Where one button over a photo goes, and its size, all in dp. */
    internal class Place(
      val x: RemoteFloat,
      val y: RemoteFloat,
      val width: RemoteFloat,
      val height: RemoteFloat,
    )

    /**
     * Where [count] buttons go over a [w] × [h] dp photo (see [Design.PhotoWithControls]): along
     * the right edge of a wide one, the bottom of a square or tall one, worked out in the
     * document's own operations so the player redoes it when the size changes.
     */
    internal fun buttonPlaces(w: RemoteFloat, h: RemoteFloat, count: Int): List<Place> {
      val n = count.toFloat()
      val pad = rMin(6f.rf, rMin(w, h) * 0.05f)
      val gap = pad
      val wide = w.isGreaterThan(h * WIDE_RATIO)
      // Wide, one over the other.
      val stackedH = (h - pad * 2f - gap * (n - 1f)) / n
      val stacks = stackedH.isGreaterThanOrEqualTo(MIN_TARGET_DP.rf)
      val stackH = rMin(stackedH, MAX_BUTTON_DP.rf)
      val stackW = rMin(rMax(w * 0.2f, 56f.rf), rMin(MAX_BUTTON_DP.rf, w * 0.45f))
      // Wide and short, side by side at the right.
      val sideH = rMin(h - pad * 2f, MAX_BUTTON_DP.rf)
      // Each gets the target's width where the whole cell has room for it, even past its half.
      val acrossAll = (w - pad * 2f - gap * (n - 1f)) / n
      val sideRoom = rMax((w * 0.5f - gap * (n - 1f)) / n, rMin(MIN_TARGET_DP.rf, acrossAll))
      val sideW = rMin(rMax(sideH, MIN_TARGET_DP.rf), rMin(MAX_BUTTON_DP.rf, sideRoom))
      // Square or tall, side by side along the bottom: into the edge padding before under 48 dp.
      val rowW =
        rMin(
          rMax(acrossAll, rMin(MIN_TARGET_DP.rf, (w - gap * (n - 1f)) / n)),
          (MAX_BUTTON_DP + 24f).rf,
        )
      val rowH = rMin(rMax(h * 0.3f, MIN_TARGET_DP.rf), rMin(h - pad * 2f, MAX_BUTTON_DP.rf))
      return (0 until count).map { i ->
        val k = i.toFloat()
        val stack =
          Place(
            x = w - pad - stackW,
            y = (h - (stackH * n + gap * (n - 1f))) / 2f + (stackH + gap) * k,
            width = stackW,
            height = stackH,
          )
        val side =
          Place(
            x = w - pad - sideW * (n - k) - gap * (n - 1f - k),
            y = (h - sideH) / 2f,
            width = sideW,
            height = sideH,
          )
        val row =
          Place(
            x = (w - (rowW * n + gap * (n - 1f))) / 2f + (rowW + gap) * k,
            y = h - pad - rowH,
            width = rowW,
            height = rowH,
          )
        fun pick(f: (Place) -> RemoteFloat) = wide.select(stacks.select(f(stack), f(side)), f(row))
        Place(pick { it.x }, pick { it.y }, pick { it.width }, pick { it.height })
      }
    }

    /** A cell this much wider than tall is wide: its buttons go along its right edge. */
    private const val WIDE_RATIO = 1.15f

    /** The largest a button over a photo grows, each way. */
    private const val MAX_BUTTON_DP = 96f

    /**
     * `ha-cards/remote-switch-button`, as the design server seeds a toggleable slot: `checked`
     * reads the slot's `is_on`, and its `label` slot holds the state text.
     */
    const val SWITCH = "ha-cards/remote-switch-button"

    /**
     * The slot entity (`light.s0`) a slot binding (`light.s0.is_on`) is of; null if it isn't one.
     */
    private val SLOT_IS_ON = Regex("^([a-z_]+\\.s\\d+)\\.is_on$")

    /** The least a cropped layered part is drawn shrunk by ([Scene]): past it, it is cropped. */
    private const val MIN_SHRINK = 0.05f

    /** A cover slot's `is_on` (`cover.s0.is_on`): what [coverPick] reads the position for. */
    private val COVER_IS_ON = Regex("^(cover\\.s\\d+)\\.is_on$")

    /** Below this a pushed position is [HaLiveBindings.ABSENT]: the cover reports none. */
    private const val POSITION_PRESENT_ABOVE = -1000f

    private fun slotEntity(variable: String): String? =
      SLOT_IS_ON.find(variable)?.groupValues?.get(1)

    /** The components drawn here, each with what it draws: [capabilities] tells an agent. */
    private val COMPONENTS: Map<String, String> =
      linkedMapOf(
        BOX to "Stacks its children over one another, placed by its alignment.",
        COLUMN to
          "Lays its children out top to bottom; a child's weight shares the height left over.",
        ROW to "Lays its children out left to right; a child's weight shares the width left over.",
        IMAGE to "Draws a picture attached to the session (assetKey), scaled by contentScale.",
        TEXT to "Draws text (text, color, fontSize, maxLines); its text may read state live.",
        COLLAPSIBLE_ROW to
          "A row whose children that don't fit drop out as the card narrows, never overflowing.",
        COLLAPSIBLE_COLUMN to
          "A column whose children that don't fit drop out as the card gets shorter.",
        BUTTON to
          "A Home Assistant button (name, icon, entityId a slot, action one of its entity " +
            "actions). Beside a photo in a stage, the buttons lie over the photo and follow the " +
            "cell's size.",
        SWITCH to
          "An on/off switch: checked reads a slot's is_on (light.s0.is_on); a tap toggles that " +
            "slot's entity.",
        "ha-cards/dashboard-card" to
          "The card's own surface: the app draws its frame, so only its content is drawn.",
        "ha-cards/dashboard-section" to "A section's surface: only its content is drawn.",
        "ha-cards/remote-card" to
          "The card's own surface: the app draws its frame, so only its content is drawn.",
      )

    private val MODIFIERS =
      setOf(
        "fillMaxWidth",
        "fillMaxHeight",
        "fillMaxSize",
        "size",
        "width",
        "height",
        "offset",
        "padding",
        "alpha",
        "scale",
        "rotate",
        "background",
        "remoteCall",
      )

    private val LITERALS =
      setOf("string", "bool", "int", "float", "dimension", "color", "enum", "null")

    /** Values that read state: drawn live in modifiers and a text's text, refused elsewhere. */
    private val DYNAMIC = setOf("state", "expr", "system")

    /** The expressions drawn here, by how many values each takes: UI Builder's arities. */
    private val EXPRESSIONS: Map<String, Int> =
      mapOf("select" to 3, "clamp" to 3, "smoothstep" to 3, "lerp" to 3) +
        listOf("add", "mul", "sub", "div", "mod", "min", "max", "lt", "le", "gt", "ge", "eq", "ne")
          .associateWith { 2 } +
        listOf(
            "neg",
            "abs",
            "floor",
            "ceil",
            "round",
            "sqrt",
            "sin",
            "cos",
            "tan",
            "asin",
            "acos",
            "atan",
            "radians",
            "degrees",
          )
          .associateWith { 1 }

    /** The clock values drawn here, which the player keeps current. */
    private val SYSTEM_VALUES =
      setOf(
        "time.hour",
        "time.minuteOfDay",
        "time.secondOfHour",
        "time.dayOfWeek",
        "time.dayOfMonth",
        "time.month",
        "time.dayOfYear",
        "time.year",
        "time.utcOffset",
      )

    /**
     * The `remoteCall` drawn here: RemoteModifier's `graphicsLayer`, for what the catalog's own
     * modifiers can't say, a turn in perspective above all. `rotationX` tilts an element about a
     * horizontal axis (0 flat to 90 edge-on; it may read state, and tweens), at `transformOriginY`
     * (0 the top edge, 1 the bottom; the middle by default), with `cameraDistance` setting how
     * strong the perspective is. An up-and-over door is its picture tilted about its top edge, its
     * bottom swinging out and up and growing nearer. Joined into the element's one layer.
     */
    const val GRAPHICS_LAYER = "graphicsLayer"

    private val GRAPHICS_LAYER_ARGS =
      setOf(
        "rotationX",
        "rotationY",
        "rotationZ",
        "scaleX",
        "scaleY",
        "alpha",
        "transformOriginX",
        "transformOriginY",
        "cameraDistance",
      )

    /** Black in a dark theme, clear in a light one: a scrim for night. */
    const val NIGHT = "night"

    /** The palette's hero colour (`placeholderAccent`). */
    const val ACCENT = "accent"

    /**
     * The colour [token] names in [theme]: a card theme role, [ACCENT] (`placeholderAccent`), or
     * [NIGHT], black when [dark] and clear otherwise; null for a token not in [COLOR_TOKENS]. The
     * Remote JSON export restates these as the catalog's `remoteJson.colors`
     * (docs/REMOTE_JSON_RECIPES.md), which `UiBuilderDesignCompilerTest` holds to this.
     */
    internal fun tokenColor(token: String, theme: RemoteHaTheme, dark: Boolean): RemoteColor? =
      when (token) {
        NIGHT -> Color(if (dark) 0xFF000000.toInt() else 0x00000000).rc
        ACCENT,
        "placeholderAccent" -> theme.placeholderAccent
        "cardBackground" -> theme.cardBackground
        "dashboardBackground" -> theme.dashboardBackground
        "sectionBackground" -> theme.sectionBackground
        "primaryText" -> theme.primaryText
        "secondaryText" -> theme.secondaryText
        "linkText" -> theme.linkText
        "divider" -> theme.divider
        "placeholderBackground" -> theme.placeholderBackground
        "unknownAccent" -> theme.unknownAccent
        else -> null
      }

    /** The colour tokens a design may name: the card theme's roles, [ACCENT] and [NIGHT]. */
    val COLOR_TOKENS =
      setOf(
        NIGHT,
        ACCENT,
        "cardBackground",
        "dashboardBackground",
        "sectionBackground",
        "primaryText",
        "secondaryText",
        "linkText",
        "divider",
        "placeholderAccent",
        "placeholderBackground",
        "unknownAccent",
      )

    /** A phone card's pictures, together: 256 KB, see [imageBudget]. */
    const val MOBILE_APP_IMAGE_BUDGET = 256 * 1024

    /**
     * The bytes a template's pictures may take on [surface], all of them together, as PNG: what its
     * host can hold. A phone card's copy is also what its launcher widget draws (the app bakes the
     * dashboard's design into the widget, `LauncherCardDesigns`), whose whole document must cross
     * Binder in a widget update under 512 KB: its pictures get half that,
     * [MOBILE_APP_IMAGE_BUDGET], so the widget is well inside it. A launcher or Wear widget design,
     * which the phone hands over in a transaction or a Bluetooth message with everything else it
     * shows, gets about 50 KB.
     */
    fun imageBudget(surface: DesignSurface): Int =
      when (surface) {
        DesignSurface.MobileApp -> MOBILE_APP_IMAGE_BUDGET
        DesignSurface.WearApp -> 128 * 1024
        DesignSurface.Launcher,
        DesignSurface.WearWidget -> 50 * 1024
      }

    /**
     * [assets] as pictures whose PNGs (as a template bakes them) take at most [budgetBytes]
     * together. The first that fits, best first: full size in full colour, then fewer colours (5
     * bits a channel, then 4: a photo's PNG roughly halves, with little to see), then each a
     * smaller size, all pictures scaled alike. Past the smallest it tries, the smallest.
     */
    fun fitPictures(assets: Map<String, ByteArray>, budgetBytes: Int): Map<String, ImageBitmap> {
      val images = assets.mapValues { (_, bytes) -> Image.makeFromEncoded(bytes) }
      var smallest: Map<String, Image> = images
      for (scale in SCALES) {
        for (bits in listOf(8, 5, 4)) {
          val candidate = images.mapValues { (_, image) -> reduced(image, scale, bits) }
          smallest = candidate
          val size = candidate.values.sumOf { pngBytes(it) }
          if (size <= budgetBytes) return candidate.mapValues { it.value.toComposeImageBitmap() }
        }
      }
      return smallest.mapValues { it.value.toComposeImageBitmap() }
    }

    private val SCALES = listOf(1f, 0.85f, 0.7f, 0.6f, 0.5f, 0.42f, 0.35f, 0.3f, 0.25f, 0.2f, 0.15f)

    /** [image] at [scale] of its size, each channel kept to its top [bits] bits. */
    private fun reduced(image: Image, scale: Float, bits: Int): Image {
      if (scale == 1f && bits == 8) return image
      val width = max(1, (image.width * scale).roundToInt())
      val height = max(1, (image.height * scale).roundToInt())
      val bitmap = Bitmap().apply { allocN32Pixels(width, height) }
      Canvas(bitmap)
        .drawImageRect(
          image,
          Rect.makeWH(image.width.toFloat(), image.height.toFloat()),
          Rect.makeWH(width.toFloat(), height.toFloat()),
          SamplingMode.CATMULL_ROM,
          null,
          true,
        )
      if (bits < 8) {
        val keep = (0xFF shl (8 - bits)) and 0xFF
        val pixels = requireNotNull(bitmap.readPixels())
        // N32 is four bytes a pixel; alpha stays exact.
        for (i in pixels.indices) {
          if (i % 4 != 3) pixels[i] = (pixels[i].toInt() and keep).toByte()
        }
        bitmap.installPixels(pixels)
      }
      return Image.makeFromBitmap(bitmap)
    }

    private fun pngBytes(image: Image): Int =
      requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).size

    /** Whether [key]'s theme is a dark one: `baked:<palette>:dark` or `style:<id>:dark`. */
    fun isDark(key: DesignKey): Boolean = key.theme.split(':').getOrNull(2) == "dark"

    /** A solid fill of [color], for a scene's canvas. */
    private fun scenePaint(color: RemoteColor) = RemotePaint {
      isAntiAlias = true
      style = RemotePaintingStyle.Fill
    }
      .apply { this.color = color }

    /** The named bitmap an asset is baked in as: `asset_<key>`, dots and dashes as underscores. */
    fun assetName(key: String): String = "asset_" + key.replace(Regex("[^A-Za-z0-9_]"), "_")

    private fun JsonObject.string(name: String): String? =
      (this[name] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.properties(): Map<String, JsonElement> =
      this["properties"]?.jsonObject.orEmpty()

    private fun literal(value: JsonElement?): JsonPrimitive? =
      (value as? JsonObject)?.get("value") as? JsonPrimitive

    private fun alignment(properties: Map<String, JsonElement>): RemoteAlignment =
      when (literal(properties["contentAlignment"])?.contentOrNull) {
        "topCenter" -> RemoteAlignment.TopCenter
        "topEnd" -> RemoteAlignment.TopEnd
        "centerStart" -> RemoteAlignment.CenterStart
        "center" -> RemoteAlignment.Center
        "centerEnd" -> RemoteAlignment.CenterEnd
        "bottomStart" -> RemoteAlignment.BottomStart
        "bottomCenter" -> RemoteAlignment.BottomCenter
        "bottomEnd" -> RemoteAlignment.BottomEnd
        else -> RemoteAlignment.TopStart
      }

    private fun verticalArrangement(properties: Map<String, JsonElement>) =
      when (literal(properties["verticalArrangement"])?.contentOrNull) {
        "center" -> RemoteArrangement.Center
        "bottom" -> RemoteArrangement.Bottom
        "spaceBetween" -> RemoteArrangement.SpaceBetween
        "spaceAround" -> RemoteArrangement.SpaceAround
        "spaceEvenly" -> RemoteArrangement.SpaceEvenly
        else ->
          literal(properties["verticalSpacingDp"])?.floatOrNull?.let {
            RemoteArrangement.spacedBy(it.rdp)
          } ?: RemoteArrangement.Top
      }

    private fun horizontalArrangement(properties: Map<String, JsonElement>) =
      when (literal(properties["horizontalArrangement"])?.contentOrNull) {
        "center" -> RemoteArrangement.Center
        "end" -> RemoteArrangement.End
        "spaceBetween" -> RemoteArrangement.SpaceBetween
        "spaceAround" -> RemoteArrangement.SpaceAround
        "spaceEvenly" -> RemoteArrangement.SpaceEvenly
        else ->
          literal(properties["horizontalSpacingDp"])?.floatOrNull?.let {
            RemoteArrangement.spacedBy(it.rdp)
          } ?: RemoteArrangement.Start
      }

    private fun horizontalAlignment(properties: Map<String, JsonElement>) =
      when (literal(properties["horizontalAlignment"])?.contentOrNull) {
        "center" -> RemoteAlignment.CenterHorizontally
        "end" -> RemoteAlignment.End
        else -> RemoteAlignment.Start
      }

    private fun verticalAlignment(properties: Map<String, JsonElement>) =
      when (literal(properties["verticalAlignment"])?.contentOrNull) {
        "center" -> RemoteAlignment.CenterVertically
        "bottom" -> RemoteAlignment.Bottom
        else -> RemoteAlignment.Top
      }

    private fun contentScale(name: String?): RemoteContentScale =
      when (name) {
        "crop" -> RemoteContentScale.Crop
        "fillBounds" -> RemoteContentScale.FillBounds
        "inside" -> RemoteContentScale.Inside
        else -> RemoteContentScale.Fit
      }

    /** `#RRGGBB` or `#AARRGGBB`. */
    private fun hexColor(hex: String): RemoteColor? {
      val digits = hex.removePrefix("#")
      val value = digits.toLongOrNull(16) ?: return null
      val argb = if (digits.length <= 6) value or 0xFF000000 else value
      return Color(argb.toInt()).rc
    }
  }
}
