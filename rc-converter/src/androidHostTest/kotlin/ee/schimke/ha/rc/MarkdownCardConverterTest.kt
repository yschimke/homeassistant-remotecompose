package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.MarkdownCardConverter
import ee.schimke.ha.rc.cards.haExprToken
import ee.schimke.ha.rc.components.Markdown
import ee.schimke.ha.rc.components.MarkdownInline
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

val MarkdownCardConverterTest by testSuite {
  test("markdown without templates is unchanged") {
    val content = "## Notes\nNo templates here."

    val template = MarkdownCardConverter.MarkdownTemplateBindings.from(content, snapshot)

    assertEquals(content, template.rendered)
  }

  test("markdown template binding supports single line expressions") {
    val template =
      MarkdownCardConverter.MarkdownTemplateBindings.from(
        "Temperature: {{ states('sensor.living_room_temperature') }}",
        snapshot,
      )

    assertEquals("Temperature: ${haExprToken(0)}", template.rendered)
  }

  test("markdown template binding supports multiline expressions") {
    val template =
      MarkdownCardConverter.MarkdownTemplateBindings.from(
        """
        Temperature:
        {{
          states('sensor.living_room_temperature')
        }}
        """
          .trimIndent(),
        snapshot,
      )

    assertEquals("Temperature:\n${haExprToken(0)}", template.rendered)
  }

  test("markdown template binding supports multiple expressions") {
    val template =
      MarkdownCardConverter.MarkdownTemplateBindings.from(
        "Temp {{ states('sensor.living_room_temperature') }} / Humidity {{ states('sensor.office_humidity') }}",
        snapshot,
      )

    assertEquals("Temp ${haExprToken(0)} / Humidity ${haExprToken(1)}", template.rendered)
  }

  test("unsupported template expressions remain literal") {
    val content = "Value: {{ state_attr('sensor.office_humidity', 'friendly_name') }}"

    val template = MarkdownCardConverter.MarkdownTemplateBindings.from(content, snapshot)

    assertEquals(content, template.rendered)
  }

  test("malformed template expressions remain literal") {
    val content = "Temperature {{ states('sensor.living_room_temperature') "

    val template = MarkdownCardConverter.MarkdownTemplateBindings.from(content, snapshot)

    assertEquals(content, template.rendered)
  }

  test("inline template token next to link stays bound") {
    // A line mixing a simple {{ states('x') }} binding with a link takes
    // the rich flow-row path (hasInlineMarkup). The tokenised text run
    // must survive markdown parsing and resolve to a live binding rather
    // than rendering the literal token. This mirrors
    // MarkdownCardConverter.bind, which calls template.bind per inline run.
    val content = "{{ states('sensor.living_room_temperature') }} [history](/lovelace/history)"
    val template = MarkdownCardConverter.MarkdownTemplateBindings.from(content, snapshot)
    assertEquals("${haExprToken(0)} [history](/lovelace/history)", template.rendered)

    val block = Markdown.parse(template.rendered).single()
    assertTrue(block.hasInlineMarkup)

    // The token survives parsing intact (a `__…__` token would be eaten
    // as bold emphasis and the binding lost).
    val textRun = block.inlines.filterIsInstance<MarkdownInline.Text>().single()
    assertTrue(textRun.text.contains(haExprToken(0)))
    // Non-null bound string ⇒ the run renders the live state, not the token.
    assertNotNull(template.bind(textRun.text))

    val link = block.inlines.filterIsInstance<MarkdownInline.Link>().single()
    assertEquals("history", link.text)
    assertEquals("/lovelace/history", link.url)
  }

  test("plain template token survives parsing and stays bound") {
    // Regression: the binding token must not be markdown-active. A
    // `__…__` token parsed as bold emphasis, stripping the delimiters
    // so the bind regex missed it and the card showed the literal text.
    val template =
      MarkdownCardConverter.MarkdownTemplateBindings.from(
        "Temperature: {{ states('sensor.living_room_temperature') }}",
        snapshot,
      )
    val block = Markdown.parse(template.rendered).single()
    assertTrue(block.text.contains(haExprToken(0)), "token was altered by parsing: ${block.text}")
    assertNotNull(template.bind(block.text))
  }

  test("templates can be embedded in markdown formatting") {
    val template =
      MarkdownCardConverter.MarkdownTemplateBindings.from(
        "- **Temp**: {{ states('sensor.living_room_temperature') }} °C",
        snapshot,
      )

    assertEquals("- **Temp**: ${haExprToken(0)} °C", template.rendered)
  }

  test("whole block emphasis is part of the design key") {
    val converter = MarkdownCardConverter()
    val properties =
      assertNotNull(
        converter.designProperties(
          markdown("## **Title**\n\n_Tagline_\n\n- ***both***\n- `code`\n\nplain"),
          snapshot,
        ),
      )
    // Italic draws upright, so it is not part of the key: `_Tagline_` keys as plain `P`.
    assertEquals("H2b,P,Bb,Bc,P", properties["blocks"])
    // The synthetic template source parses back to the same keyed structure.
    assertNotNull(converter.designTemplate(properties))
  }

  test("mixed emphasis keeps the converter") {
    assertNull(MarkdownCardConverter().designProperties(markdown("some **bold** words"), snapshot))
  }
}

private val snapshot =
  HaSnapshot(
    states =
      mapOf(
        "sensor.living_room_temperature" to EntityState("sensor.living_room_temperature", "21.5"),
        "sensor.office_humidity" to EntityState("sensor.office_humidity", "44"),
      ),
  )

private fun markdown(content: String) =
  CardConfig(
    type = "markdown",
    raw =
      buildJsonObject {
        put("type", "markdown")
        put("content", content)
      },
  )
