package ee.schimke.terrazzo.shared

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

/**
 * The little markdown a chat agent writes, as styled text: **bold** (or __bold__), `inline code`,
 * [links](https://…) and bare https links (tappable), and bulleted or numbered lists, one item a
 * line (a `-`, `*` or `+` bullet becomes "•"). Anything else is left as written, so a stray `*` or
 * an unclosed `**` reads as the agent typed it. No headings, tables or images: a chat bubble has no
 * room for them. [link] colours links; [code] is inline code's background.
 */
internal fun chatMarkdown(text: String, link: Color, code: Color): AnnotatedString =
  buildAnnotatedString {
    val lines = text.trim('\n').lines()
    lines.forEachIndexed { i, line ->
      val bullet = BULLET.matchEntire(line)
      val numbered = NUMBERED.matchEntire(line)
      when {
        bullet != null -> {
          append(bullet.groupValues[1].replace("\t", "  "))
          append("• ")
          inline(bullet.groupValues[2], link, code)
        }
        numbered != null -> {
          append(numbered.groupValues[1].replace("\t", "  "))
          append(numbered.groupValues[2])
          append(". ")
          inline(numbered.groupValues[3], link, code)
        }
        else -> inline(line, link, code)
      }
      if (i < lines.lastIndex) append('\n')
    }
  }

private val BULLET = Regex("""^(\s*)[-*+]\s+(.*)$""")
private val NUMBERED = Regex("""^(\s*)(\d{1,3})[.)]\s+(.*)$""")

/** One line's spans: code first (nothing inside it is markdown), then links, then bold. */
private fun AnnotatedString.Builder.inline(text: String, link: Color, code: Color) {
  var i = 0
  while (i < text.length) {
    val rest = text.substring(i)
    val ticked = CODE.matchAt(text, i)
    val linked = LINK.matchAt(text, i)
    val bare = BARE_URL.matchAt(text, i)
    val bold = BOLD.matchAt(text, i)
    when {
      ticked != null -> {
        withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = code)) {
          append(ticked.groupValues[1])
        }
        i += ticked.value.length
      }
      linked != null -> {
        withLink(linkAnnotation(linked.groupValues[2], link)) {
          inline(linked.groupValues[1], link, code)
        }
        i += linked.value.length
      }
      bare != null && (i == 0 || !text[i - 1].isLetterOrDigit()) -> {
        val url = bare.value.trimEnd('.', ',', ';', ':', '!', '?', ')')
        withLink(linkAnnotation(url, link)) { append(url) }
        i += url.length
      }
      bold != null -> {
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
          inline(bold.groupValues[1].ifEmpty { bold.groupValues[2] }, link, code)
        }
        i += bold.value.length
      }
      else -> {
        // Plain text up to the next character that could start a span.
        val next = rest.indexOfFirst {
          it == '`' || it == '[' || it == '*' || it == '_' || it == 'h'
        }
        val take = if (next <= 0) 1 else next
        append(rest.substring(0, take))
        i += take
      }
    }
  }
}

private fun linkAnnotation(url: String, color: Color) =
  LinkAnnotation.Url(
    url,
    TextLinkStyles(SpanStyle(color = color, textDecoration = TextDecoration.Underline)),
  )

private val CODE = Regex("""`([^`]+)`""")
/** Only web links are made tappable: a `javascript:` or `intent:` link stays text. */
private val LINK = Regex("""\[([^\]]+)]\((https?://[^\s)]+)\)""")
private val BARE_URL = Regex("""https?://[^\s<>()\[\]`]+""")
private val BOLD = Regex("""\*\*(?=\S)(.+?)(?<=\S)\*\*|__(?=\S)(.+?)(?<=\S)__""")
