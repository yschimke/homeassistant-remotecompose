package ee.schimke.ha.design

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json

val DesignEntryWireTest by testSuite {
  test("an entry with a design id round trips") {
    val entry =
      DesignEntry(
        key = key,
        sha256 = "00",
        bytes = 1,
        slots = 1,
        author = "github:octocat",
        device = DeviceMatch(integration = "bambu_lab"),
        designId = DesignEntry.userDesignId("printer-card"),
        title = "Printer card",
      )
    val text = json.encodeToString(DesignEntry.serializer(), entry)
    assertTrue("\"designId\":\"user:printer-card\"" in text)
    assertEquals(entry, json.decodeFromString(DesignEntry.serializer(), text))
  }

  test("an entry from before design ids still parses and writes no id") {
    val old =
      """{"key":{"cardType":"tile","surface":"mobile-app","rcApiLevel":8,"shape":"domain=light",""" +
        """"theme":"baked:Material3:light"},"sha256":"00","bytes":1,"slots":1}"""
    val entry = json.decodeFromString(DesignEntry.serializer(), old)
    assertNull(entry.designId)
    assertNull(entry.title)
    // Unset, the new fields stay off the wire, so an old client reads exactly what it did.
    assertFalse("designId" in json.encodeToString(DesignEntry.serializer(), entry))
  }

  test("an old client ignores the new fields") {
    val manifest =
      DesignManifest(
        serial = 1,
        generatedAtEpochMs = 0,
        expiresAtEpochMs = 1,
        designs =
          listOf(
            DesignEntry(
              key,
              "00",
              1,
              1,
              designId = DesignEntry.libraryDesignId("tile"),
              title = "Built-in",
            ),
          ),
      )
    val text = json.encodeToString(DesignManifest.serializer(), manifest)
    // Every client decodes with ignoreUnknownKeys, so a manifest with ids parses for it too.
    val strictOld = Json { ignoreUnknownKeys = true }
    assertEquals(1, strictOld.decodeFromString(DesignManifest.serializer(), text).designs.size)
  }

  test("a library entry without an id gets the librarys id") {
    val library = DesignEntry(key, "00", 1, 1)
    assertEquals("library:tile", library.stableDesignId)
    assertNull(library.copy(author = "github:octocat").stableDesignId)
    assertEquals(
      "user:x",
      library.copy(author = "github:octocat", designId = "user:x").stableDesignId,
    )
  }

  test("a query can name one design") {
    val entry = DesignEntry(key, "00", 1, 1, author = "github:octocat", designId = "user:x")
    assertTrue(DesignQuery(designId = "user:x").matches(entry))
    assertFalse(DesignQuery(designId = "user:y").matches(entry))
    assertTrue(DesignQuery(designId = "library:tile").matches(DesignEntry(key, "00", 1, 1)))
    val query = DesignQuery(designId = "user:x", theme = key.theme)
    assertEquals(query, DesignQuery.of(query.parameters().toMap()::get))
  }
}

private val json = Json { ignoreUnknownKeys = true }

private val key =
  DesignKey(
    cardType = "tile",
    surface = DesignSurface.MobileApp,
    rcApiLevel = 8,
    shape = "domain=light",
    theme = DesignKey.bakedTheme("Material3", dark = false),
  )
