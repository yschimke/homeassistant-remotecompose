package ee.schimke.terrazzo.dashboard

import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

// Robolectric because NamedDesigns.record writes to android.util.Log.
val DesignDiagnosticsTest by testSuite {
  robolectricTestSuite<DesignDiagnosticsTestContent>(
    "API 35",
    testConfig = TestConfig.robolectric { sdk = 35 },
  )
}

internal class DesignDiagnosticsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
          // NamedDesigns.misses is process-wide: another test class's misses must not count here.
          fun forgetOtherTestsMisses() = NamedDesigns.resetAttempts()

          fun reset() {
            DesignDiagnostics.sink = null
          }
        }
        .apply { forgetOtherTestsMisses() }
    } closeWith
      {
        reset()
      } asContextForEach
      {
        test("server kinds name no address") {
          assertEquals("off", DesignDiagnostics.serverKind(choice("")))
          assertEquals(
            "ha_coo_ee",
            DesignDiagnostics.serverKind(choice("https://ha.coo.ee/designs/v1")),
          )
          assertEquals(
            "addon",
            DesignDiagnostics.serverKind(
              choice(
                "https://home.example/api/x/designs/v1",
                homeAssistant = "https://home.example",
              ),
            ),
          )
          assertEquals(
            "preview",
            DesignDiagnostics.serverKind(choice("https://ha.coo.ee/designs/v1/channels/pr-1")),
          )
          assertEquals("custom", DesignDiagnostics.serverKind(choice("https://designs.example/v1")))
        }

        test("a choice summary carries no token or address") {
          val summary =
            DesignDiagnostics.choiceSummary(
              choice("https://ha.coo.ee/designs/v1", token = "secret"),
            )
          assertEquals(1L, summary["signed_in"])
          assertTrue(summary.values.none { "secret" in it.toString() || "coo.ee" in it.toString() })
        }

        test("miss reasons are coded") {
          fun code(result: Boolean, designsOn: Boolean, signedIn: Boolean, viaAddOn: Boolean) =
            DesignDiagnostics.missCode(
              NamedDesigns.missReason(
                "user:x",
                designsOn,
                signedIn,
                if (result) null else Skins.Installed.Failed,
                viaAddOn,
              )!!,
            )
          assertEquals(
            "designs_off",
            code(false, designsOn = false, signedIn = true, viaAddOn = false),
          )
          assertEquals(
            "not_in_addon",
            code(false, designsOn = true, signedIn = true, viaAddOn = true),
          )
          assertEquals(
            "signed_out",
            code(false, designsOn = true, signedIn = false, viaAddOn = false),
          )
          assertEquals(
            "not_for_account",
            code(false, designsOn = true, signedIn = true, viaAddOn = false),
          )
        }

        test("named design changes report new misses and installs") {
          val events =
            DesignDiagnostics.namedDesignChanges(
              before = mapOf("user:a" to "x", "pack:b" to "y"),
              after = mapOf("user:a" to "x", "user:c" to "not in the Card Designs add-on"),
            )
          assertEquals(listOf("design_named_miss", "design_named_ok"), events.map { it.first })
          assertEquals("user:c", events[0].second["design_id"])
          assertEquals("not_in_addon", events[0].second["miss"])
          assertEquals("pack", events[1].second["design_kind"])
        }

        test("nothing is sent while off") {
          runTest(UnconfinedTestDispatcher()) {
            val sent = mutableListOf<String>()
            val enabled = MutableStateFlow<Boolean?>(null)
            DesignDiagnostics.install(
              scope = backgroundScope,
              enabled = enabled,
              debugBuild = false,
              choice = flowOf(choice("https://ha.coo.ee/designs/v1")),
              send = { name, _ -> sent += name },
            )
            DesignDiagnostics.fallback("user:off", "tile")
            assertTrue(sent.isEmpty(), "release build, undecided: off")

            enabled.value = true
            DesignDiagnostics.fallback("user:on", "tile")
            DesignDiagnostics.fallback("user:on", "tile")
            assertEquals(
              listOf("design_choice", "design_fallback"),
              sent,
              "the choice as it stands on enable; a fallback once per design, card type and server",
            )
          }
        }

        test("turning on sends the state as it stands") {
          runTest(UnconfinedTestDispatcher()) {
            val sent = mutableListOf<String>()
            val enabled = MutableStateFlow<Boolean?>(false)
            NamedDesigns.record(
              "user:seen-while-off",
              "x isn't in this Home Assistant's Card Designs add-on",
            )
            try {
              DesignDiagnostics.install(
                scope = backgroundScope,
                enabled = enabled,
                debugBuild = false,
                choice = flowOf(choice("https://ha.coo.ee/designs/v1")),
                send = { name, _ -> sent += name },
              )
              assertTrue(sent.isEmpty())
              enabled.value = true
              assertEquals(listOf("design_choice", "design_named_miss"), sent)
            } finally {
              NamedDesigns.record("user:seen-while-off", null)
            }
          }
        }
      }
  })

private fun choice(serverUrl: String, token: String = "", homeAssistant: String = "") =
  CardDesignChoice(
    serverUrl,
    ThemeStyle.entries.first(),
    HaUberTheme.Classic,
    token = token,
    homeAssistant = homeAssistant,
  )
