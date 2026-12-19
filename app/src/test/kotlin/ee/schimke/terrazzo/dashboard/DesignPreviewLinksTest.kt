package ee.schimke.terrazzo.dashboard

import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Which links switch the app's card designs, and to where. */
class DesignPreviewLinksTest {
  @Test
  fun aPullRequestLinkNamesItsChannel() {
    val request = DesignPreviewLinks.parse("https://ha.coo.ee/designs/try/pr-1953")
    assertEquals("pr-1953", request?.channel)
    assertEquals(1953, request?.pullRequest)
    assertEquals(
      DesignPreviewLinks.Request("pr-1953"),
      DesignPreviewLinks.parse("HTTPS://HA.COO.EE/designs/try/pr-1953/"),
    )
  }

  @Test
  fun mainGoesBackToThePublishedLibrary() {
    val request = DesignPreviewLinks.parse("https://ha.coo.ee/designs/try/main")
    assertEquals(true, request?.isMain)
    assertNull(request?.pullRequest)
  }

  @Test
  fun anyOtherLinkIsNotOne() {
    listOf(
        null,
        "",
        "http://ha.coo.ee/designs/try/pr-1",
        "https://evil.example/designs/try/pr-1",
        "https://ha.coo.ee.evil.example/designs/try/pr-1",
        "https://ha.coo.ee/designs/try/",
        "https://ha.coo.ee/designs/try/pr-0",
        "https://ha.coo.ee/designs/try/pr-1/extra",
        "https://ha.coo.ee/designs/try/https%3A%2F%2Fevil.example",
        "https://ha.coo.ee/designs/pr-1",
      )
      .forEach { assertNull(DesignPreviewLinks.parse(it), "$it") }
  }

  @Test
  fun aChannelIsAlwaysServedFromHaCooEe() {
    assertEquals(
      "https://ha.coo.ee/designs/v1/channels/pr-42",
      DesignPreviewLinks.serverUrl("pr-42"),
    )
    assertEquals("https://ha.coo.ee/designs/v1", DesignPreviewLinks.serverUrl("main"))
    assertNull(DesignPreviewLinks.serverUrl(""))
    assertNull(DesignPreviewLinks.serverUrl("https://evil.example"))
  }

  @Test
  fun aPreviewWinsOverTheHomeAssistantAddOnAndTurnsDesignsOn() {
    val addOn =
      CardDesignChoice("https://ha.coo.ee/designs/v1", ThemeStyle.TerrazzoHome, HaUberTheme.Classic)
        .withPrivateServer("https://home.example/")
    val preview = addOn.withPreview("pr-42")
    assertEquals("https://ha.coo.ee/designs/v1/channels/pr-42", preview.serverUrl)
    assertEquals("", preview.homeAssistant, "no add-on token on ha.coo.ee")
    assertEquals(addOn, addOn.withPreview(""), "no preview: unchanged")

    // The usual server's device token is never sent to ha.coo.ee.
    val signedIn =
      CardDesignChoice(
        "https://designs.example/v1",
        ThemeStyle.TerrazzoHome,
        HaUberTheme.Classic,
        token = "secret",
      )
    assertEquals("", signedIn.withPreview("pr-42").token)
    assertEquals("secret", signedIn.withPreview("").token, "no preview: kept")

    val off = CardDesignChoice("", ThemeStyle.TerrazzoHome, HaUberTheme.Classic)
    assertEquals(true, off.withPreview("pr-42").enabled)
  }
}
