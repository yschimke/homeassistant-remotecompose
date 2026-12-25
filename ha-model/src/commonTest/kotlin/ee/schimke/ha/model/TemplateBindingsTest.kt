package ee.schimke.ha.model

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

val TemplateBindingsTest by testSuite {
  test("needs template render flags statement blocks") {
    assertTrue(TemplateBindings.needsTemplateRender(scriptyTemplate))
    assertTrue(TemplateBindings.needsTemplateRender("{% if true %}x{% endif %}"))
    assertTrue(TemplateBindings.needsTemplateRender("{# a comment #}"))
  }

  test("needs template render flags non trivial expressions") {
    assertTrue(TemplateBindings.needsTemplateRender("{{ state_attr('x', 'y') }}"))
    assertTrue(TemplateBindings.needsTemplateRender("{{ states('x') | round(1) }}"))
    // Double-quoted states() isn't handled by the simple binding either.
    assertTrue(TemplateBindings.needsTemplateRender("""{{ states("x") }}"""))
  }

  test("needs template render leaves simple content to the live binding") {
    assertFalse(TemplateBindings.needsTemplateRender("## Notes\nplain text"))
    assertFalse(TemplateBindings.needsTemplateRender("Temp: {{ states('sensor.t') }}"))
    assertFalse(
      TemplateBindings.needsTemplateRender(
        "A {{ states('sensor.a') }} / B {{ states('sensor.b') }}",
      ),
    )
  }

  test("template key is stable and collapses whitespace equivalent sources") {
    val a = TemplateBindings.templateKey(scriptyTemplate)
    val b = TemplateBindings.templateKey("\n$scriptyTemplate\n  ")
    assertEquals(a, b)
    assertEquals(a, TemplateBindings.templateKey(scriptyTemplate))
  }

  test("template key differs for different templates") {
    assertTrue(
      TemplateBindings.templateKey("{% if a %}1{% endif %}") !=
        TemplateBindings.templateKey("{% if b %}2{% endif %}"),
    )
  }

  test("card templates extracts server render markdown only") {
    val card =
      json.decodeFromString(
        CardConfig.serializer(),
        """{"type":"markdown","content":"{% if states('x') == 'on' %}on{% endif %}"}""",
      )
    val refs = TemplateBindings.cardTemplates(card)
    assertEquals(1, refs.size)
    assertEquals(TemplateBindings.templateKey(refs[0].template), refs[0].key)

    val simple =
      json.decodeFromString(
        CardConfig.serializer(),
        """{"type":"markdown","content":"Temp {{ states('sensor.t') }}"}""",
      )
    assertTrue(TemplateBindings.cardTemplates(simple).isEmpty())
  }

  test("card templates recurses nested stacks and deduplicates") {
    val tpl = "{% if states('x') == 'on' %}on{% endif %}"
    val card =
      json.decodeFromString(
        CardConfig.serializer(),
        """
        {
          "type": "vertical-stack",
          "cards": [
            {"type": "markdown", "content": "$tpl"},
            {"type": "horizontal-stack", "cards": [
              {"type": "markdown", "content": "$tpl"},
              {"type": "markdown", "content": "{% set y = 1 %}{{ y }}"}
            ]}
          ]
        }
        """
          .trimIndent(),
      )
    val refs = TemplateBindings.cardTemplates(card)
    // Two distinct templates; the repeated one collapses to a single ref.
    assertEquals(2, refs.size)
  }

  test("dashboard templates walks views and sections") {
    val dashboard =
      json.decodeFromString(
        Dashboard.serializer(),
        """
        {
          "views": [
            {
              "cards": [
                {"type": "markdown", "content": "{% if states('a') %}1{% endif %}"}
              ],
              "sections": [
                {"cards": [
                  {"type": "markdown", "content": "{% if states('b') %}2{% endif %}"},
                  {"type": "markdown", "content": "no template here"}
                ]}
              ]
            }
          ]
        }
        """
          .trimIndent(),
      )
    val refs = TemplateBindings.dashboardTemplates(dashboard)
    assertEquals(2, refs.size)
  }
}

private val json = Json {
  ignoreUnknownKeys = true
  isLenient = true
}

// Trimmed-down version of the "Card Tracker — Am I close to home?"
// card from the bug report: statement blocks, filters and state_attr.
private val scriptyTemplate =
  """
  {% set e = 'binary_sensor.meshcore_contact' %}
  {% set lat = state_attr(e, 'latitude') %}
  {% if states(e) == 'on' %} 🟢 Online {% else %} 🔴 Stale {% endif %}
  {{ d | round0 | int }} km from home
  """
    .trimIndent()
