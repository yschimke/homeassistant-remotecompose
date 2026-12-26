package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.composeai.rcplayer.protocol.RcDocument
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcHeader
import ee.schimke.composeai.rcplayer.protocol.RcNamedVariable
import ee.schimke.composeai.rcplayer.protocol.RcVersion
import kotlin.test.assertEquals

val SharedDesignDependenciesTest by testSuite {
  robolectricTestSuite<SharedDesignDependenciesTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class SharedDesignDependenciesTestContent :
  RobolectricTestSuiteContent({
    test("selected documents determine only their known sources and attributes") {
      val first =
        template("HA:sun.sun.elevation", "USER:cover.s0.is_on", "HA:lock.front_door.state")
      val second = template("HA:sun.sun.next_rising.minute_of_day")
      assertEquals(mapOf("sun.sun" to setOf("elevation")), sharedDesignDependencies(listOf(first)))
      assertEquals(
        mapOf("sun.sun" to setOf("elevation", "next_rising")),
        sharedDesignDependencies(listOf(first, second)),
      )
      assertEquals(emptyMap(), sharedDesignDependencies(listOf(template("USER:light.s0.state"))))
    }
  })

private fun template(vararg names: String): ByteArray =
  RcDocumentCodec.encode(
    RcDocument(
      RcHeader(RcVersion(1, 0, 0)),
      names.mapIndexed { index, name ->
        RcNamedVariable(100 + index, RcNamedVariable.FLOAT_TYPE, name)
      },
    ),
  )
