package ee.schimke.ha.rc.design

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals

val CardDesignTest by testSuite {
  test("a root that is not a node is rejected") {
    assertEquals(
      listOf("root missing is not a node"),
      design(
          """["missing"]""",
          """{"tile":{"componentId":"ha-cards/tile-full"}}""",
        )
        .validate(),
    )
  }
}

private fun design(roots: String, nodes: String) =
  CardDesign.parse(
    """{"id":"t","catalogPin":{"systemId":"ha-cards"},"roots":$roots,"nodes":$nodes}""",
    CardDesigns.components,
  )
