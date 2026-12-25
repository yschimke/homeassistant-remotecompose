package ee.schimke.ha.client.design

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.design.DesignEntry
import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.design.DeviceMatch
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

/**
 * A design chosen by id draws a card whose shape its key accepts: a device pack published with
 * `state_icon=*` keeps drawing a garage door as it opens, closes and moves.
 */
val ChosenDesignWildcardTest by testSuite {
  for (icon in listOf("garage", "garage-open", "arrow-up-box", "arrow-down-box")) {
    test("find draws the chosen pack in every door state: $icon") {
      val byId =
        DesignsById(mapOf("pack:garage" to listOf(DesignedBlob(pack, garage, byteArrayOf(1)))))
      val found = assertNotNull(byId.find("pack:garage", key(icon), door), icon)
      assertEquals(pack, found.first)
    }
  }

  test("a persons design draws every door state whichever it was published in") {
    val closed = DesignedBlob(key("garage"), garage, byteArrayOf(1))
    val open = DesignedBlob(key("garage-open"), garage, byteArrayOf(2))
    val one = DesignsById(mapOf("user:door" to listOf(closed)))
    for (icon in listOf("garage", "garage-open", "arrow-up-box", "arrow-down-box")) {
      assertEquals(closed.key, assertNotNull(one.find("user:door", key(icon), door), icon).first)
    }
    // An entry for the state itself still comes first.
    val both = DesignsById(mapOf("user:door" to listOf(closed, open)))
    assertEquals(open.key, both.find("user:door", key("garage-open"), door)?.first)
    // Only the state's glyph may differ, and only a person's design: a library one draws it.
    val gate = key("garage").copy(shape = "device_class=gate;domain=cover;state_icon=arrow-up-box")
    assertNull(one.find("user:door", gate, door))
    val library = DesignsById(mapOf("library:tile" to listOf(closed)))
    assertNull(library.find("library:tile", key("garage-open"), door))
  }

  for (icon in listOf("garage", "garage-open", "arrow-up-box")) {
    test("the picker offers the pack in every door state: $icon") {
      val entry =
        DesignEntry(
          key = pack,
          sha256 = "0".repeat(64),
          bytes = 1,
          slots = 1,
          device = garage,
          designId = "pack:garage",
          title = "Garage door · Wall console",
        )
      assertEquals(
        listOf("pack:garage"),
        designOptions(listOf(entry), key(icon), door).map { it.designId },
      )
    }
  }
}

private fun key(icon: String, variant: String = DesignKey.DEFAULT_VARIANT) =
  DesignKey(
    cardType = "tile",
    variant = variant,
    surface = DesignSurface.MobileApp,
    rcApiLevel = 8,
    shape = "device_class=garage;domain=cover;state_icon=$icon",
    theme = "baked:Material3:light",
  )

private val garage = DeviceMatch(deviceClass = "garage")

private val door = DeviceInfo(deviceClass = "garage")

private val pack = key("*", variant = "pack-garage")
