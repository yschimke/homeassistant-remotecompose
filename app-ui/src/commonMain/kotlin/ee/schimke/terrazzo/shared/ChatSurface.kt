package ee.schimke.terrazzo.shared

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.Help
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CalendarToday
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Event
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreHoriz
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Photo
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.StarHalf
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.a2ui.A2uiComponent
import ee.schimke.ha.client.a2ui.A2uiEvent
import ee.schimke.ha.client.a2ui.A2uiSurface
import io.ktor.client.HttpClient
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.Url
import io.ktor.http.isSuccess
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CancellationException
import kotlinx.io.readByteArray
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jetbrains.compose.resources.decodeToImageBitmap

/**
 * Draws one Home Assistant card in a chat: the host's own card renderer, given the Lovelace [card]
 * config and the entities it shows ([slots]). The host draws it as a dashboard draws that card (its
 * design, live states) and runs its taps as the signed-in person, behind its own checks.
 */
typealias ChatCardRenderer =
  @Composable (card: JsonObject, slots: List<String>, modifier: Modifier) -> Unit

/** Nesting deeper than this is the agent's mistake (or a cycle): it stops drawing. */
private const val MAX_DEPTH = 12

/** An image the agent names is fetched only when it is no bigger than this. */
private const val MAX_IMAGE_BYTES = 2 * 1024 * 1024

/**
 * An A2UI [surface] the agent sent under its reply, drawn from A2UI's basic catalog (v0.9: text,
 * images, icons, media links, rows, columns, lists, cards, tabs, modals, dividers, buttons and the
 * inputs) and Terrazzo's `HaCard`, drawn by [haCard]. A component this app doesn't know is skipped.
 *
 * Inputs write their `value` path in the surface's own data model, here on the device, as A2UI's
 * two-way binding does; nothing reaches the agent until a `Button` sends its event to [onEvent],
 * with its context read from what the inputs hold then. A button whose `checks` fail is disabled.
 * Nothing here calls a service: devices are `HaCard`s, whose taps [haCard]'s host checks.
 */
@Composable
fun ChatSurface(
  surface: A2uiSurface,
  haCard: ChatCardRenderer,
  onEvent: (A2uiEvent) -> Unit,
  modifier: Modifier = Modifier,
  onModelChange: ((A2uiSurface) -> Unit)? = null,
) {
  // With no [onModelChange] the data model the inputs write is kept here, with the surface: the
  // agent's next message for it (a new surface) starts over. With one, the caller keeps it and
  // passes it back as [surface].
  var local by remember(surface) { mutableStateOf(surface) }
  val model = if (onModelChange == null) local else surface
  val root = model.root ?: return
  val scope =
    SurfaceScope(
      model,
      { path, value ->
        val next = model.withValue(path, value)
        if (onModelChange == null) local = next else onModelChange(next)
      },
      haCard,
      onEvent,
    )
  Column(modifier.fillMaxWidth()) { scope.Component(root, "", 0) }
}

/** A surface the agent [sent], and its [model] as the person has filled it in since. */
data class ChatSurfaceInput(val sent: A2uiSurface, val model: A2uiSurface)

private class SurfaceScope(
  val surface: A2uiSurface,
  val write: (String, JsonElement) -> Unit,
  val haCard: ChatCardRenderer,
  val onEvent: (A2uiEvent) -> Unit,
)

@Composable
private fun SurfaceScope.Component(
  component: A2uiComponent,
  scope: String,
  depth: Int,
  modifier: Modifier = Modifier,
) {
  if (depth > MAX_DEPTH) return
  val p = component.properties
  val described =
    accessibility(p, scope)?.let { label -> modifier.semantics { contentDescription = label } }
      ?: modifier
  when (component.type) {
    "Column" ->
      Column(
        described.fillMaxWidth(),
        verticalArrangement = verticalArrangement(text(p["justify"])),
        horizontalAlignment = horizontalAlignment(text(p["align"])),
      ) {
        Children(component, scope, depth) { Modifier.weight(it) }
      }
    "Row" ->
      Row(
        described.fillMaxWidth(),
        horizontalArrangement = horizontalArrangement(text(p["justify"])),
        verticalAlignment = verticalAlignment(text(p["align"])),
      ) {
        Children(component, scope, depth) { Modifier.weight(it) }
      }
    "List" ->
      if (text(p["direction"]) == "horizontal")
        Row(
          described.horizontalScroll(rememberScrollState()),
          horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          surface.childItems(component, scope).forEach { (child, s) ->
            Component(child, s, depth + 1)
          }
        }
      else
        Column(described.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          val style = text(p["listStyle"])
          surface.childItems(component, scope).forEachIndexed { index, (child, s) ->
            Row(verticalAlignment = Alignment.Top) {
              when (style) {
                "ordered" -> Text("${index + 1}.", Modifier.width(24.dp))
                "unordered" -> Text("•", Modifier.width(16.dp))
              }
              Box(Modifier.weight(1f)) { Component(child, s, depth + 1) }
            }
          }
        }
    "Card" ->
      OutlinedCard(described.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
          surface.childItems(component, scope).forEach { (child, s) ->
            Component(child, s, depth + 1)
          }
        }
      }
    "Tabs" -> Tabs(p, scope, depth, described)
    "Modal" -> Modal(p, scope, depth, described)
    "Text" -> {
      val text = text(p["text"], scope) ?: return
      Text(text, described, style = textStyle(text(p["variant"])))
    }
    "Image" -> ChatImage(p, scope, described)
    "Icon" ->
      iconOf(p["name"], scope)?.let { Icon(it, contentDescription = null, modifier = described) }
    "Video",
    "AudioPlayer" -> MediaLink(component.type, p, scope, described)
    "Divider" ->
      if (text(p["axis"]) == "vertical") VerticalDivider(described.heightIn(min = 24.dp))
      else HorizontalDivider(described)
    "Button" -> ChatButton(component, scope, depth, described)
    "CheckBox" -> {
      val path = surface.pathOf(p["value"], scope)
      val checked = surface.bool(p["value"], scope) ?: false
      Row(
        described.toggleable(checked, enabled = path != null, role = Role.Checkbox) {
          path?.let { target -> write(target, JsonPrimitive(it)) }
        },
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Checkbox(checked, onCheckedChange = null)
        Text(text(p["label"], scope).orEmpty(), Modifier.padding(start = 8.dp))
      }
      Problem(component, scope)
    }
    "TextField" -> ChatTextField(component, scope, described, dateTime = false)
    "DateTimeInput" -> ChatTextField(component, scope, described, dateTime = true)
    "ChoicePicker" -> ChoicePicker(component, scope, described)
    "Slider" -> {
      val path = surface.pathOf(p["value"], scope)
      val min = surface.number(p["min"], scope) ?: 0.0
      val max = surface.number(p["max"], scope) ?: return
      if (max <= min) return
      val value = (surface.number(p["value"], scope) ?: min).coerceIn(min, max)
      val steps = (surface.number(p["steps"], scope)?.toInt() ?: 0).coerceIn(0, 100)
      Column(described.fillMaxWidth()) {
        text(p["label"], scope)?.let {
          Text("$it: ${formatNumber(value)}", style = MaterialTheme.typography.labelLarge)
        }
        Slider(
          value = value.toFloat(),
          onValueChange = { v -> path?.let { write(it, JsonPrimitive(v.toDouble())) } },
          valueRange = min.toFloat()..max.toFloat(),
          steps = if (steps > 1) steps - 1 else 0,
          enabled = path != null,
        )
      }
    }
    "HaCard" -> {
      val card = p["card"] as? JsonObject ?: return
      val slots =
        (p["slots"] as? JsonArray)
          ?.mapNotNull { (it as? JsonPrimitive)?.takeIf { s -> s.isString }?.content }
          .orEmpty()
      haCard(card, slots, described.fillMaxWidth())
    }
    else -> Unit
  }
}

/**
 * A row's or column's children, each in its scope; a child's `weight` shares the row or column out,
 * through [weighted] (`Modifier.weight` in the caller's [RowScope] or [ColumnScope]).
 */
@Composable
private fun SurfaceScope.Children(
  component: A2uiComponent,
  scope: String,
  depth: Int,
  weighted: (Float) -> Modifier,
) {
  surface.childItems(component, scope).forEach { (child, s) ->
    val weight = surface.number(child.properties["weight"], s)?.toFloat()?.takeIf { it > 0f }
    Component(child, s, depth + 1, weight?.let(weighted) ?: Modifier)
  }
}

@Composable
private fun SurfaceScope.Tabs(p: JsonObject, scope: String, depth: Int, modifier: Modifier) {
  val tabs = (p["tabs"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
  if (tabs.isEmpty()) return
  var selected by rememberSaveable { mutableIntStateOf(0) }
  val index = selected.coerceIn(0, tabs.lastIndex)
  Column(modifier.fillMaxWidth()) {
    PrimaryTabRow(selectedTabIndex = index) {
      tabs.forEachIndexed { i, tab ->
        Tab(
          selected = i == index,
          onClick = { selected = i },
          text = { Text(text(tab["title"], scope).orEmpty()) },
        )
      }
    }
    childOf(tabs[index]["child"])?.let {
      Box(Modifier.padding(top = 8.dp)) { Component(it, scope, depth + 1) }
    }
  }
}

@Composable
private fun SurfaceScope.Modal(p: JsonObject, scope: String, depth: Int, modifier: Modifier) {
  val trigger = childOf(p["trigger"]) ?: return
  val content = childOf(p["content"]) ?: return
  var open by rememberSaveable { mutableStateOf(false) }
  // A Button trigger opens the dialog itself: its own action would otherwise take the tap.
  if (trigger.type == "Button") ChatButton(trigger, scope, depth + 1, modifier) { open = true }
  else
    Box(modifier.clickable(role = Role.Button) { open = true }) {
      Component(trigger, scope, depth + 1)
    }
  if (open)
    AlertDialog(
      onDismissRequest = { open = false },
      confirmButton = { TextButton(onClick = { open = false }) { Text("Close") } },
      text = { Component(content, scope, depth + 1) },
    )
}

@Composable
private fun SurfaceScope.ChatButton(
  component: A2uiComponent,
  scope: String,
  depth: Int,
  modifier: Modifier,
  onOpen: (() -> Unit)? = null,
) {
  val p = component.properties
  val uriHandler = LocalUriHandler.current
  val child = childOf(p["child"])
  // The words the person sends by tapping it: the button's own text.
  val label =
    text(p["label"], scope)
      ?: child?.let { surface.text(it.properties["text"], scope) }
      ?: surface.eventOf(component, scope)?.name
  val problem = surface.check(component, scope)
  val openUrl = openUrlOf(p["action"], scope)
  val onClick: () -> Unit = {
    val event = surface.eventOf(component, scope)
    when {
      onOpen != null -> onOpen()
      event != null -> onEvent(event.copy(label = label))
      openUrl != null -> runCatching { uriHandler.openUri(openUrl) }
    }
  }
  val enabled =
    onOpen != null ||
      problem == null && (surface.eventOf(component, scope) != null || openUrl != null)
  val content: @Composable RowScope.() -> Unit = {
    if (child != null) Component(child, scope, depth + 1) else Text(label.orEmpty())
  }
  when (text(p["variant"])) {
    "primary" -> Button(onClick, modifier, enabled = enabled, content = content)
    "borderless" -> TextButton(onClick, modifier, enabled = enabled, content = content)
    else -> FilledTonalButton(onClick, modifier, enabled = enabled, content = content)
  }
}

@Composable
private fun SurfaceScope.ChatTextField(
  component: A2uiComponent,
  scope: String,
  modifier: Modifier,
  dateTime: Boolean,
) {
  val p = component.properties
  val path = surface.pathOf(p["value"], scope)
  val value = surface.text(p["value"], scope).orEmpty()
  val variant = text(p["variant"])
  val pattern = text(p["validationRegexp"])?.let { runCatching { Regex(it) }.getOrNull() }
  val problem =
    surface.check(component, scope)
      ?: if (pattern != null && value.isNotEmpty() && !pattern.matches(value)) "Check the format"
      else null
  val hint =
    if (dateTime)
      when {
        surface.bool(p["enableDate"]) == true && surface.bool(p["enableTime"]) == true ->
          "YYYY-MM-DDTHH:MM"
        surface.bool(p["enableTime"]) == true -> "HH:MM"
        else -> "YYYY-MM-DD"
      }
    else text(p["placeholder"], scope)
  OutlinedTextField(
    value = value,
    onValueChange = { typed -> path?.let { write(it, JsonPrimitive(typed)) } },
    modifier = modifier.fillMaxWidth(),
    enabled = path != null,
    label = text(p["label"], scope)?.let { { Text(it) } },
    placeholder = hint?.let { { Text(it) } },
    supportingText = problem?.let { { Text(it) } },
    isError = problem != null,
    singleLine = variant != "longText",
    minLines = if (variant == "longText") 3 else 1,
    visualTransformation =
      if (variant == "obscured") PasswordVisualTransformation() else VisualTransformation.None,
    keyboardOptions =
      KeyboardOptions(
        keyboardType =
          when {
            variant == "number" -> KeyboardType.Number
            variant == "obscured" -> KeyboardType.Password
            else -> KeyboardType.Text
          },
      ),
  )
}

@Composable
private fun SurfaceScope.ChoicePicker(component: A2uiComponent, scope: String, modifier: Modifier) {
  val p = component.properties
  val path = surface.pathOf(p["value"], scope)
  val picked = surface.strings(p["value"], scope)
  val multiple = text(p["variant"]) == "multipleSelection"
  val options =
    (p["options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull { option ->
      val value = (option["value"] as? JsonPrimitive)?.content ?: return@mapNotNull null
      value to (text(option["label"], scope) ?: value)
    }
  fun pick(value: String) {
    val next =
      when {
        !multiple -> listOf(value)
        value in picked -> picked - value
        else -> picked + value
      }
    path?.let { write(it, JsonArray(next.map(::JsonPrimitive))) }
  }
  Column(modifier.fillMaxWidth()) {
    text(p["label"], scope)?.let { Text(it, style = MaterialTheme.typography.labelLarge) }
    if (text(p["displayStyle"]) == "chips")
      FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
          FilterChip(
            selected = value in picked,
            onClick = { pick(value) },
            label = { Text(label) },
            enabled = path != null,
          )
        }
      }
    else
      options.forEach { (value, label) ->
        val selected = value in picked
        Row(
          Modifier.fillMaxWidth()
            .then(
              if (multiple)
                Modifier.toggleable(selected, enabled = path != null, role = Role.Checkbox) {
                  pick(value)
                }
              else
                Modifier.selectable(selected, enabled = path != null, role = Role.RadioButton) {
                  pick(value)
                },
            )
            .padding(vertical = 4.dp),
          verticalAlignment = Alignment.CenterVertically,
        ) {
          if (multiple) Checkbox(selected, onCheckedChange = null)
          else RadioButton(selected, onClick = null)
          Text(label, Modifier.padding(start = 8.dp))
        }
      }
    Problem(component, scope)
  }
}

/** A failing check's message under an input. */
@Composable
private fun SurfaceScope.Problem(component: A2uiComponent, scope: String) {
  surface.check(component, scope)?.let {
    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
  }
}

/**
 * A video or a recording, as a link the person opens in their player: the chat plays nothing
 * itself. Only HTTPS.
 */
@Composable
private fun SurfaceScope.MediaLink(type: String, p: JsonObject, scope: String, modifier: Modifier) {
  val url = text(p["url"], scope)?.takeIf { it.startsWith("https://") } ?: return
  val uriHandler = LocalUriHandler.current
  val label =
    text(p["description"], scope) ?: if (type == "Video") "Play video" else "Play recording"
  TextButton(onClick = { runCatching { uriHandler.openUri(url) } }, modifier) {
    Icon(Icons.Filled.PlayArrow, contentDescription = null)
    Text(label, Modifier.padding(start = 8.dp))
  }
}

/**
 * An image the agent names: fetched over HTTPS only, with no credentials, no redirects and at most
 * [MAX_IMAGE_BYTES]. Home Assistant's own pictures are cards ([ChatCardRenderer]), not this.
 */
@Composable
private fun SurfaceScope.ChatImage(p: JsonObject, scope: String, modifier: Modifier) {
  val url = text(p["url"], scope)?.takeIf { it.startsWith("https://") } ?: return
  var bitmap by remember(url) { mutableStateOf<ImageBitmap?>(null) }
  LaunchedEffect(url) { bitmap = loadImage(url) }
  val image = bitmap ?: return
  val variant = text(p["variant"])
  val size: Dp? =
    when (variant) {
      "icon" -> 24.dp
      "avatar" -> 40.dp
      "smallFeature" -> 96.dp
      else -> null
    }
  val sized =
    when {
      size != null ->
        modifier.size(size).then(if (variant == "avatar") Modifier.clip(CircleShape) else Modifier)
      variant == "largeFeature" || variant == "header" ->
        modifier.fillMaxWidth().heightIn(max = 240.dp)
      else -> modifier.fillMaxWidth().heightIn(max = 160.dp)
    }
  Image(
    image,
    contentDescription = text(p["description"], scope),
    modifier = sized,
    contentScale =
      when (text(p["fit"])) {
        "contain" -> ContentScale.Fit
        "cover" -> ContentScale.Crop
        "none" -> ContentScale.None
        "scaleDown" -> ContentScale.Inside
        else -> ContentScale.FillBounds
      },
  )
}

private suspend fun loadImage(url: String): ImageBitmap? =
  try {
    require(Url(url).let { it.user == null && it.password == null })
    val http = HttpClient { followRedirects = false }
    try {
      http.prepareGet(url).execute { response ->
        val length = response.headers["Content-Length"]?.toLongOrNull()
        if (!response.status.isSuccess() || (length != null && length > MAX_IMAGE_BYTES)) null
        else {
          // Read at most one byte past the limit as it arrives, so a body with no length (chunked)
          // is dropped once it is too big, not held whole first.
          val bytes = response.bodyAsChannel().readRemaining(MAX_IMAGE_BYTES + 1L).readByteArray()
          bytes.takeIf { it.size <= MAX_IMAGE_BYTES }?.decodeToImageBitmap()
        }
      }
    } finally {
      http.close()
    }
  } catch (e: CancellationException) {
    throw e
  } catch (_: Exception) {
    null
  }

/** The child a property names by id (`"child": "c1"`), or v1.0's `{"id"}` form. */
private fun SurfaceScope.childOf(value: JsonElement?): A2uiComponent? {
  val id =
    (value as? JsonPrimitive)?.takeIf { it.isString }?.content
      ?: ((value as? JsonObject)?.get("id") as? JsonPrimitive)?.content
  return id?.let { surface.components[it] }
}

private fun SurfaceScope.text(value: JsonElement?, scope: String = ""): String? =
  surface.text(value, scope)

/** What a screen reader says for a component: its `accessibility.label`, as A2UI gives it. */
private fun SurfaceScope.accessibility(p: JsonObject, scope: String): String? =
  text((p["accessibility"] as? JsonObject)?.get("label"), scope)

/** An `openUrl` function call's URL, for a button with no event: HTTPS only. */
private fun SurfaceScope.openUrlOf(action: JsonElement?, scope: String): String? {
  val call = (action as? JsonObject)?.get("functionCall") as? JsonObject ?: return null
  val name = ((call["call"] ?: call["@call"]) as? JsonPrimitive)?.content
  if (name != "openUrl") return null
  return text((call["args"] as? JsonObject)?.get("url"), scope)?.takeIf {
    it.startsWith("https://")
  }
}

@Composable
private fun textStyle(variant: String?): TextStyle {
  val type = MaterialTheme.typography
  return when (variant) {
    "h1" -> type.headlineMedium
    "h2" -> type.headlineSmall
    "h3" -> type.titleLarge
    "h4" -> type.titleMedium
    "h5" -> type.titleSmall
    "caption" -> type.labelMedium
    else -> type.bodyMedium
  }
}

private fun verticalArrangement(justify: String?): Arrangement.Vertical =
  when (justify) {
    "center" -> Arrangement.spacedBy(8.dp, Alignment.CenterVertically)
    "end" -> Arrangement.spacedBy(8.dp, Alignment.Bottom)
    "spaceBetween" -> Arrangement.SpaceBetween
    "spaceAround" -> Arrangement.SpaceAround
    "spaceEvenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(8.dp)
  }

private fun horizontalArrangement(justify: String?): Arrangement.Horizontal =
  when (justify) {
    "center" -> Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally)
    "end" -> Arrangement.spacedBy(8.dp, Alignment.End)
    "spaceBetween" -> Arrangement.SpaceBetween
    "spaceAround" -> Arrangement.SpaceAround
    "spaceEvenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(8.dp)
  }

private fun horizontalAlignment(align: String?): Alignment.Horizontal =
  when (align) {
    "center" -> Alignment.CenterHorizontally
    "end" -> Alignment.End
    else -> Alignment.Start
  }

private fun verticalAlignment(align: String?): Alignment.Vertical =
  when (align) {
    "start" -> Alignment.Top
    "end" -> Alignment.Bottom
    else -> Alignment.CenterVertically
  }

private fun formatNumber(value: Double): String =
  if (value == kotlin.math.floor(value)) value.toLong().toString()
  else (kotlin.math.round(value * 10) / 10).toString()

/**
 * A basic-catalog icon by name, or one the agent draws as an SVG path (`{"svgPath"}`); null for a
 * name this app has no icon for, which is then left out.
 */
private fun SurfaceScope.iconOf(value: JsonElement?, scope: String): ImageVector? {
  ((value as? JsonObject)?.get("svgPath") as? JsonPrimitive)?.content?.let { path ->
    return runCatching {
      ImageVector.Builder("svg", 24.dp, 24.dp, 24f, 24f)
        .addPath(
          PathParser().parsePathString(path).toNodes(),
          fill = SolidColor(androidx.compose.ui.graphics.Color.Black),
        )
        .build()
    }
      .getOrNull()
  }
  return ICONS[text(value, scope)]
}

private val ICONS: Map<String, ImageVector> =
  mapOf(
    "accountCircle" to Icons.Filled.AccountCircle,
    "add" to Icons.Filled.Add,
    "arrowBack" to Icons.AutoMirrored.Filled.ArrowBack,
    "arrowForward" to Icons.AutoMirrored.Filled.ArrowForward,
    "attachFile" to Icons.Filled.AttachFile,
    "calendarToday" to Icons.Filled.CalendarToday,
    "call" to Icons.Filled.Call,
    "camera" to Icons.Filled.CameraAlt,
    "check" to Icons.Filled.Check,
    "close" to Icons.Filled.Close,
    "delete" to Icons.Filled.Delete,
    "download" to Icons.Filled.Download,
    "edit" to Icons.Filled.Edit,
    "error" to Icons.Filled.Error,
    "event" to Icons.Filled.Event,
    "favorite" to Icons.Filled.Favorite,
    "favoriteOff" to Icons.Filled.FavoriteBorder,
    "folder" to Icons.Filled.Folder,
    "help" to Icons.AutoMirrored.Filled.Help,
    "home" to Icons.Filled.Home,
    "info" to Icons.Filled.Info,
    "locationOn" to Icons.Filled.LocationOn,
    "lock" to Icons.Filled.Lock,
    "lockOpen" to Icons.Filled.LockOpen,
    "mail" to Icons.Filled.Mail,
    "menu" to Icons.Filled.Menu,
    "moreHoriz" to Icons.Filled.MoreHoriz,
    "moreVert" to Icons.Filled.MoreVert,
    "notifications" to Icons.Filled.Notifications,
    "notificationsOff" to Icons.Filled.NotificationsOff,
    "pause" to Icons.Filled.Pause,
    "payment" to Icons.Filled.Payment,
    "person" to Icons.Filled.Person,
    "phone" to Icons.Filled.Phone,
    "photo" to Icons.Filled.Photo,
    "play" to Icons.Filled.PlayArrow,
    "print" to Icons.Filled.Print,
    "refresh" to Icons.Filled.Refresh,
    "search" to Icons.Filled.Search,
    "send" to Icons.AutoMirrored.Filled.Send,
    "settings" to Icons.Filled.Settings,
    "share" to Icons.Filled.Share,
    "shoppingCart" to Icons.Filled.ShoppingCart,
    "skipNext" to Icons.Filled.SkipNext,
    "skipPrevious" to Icons.Filled.SkipPrevious,
    "star" to Icons.Filled.Star,
    "starHalf" to Icons.Filled.StarHalf,
    "starOff" to Icons.Filled.StarBorder,
    "stop" to Icons.Filled.Stop,
    "upload" to Icons.Filled.Upload,
    "visibility" to Icons.Filled.Visibility,
    "visibilityOff" to Icons.Filled.VisibilityOff,
    "volumeOff" to Icons.Filled.VolumeOff,
    "volumeUp" to Icons.Filled.VolumeUp,
    "warning" to Icons.Filled.Warning,
  )

/**
 * The card a host without a card renderer draws: what it shows, in words. Hosts that draw
 * dashboards pass their own [ChatCardRenderer] instead.
 */
@Composable
fun PlainChatCard(card: JsonObject, slots: List<String>, modifier: Modifier) {
  val type = (card["type"] as? JsonPrimitive)?.content ?: "card"
  Card(modifier.semantics { contentDescription = "$type card for ${slots.joinToString()}" }) {
    Text(
      slots.joinToString().ifEmpty { type },
      Modifier.padding(12.dp),
      style = MaterialTheme.typography.bodyMedium,
    )
  }
}
