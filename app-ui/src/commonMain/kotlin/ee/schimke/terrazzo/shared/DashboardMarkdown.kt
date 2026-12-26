package ee.schimke.terrazzo.shared

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import ee.schimke.ha.model.*
import ee.schimke.ha.rc.components.Markdown
import ee.schimke.ha.rc.components.MarkdownBlock
import ee.schimke.ha.rc.components.MarkdownInline
import ee.schimke.ha.rc.components.MarkdownStyle
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Render the shared Jinja subset locally; unsupported sources never appear as raw source code. */
@Composable
internal fun DashboardMarkdown(card: CardConfig, snapshot: HaSnapshot) {
  fun text(key: String) = (card.raw[key] as? JsonPrimitive)?.contentOrNull.orEmpty()
  val rendered = JinjaTemplate.render(text("content"), snapshot)
  Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
    if (text("title").isNotBlank())
      Text(text("title"), style = MaterialTheme.typography.headlineSmall)
    if (rendered == null)
      Text(
        "This template needs Home Assistant’s renderer.",
        style = MaterialTheme.typography.bodyMedium,
      )
    else remember(rendered) { Markdown.parse(rendered) }.forEach { MarkdownBlockText(it) }
  }
}

@Composable
private fun MarkdownBlockText(block: MarkdownBlock) {
  val typography = MaterialTheme.typography
  when (block.kind) {
    MarkdownBlock.Kind.Divider -> HorizontalDivider()
    MarkdownBlock.Kind.Heading ->
      MarkdownText(
        block,
        when (block.level) {
          1 -> typography.headlineSmall
          2 -> typography.titleLarge
          else -> typography.titleMedium
        },
      )
    MarkdownBlock.Kind.Paragraph -> MarkdownText(block, typography.bodyMedium)
    MarkdownBlock.Kind.Bullet ->
      Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("•", style = typography.bodyMedium)
        MarkdownText(block, typography.bodyMedium)
      }
  }
}

@Composable
private fun MarkdownText(block: MarkdownBlock, style: TextStyle) {
  val icons =
    block.inlines.filterIsInstance<MarkdownInline.Icon>().associate { icon ->
      icon.name to
        InlineTextContent(Placeholder(1.2.em, 1.2.em, PlaceholderVerticalAlign.TextCenter)) {
          HaIconMap.mdi(icon.name)?.let { Icon(it, null, Modifier.fillMaxSize()) }
        }
    }
  Text(markdownText(block), style = style, inlineContent = icons)
}

/**
 * A block of Markdown as text: its emphasis, a link when the URL is absolute HTTP(S) (text
 * otherwise, since a Home Assistant path can't open from here), an image's alt text (badges and
 * pictures aren't fetched) and an icon in its place. Never the raw source.
 */
internal fun markdownText(block: MarkdownBlock): AnnotatedString = buildAnnotatedString {
  block.inlines.forEach { inline ->
    when (inline) {
      is MarkdownInline.Text -> withStyle(inline.style.span()) { append(inline.text) }
      is MarkdownInline.Link ->
        webLink(inline.url) { withStyle(inline.style.span()) { append(inline.text) } }
      is MarkdownInline.Image -> webLink(inline.href) { append(inline.alt) }
      is MarkdownInline.Icon -> appendInlineContent(inline.name, " ")
    }
  }
}

private fun AnnotatedString.Builder.webLink(
  url: String?,
  content: AnnotatedString.Builder.() -> Unit,
) {
  if (url != null && (url.startsWith("https://") || url.startsWith("http://")))
    withLink(
      LinkAnnotation.Url(
        url,
        TextLinkStyles(SpanStyle(textDecoration = TextDecoration.Underline)),
      ),
    ) {
      content()
    }
  else content()
}

private fun MarkdownStyle.span() =
  SpanStyle(
    fontWeight = if (bold) FontWeight.Bold else null,
    fontStyle = if (italic) FontStyle.Italic else null,
    fontFamily = if (code) FontFamily.Monospace else null,
  )
