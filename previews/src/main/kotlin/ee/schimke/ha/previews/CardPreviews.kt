@file:Suppress("COMPOSE_APPLIER_CALL_MISMATCH", "RestrictedApi")

package ee.schimke.ha.previews

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth as uiFillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.unit.dp
import ee.schimke.composeai.rccreation.compose.layout.RemoteComposable
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.FixedHaClock
import ee.schimke.ha.rc.LocalHaClock
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.androidXExperimental
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaTheme
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideHaTheme
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import java.time.ZoneOffset
import java.time.ZonedDateTime

/**
 * Previews for every card type.
 *
 * ─────────────────────────────────────────────────────────────────── CANVAS SIZING RULE — DO NOT
 * CHANGE WITHOUT READING THIS ───────────────────────────────────────────────────────────────────
 *
 * Preview `widthDp` / `heightDp` are pinned to the HA reference capture dimensions (the PNGs under
 * `references/[card]/`), converted from capture px to dp at density 2.625:
 *
 * widthDp = round(refCapturePx.width / 2.625) heightDp = round(refCapturePx.height / 2.625)
 *
 * That makes the RC render and the HA screenshot the same pixel size when viewed side-by-side in
 * the gist — the comparison is honest.
 *
 * Rules:
 *
 * 1. Do **not** shrink the preview canvas below the reference, even if our converter emits content
 *    smaller than HA's card. The resulting transparent padding is a visible signal that the widget
 *    still needs to grow to match HA. Don't hide that gap by tightening the canvas.
 *
 * 2. Do **not** grow the canvas above the reference to add "safety margin" — Robolectric renders at
 *    a known density and clipping is already flagged by `scripts/check-preview-clipping.py`.
 *
 * 3. For card types with **no** HA reference (heading, grid, vertical-stack, horizontal-stack,
 *    unsupported) the canvas is tight to content bounds as measured by
 *    `scripts/check-preview-waste.py`. Don't round up.
 *
 * 4. The reference dimensions at 2.625 density are:
 *
 *    tile 187 × 56 dp (HA web: 43; taller for the 15sp body) (refs in `references/tile/`) button
 *    187 × 91 dp (refs in `references/button/`) entity 187 × 91 dp (refs in `references/entity/`)
 *    entities 381 × 169 dp (refs in `references/entities/`) glance 381 × 149 dp (refs in
 *    `references/glance/`) markdown 381 × 106 dp (refs in `references/markdown/`) dashboard 381 ×
 *    411 dp (refs in `references/dashboard/`) home 561 × 251 dp (refs in `references/home/`)
 *
 * 5. If the HA references are ever re-captured at a different density, re-run
 *    `scripts/ref-sizes.py` and update these numbers together — don't drift.
 *
 * ───────────────────────────────────────────────────────────────────
 *
 * State-variant cards (light on/off/unavailable, cover closed/open/ opening, lock
 * locked/unlocked/locking) fan out via [PreviewParameterProvider] so one function produces one PNG
 * per state.
 */

/**
 * Frozen "now" so any converter that would otherwise read wall-clock time (clock card today)
 * encodes a static label. Keeps preview PNGs deterministic — the visual diff would otherwise drift
 * each minute.
 */
private val PreviewNow: ZonedDateTime = ZonedDateTime.of(2026, 5, 5, 10, 8, 0, 0, ZoneOffset.UTC)

@Composable
internal fun CardHost(theme: HaTheme, content: @Composable () -> Unit) {
  // Capturing host: one card = one RemoteCompose document, so the preview publishes a `.rc` sidecar
  // alongside its PNG. See RcDocumentCapture.kt.
  CapturingRemoteContentPreview(profile = androidXExperimental) {
    CompositionLocalProvider(LocalHaClock provides FixedHaClock(PreviewNow)) {
      ProvideCardRegistry(defaultRegistry()) { ProvideHaTheme(theme) { content() } }
    }
  }
}

// ——— button ———

// Standalone button card — `fillMaxWidth()` so the card fills the
// preview canvas (matching HA's top-level button card). Buttons nested
// inside a grid / horizontal-stack use the default wrap-content.

@Preview(name = "button (light)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_Light(
  @PreviewParameter(KitchenLightStatesProvider::class) param: Pair<String, HaSnapshot>,
) =
  CardHost(HaTheme.Light) { RenderChild(buttonCard(), param.second, RemoteModifier.fillMaxWidth()) }

@Preview(name = "button (dark)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_Dark(
  @PreviewParameter(KitchenLightStatesProvider::class) param: Pair<String, HaSnapshot>,
) =
  CardHost(HaTheme.Dark) { RenderChild(buttonCard(), param.second, RemoteModifier.fillMaxWidth()) }

private fun buttonCard() =
  card("""{"type":"button","entity":"light.kitchen","name":"Kitchen","show_name":true}""")

// Non-parameterized button previews for the PUBLISHED design catalog. Button_Light/Dark above fan
// out over on/off/unavailable via @PreviewParameter, which renders one PNG per state but emits NO
// compose-semantics.json — and the fail-closed catalog exporter drops any component without a
// captured semantics tree. These render a single fixed "on" state (the provider's first value) so
// the daemon captures semantics, keeping the button card in the sticker sheet. See
// homeassistant-remotecompose#418.
private val KitchenLightOn: HaSnapshot = KitchenLightStatesProvider().values.first().second
private val KitchenLightOff: HaSnapshot = KitchenLightStatesProvider().values.elementAt(1).second

@Preview(name = "button on (light)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_On_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(buttonCard(), KitchenLightOn, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "button on (dark)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_On_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(buttonCard(), KitchenLightOn, RemoteModifier.fillMaxWidth())
  }

// ——— entity ———

// Our converter emits a simple row that's visibly smaller than HA's
// tile-styled entity card; see `docs/followups/entity-card-redesign.md`.
// The empty space in the preview canvas is that gap — don't hide it.

@Preview(name = "entity (light)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Entity_Light() = CardHost(HaTheme.Light) { RenderChild(entityCard(), Fixtures.livingRoomTemp) }

@Preview(name = "entity (dark)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Entity_Dark() = CardHost(HaTheme.Dark) { RenderChild(entityCard(), Fixtures.livingRoomTemp) }

private fun entityCard() = card("""{"type":"entity","entity":"sensor.living_room"}""")

// ——— entities ———

@Preview(name = "entities (light)", showBackground = false, widthDp = 381, heightDp = 196)
@Composable
fun Entities_Light() = CardHost(HaTheme.Light) { RenderChild(entitiesCard(), Fixtures.mixed) }

@Preview(name = "entities (dark)", showBackground = false, widthDp = 381, heightDp = 196)
@Composable
fun Entities_Dark() = CardHost(HaTheme.Dark) { RenderChild(entitiesCard(), Fixtures.mixed) }

// Matches `integration/config/ui-lovelace.yaml` view=entities.
private fun entitiesCard() =
  card(
    """{"type":"entities","title":"Living Room","entities":[
        "sensor.living_room",
        "light.kitchen",
        "switch.coffee_maker"
    ]}""",
  )

// ——— glance ———

@Preview(name = "glance (light)", showBackground = false, widthDp = 381, heightDp = 149)
@Composable
fun Glance_Light() = CardHost(HaTheme.Light) { RenderChild(glanceCard(), Fixtures.mixed) }

@Preview(name = "glance (dark)", showBackground = false, widthDp = 381, heightDp = 149)
@Composable
fun Glance_Dark() = CardHost(HaTheme.Dark) { RenderChild(glanceCard(), Fixtures.mixed) }

// Matches `integration/config/ui-lovelace.yaml` view=glance.
private fun glanceCard() =
  card(
    """{"type":"glance","title":"Overview","entities":[
        "sensor.living_room",
        "light.kitchen",
        "lock.front_door"
    ]}""",
  )

// ——— availability ———
// State colour follows state: on (device-class colour), off (neutral), unavailable / unknown
// (dimmed, neutral), a non-boolean state (`stale`, neutral) and a problem that is on (alert red).

@Preview(
  name = "entities availability (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 460,
)
@Composable
fun Entities_Availability_Light() =
  CardHost(HaTheme.Light) { RenderChild(availabilityEntitiesCard(), Fixtures.availability) }

@Preview(
  name = "entities availability (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 460,
)
@Composable
fun Entities_Availability_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(availabilityEntitiesCard(), Fixtures.availability) }

@Preview(
  name = "glance availability (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 200,
)
@Composable
fun Glance_Availability_Light() =
  CardHost(HaTheme.Light) { RenderChild(availabilityGlanceCard(), Fixtures.availability) }

@Preview(name = "tiles availability (light)", showBackground = false, widthDp = 381, heightDp = 260)
@Composable
fun Tiles_Availability_Light() =
  CardHost(HaTheme.Light) { RenderChild(availabilityTilesCard(), Fixtures.availability) }

@Preview(name = "tiles availability (dark)", showBackground = false, widthDp = 381, heightDp = 260)
@Composable
fun Tiles_Availability_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(availabilityTilesCard(), Fixtures.availability) }

private val availabilityEntities =
  listOf(
    "binary_sensor.hall_motion",
    "binary_sensor.front_room_motion",
    "binary_sensor.driveway_motion",
    "binary_sensor.mqtt_broker",
    "binary_sensor.room_server",
    "binary_sensor.printer_errors",
    "light.kitchen",
    "switch.coffee_maker",
  )

private val availabilityIds = availabilityEntities.joinToString(",") { "\"$it\"" }

private fun availabilityEntitiesCard() =
  card("""{"type":"entities","title":"Availability","entities":[$availabilityIds]}""")

private fun availabilityGlanceCard() = card("""{"type":"glance","entities":[$availabilityIds]}""")

private fun availabilityTilesCard() =
  card(
    "{\"type\":\"grid\",\"columns\":2,\"square\":false,\"cards\":[" +
      availabilityEntities.joinToString(",") { "{\"type\":\"tile\",\"entity\":\"$it\"}" } +
      "]}",
  )

// ——— heading ———
// No HA reference. Tight-to-content, per rule 3 at top.

@Preview(name = "heading (light)", showBackground = false, widthDp = 108, heightDp = 18)
@Composable
fun Heading_Light() = CardHost(HaTheme.Light) { RenderChild(headingCard(), Fixtures.mixed) }

@Preview(name = "heading (dark)", showBackground = false, widthDp = 108, heightDp = 18)
@Composable
fun Heading_Dark() = CardHost(HaTheme.Dark) { RenderChild(headingCard(), Fixtures.mixed) }

private fun headingCard() = card("""{"type":"heading","heading":"Downstairs"}""")

// ——— markdown ———

@Preview(name = "markdown (light)", showBackground = false, widthDp = 381, heightDp = 106)
@Composable
fun Markdown_Light() = CardHost(HaTheme.Light) { RenderChild(markdownCard(), Fixtures.mixed) }

@Preview(name = "markdown (dark)", showBackground = false, widthDp = 381, heightDp = 106)
@Composable
fun Markdown_Dark() = CardHost(HaTheme.Dark) { RenderChild(markdownCard(), Fixtures.mixed) }

private fun markdownCard() =
  card("""{"type":"markdown","title":"Notes","content":"Welcome home.\nTemperature is normal."}""")

/**
 * Inline emphasis as HA's markdown card (CommonMark via marked) parses it: italic, bold, both,
 * inline code, an intraword `snake_case` left plain, and a GitHub-style repo tagline. Italic draws
 * upright for now (see `MarkdownStyle.drawn`).
 */
@Preview(name = "markdown emphasis (light)", showBackground = false, widthDp = 381, heightDp = 120)
@Composable
fun Markdown_Emphasis_Light() =
  CardHost(HaTheme.Light) { RenderChild(markdownEmphasisCard(), Fixtures.mixed) }

@Preview(name = "markdown emphasis (dark)", showBackground = false, widthDp = 381, heightDp = 120)
@Composable
fun Markdown_Emphasis_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(markdownEmphasisCard(), Fixtures.mixed) }

private fun markdownEmphasisCard() =
  card(
    """{"type":"markdown","content":"## meshcore-mobile\n\n_Mobile companion for MeshCore_\n\nThis is *italic*, this is **bold**, this is ***both***.\n\n- Run `gradlew check` on snake_case_name\n- __Bold bullet__"}""",
  )

// ——— vertical-stack ———

@Preview(name = "vertical-stack (light)", showBackground = false, widthDp = 232, heightDp = 100)
@Composable
fun VerticalStack_Light() =
  CardHost(HaTheme.Light) { RenderChild(verticalStackCard(), Fixtures.mixed) }

@Preview(name = "vertical-stack (dark)", showBackground = false, widthDp = 232, heightDp = 100)
@Composable
fun VerticalStack_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(verticalStackCard(), Fixtures.mixed) }

private fun verticalStackCard() =
  card(
    """{"type":"vertical-stack","cards":[
        {"type":"tile","entity":"sensor.living_room"},
        {"type":"tile","entity":"light.kitchen"}
    ]}""",
  )

// ——— horizontal-stack ———
// No HA reference. Tight-to-content, per rule 3 at top.

@Preview(name = "horizontal-stack (light)", showBackground = false, widthDp = 152, heightDp = 93)
@Composable
fun HorizontalStack_Light() =
  CardHost(HaTheme.Light) { RenderChild(horizontalStackCard(), Fixtures.mixed) }

@Preview(name = "horizontal-stack (dark)", showBackground = false, widthDp = 152, heightDp = 93)
@Composable
fun HorizontalStack_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(horizontalStackCard(), Fixtures.mixed) }

private fun horizontalStackCard() =
  card(
    """{"type":"horizontal-stack","cards":[
        {"type":"button","entity":"light.kitchen","name":"Kitchen"},
        {"type":"button","entity":"sensor.living_room","name":"Temp","icon":"mdi:thermometer"}
    ]}""",
  )

// ——— grid ———
// No HA reference. Tight-to-content, per rule 3 at top.
// `columns` is the most per row: four buttons in HA's default three columns lay out 3 + 1 at
// 312 dp, each in a square cell ((312 − 2·8) / 3 ≈ 99 dp); the short last row keeps the column
// width.

@Preview(name = "grid (light)", showBackground = false, widthDp = 312, heightDp = 206)
@Composable
fun Grid_Light() = CardHost(HaTheme.Light) { RenderChild(gridCard(), Fixtures.mixed) }

@Preview(name = "grid (dark)", showBackground = false, widthDp = 312, heightDp = 206)
@Composable
fun Grid_Dark() = CardHost(HaTheme.Dark) { RenderChild(gridCard(), Fixtures.mixed) }

private fun gridCard() =
  card(
    """{"type":"grid","cards":[
        {"type":"button","entity":"light.kitchen","name":"Kitchen"},
        {"type":"button","entity":"light.kitchen","name":"Office"},
        {"type":"button","entity":"sensor.living_room","name":"Temp","icon":"mdi:thermometer"},
        {"type":"button","entity":"sensor.living_room","name":"RH","icon":"mdi:water-percent"}
    ]}""",
  )

// Four columns of buttons: four 80 dp cells need 344 dp, so a 360 dp phone keeps all four in a row
// ((360 − 3·8) / 4 = 84 dp squares).
@Preview(name = "grid 4 buttons — 360dp", showBackground = false, widthDp = 360, heightDp = 84)
@Composable
fun GridButtons4Columns_360() =
  CardHost(HaTheme.Dark) { RenderChild(gridButtons4Card(), Fixtures.mixed) }

private fun gridButtons4Card() =
  card(
    """{"type":"grid","columns":4,"cards":[
        {"type":"button","entity":"light.kitchen","name":"Kitchen"},
        {"type":"button","entity":"light.kitchen","name":"Office"},
        {"type":"button","entity":"sensor.living_room","name":"Temp","icon":"mdi:thermometer"},
        {"type":"button","entity":"sensor.living_room","name":"RH","icon":"mdi:water-percent"}
    ]}""",
  )

// The 3D Printing dashboard's camera grid: two `aspect_ratio: 1:1` picture-entity cards in two
// columns. Both fit side by side as squares at a phone's width ((360 − 8) / 2 = 176 dp) and at a
// tablet's ((700 − 8) / 2 = 346 dp); the same document, played wider, just grows the squares.
@Preview(
  name = "grid 2 square pictures — 360dp",
  showBackground = false,
  widthDp = 360,
  heightDp = 176,
)
@Composable
fun GridSquarePictures_360() =
  CardHost(HaTheme.Dark) { RenderChild(gridPicturesCard(), Fixtures.driveway) }

@Preview(
  name = "grid 2 square pictures — 700dp",
  showBackground = false,
  widthDp = 700,
  heightDp = 346,
)
@Composable
fun GridSquarePictures_700() =
  CardHost(HaTheme.Dark) { RenderChild(gridPicturesCard(), Fixtures.driveway) }

private fun gridPicturesCard() =
  card(
    """{"type":"grid","columns":2,"cards":[
        {"type":"picture-entity","entity":"camera.driveway","name":"Chamber","aspect_ratio":"1:1"},
        {"type":"picture-entity","entity":"camera.driveway","name":"Nozzle","aspect_ratio":"1:1"}
    ]}""",
  )

// A tile grid: tiles keep their own height (they are rows, not squares). Three 140 dp tiles need
// 436 dp, so a phone lays out two per row and a tablet all three.
@Preview(name = "grid tiles — 360dp", showBackground = false, widthDp = 360, heightDp = 160)
@Composable
fun GridTiles_360() = CardHost(HaTheme.Dark) { RenderChild(gridTilesCard(), Fixtures.mixed) }

@Preview(name = "grid tiles — 700dp", showBackground = false, widthDp = 700, heightDp = 104)
@Composable
fun GridTiles_700() = CardHost(HaTheme.Dark) { RenderChild(gridTilesCard(), Fixtures.mixed) }

private fun gridTilesCard() =
  card(
    """{"type":"grid","columns":3,"cards":[
        {"type":"tile","entity":"light.kitchen","name":"Kitchen"},
        {"type":"tile","entity":"light.kitchen","name":"Office"},
        {"type":"tile","entity":"sensor.living_room","name":"Living room"},
        {"type":"tile","entity":"sensor.living_room","name":"Bedroom"},
        {"type":"tile","entity":"light.kitchen","name":"Hall"},
        {"type":"tile","entity":"sensor.living_room","name":"Study"}
    ]}""",
  )

// ——— dashboard (mixed-card demo) ———
//
// End-to-end example of the target architecture: each Lovelace card
// emits its **own** `.rc` document played in its own `RemotePreview`
// host, and the dashboard is a regular Compose `Column` that stacks
// those players. In the end-goal app each of these players becomes a
// separate Glance widget; this preview models that decomposition.
//
// Not a single big `.rc` for the whole vertical-stack — doing that
// would couple per-card state updates and defeat the widget-per-card
// model.

@Preview(name = "dashboard (light)", showBackground = false, widthDp = 381, heightDp = 431)
@Composable
fun Dashboard_Light() = DashboardHost(HaTheme.Light)

@Preview(name = "dashboard (dark)", showBackground = false, widthDp = 381, heightDp = 431)
@Composable
fun Dashboard_Dark() = DashboardHost(HaTheme.Dark)

/**
 * Row heights are pinned so the stack totals exactly the reference height (381×411 dp). Each
 * [PlayerSlot] hosts one independent RemoteCompose document.
 */
@Composable
private fun DashboardHost(theme: HaTheme) {
  Column(modifier = Modifier.uiFillMaxWidth(), verticalArrangement = Arrangement.spacedBy(0.dp)) {
    PlayerSlot(theme, heightDp = 36) {
      RenderChild(
        card("""{"type":"heading","heading":"Home"}"""),
        Fixtures.mixed,
        RemoteModifier.fillMaxWidth(),
      )
    }
    PlayerSlot(theme, heightDp = 48) {
      RenderChild(
        card("""{"type":"tile","entity":"sensor.living_room"}"""),
        Fixtures.mixed,
        RemoteModifier.fillMaxWidth(),
      )
    }
    PlayerSlot(theme, heightDp = 48) {
      RenderChild(
        card("""{"type":"tile","entity":"light.kitchen","color":"amber"}"""),
        Fixtures.mixed,
        RemoteModifier.fillMaxWidth(),
      )
    }
    PlayerSlot(theme, heightDp = 148) {
      RenderChild(
        card(
          """{"type":"entities","title":"Living Room","entities":[
                        "light.kitchen","switch.coffee_maker"
                    ]}""",
        ),
        Fixtures.mixed,
        RemoteModifier.fillMaxWidth(),
      )
    }
    PlayerSlot(theme, heightDp = 151) {
      RenderChild(
        card(
          """{"type":"glance","title":"Overview","entities":[
                        "sensor.living_room","light.kitchen","lock.front_door"
                    ]}""",
        ),
        Fixtures.mixed,
        RemoteModifier.fillMaxWidth(),
      )
    }
  }
}

/**
 * Bounded box hosting a single RemoteCompose document. Each slot has a fixed height —
 * `RcContentPreview` sizes the doc to its container, so callers must pin the container size.
 *
 * Deliberately NOT the capturing host: the dashboard preview stacks several of these, and the IR
 * channel keeps only the last offer per preview, so capturing here would publish a `.rc` sidecar
 * holding just the bottom slot. The dashboard stickers stay PNG-only. See RcDocumentCapture.kt.
 */
@Composable
private fun PlayerSlot(
  theme: HaTheme,
  heightDp: Int,
  content: @Composable @RemoteComposable () -> Unit,
) {
  Box(modifier = Modifier.uiFillMaxWidth().height(heightDp.dp)) {
    RcContentPreview(profile = androidXExperimental) {
      CompositionLocalProvider(LocalHaClock provides FixedHaClock(PreviewNow)) {
        ProvideCardRegistry(defaultRegistry()) { ProvideHaTheme(theme) { content() } }
      }
    }
  }
}

// ——— unsupported placeholder ———

@Preview(name = "unsupported (light)", showBackground = false, widthDp = 140, heightDp = 86)
@Composable
fun Unsupported_Light() = CardHost(HaTheme.Light) { RenderChild(unsupportedCard(), Fixtures.mixed) }

@Preview(name = "unsupported (dark)", showBackground = false, widthDp = 140, heightDp = 86)
@Composable
fun Unsupported_Dark() = CardHost(HaTheme.Dark) { RenderChild(unsupportedCard(), Fixtures.mixed) }

private fun unsupportedCard() = card("""{"type":"iframe","url":"https://example.com"}""")

// ——— gauge ———

@Preview(name = "gauge (light)", showBackground = false, widthDp = 187, heightDp = 139)
@Composable
fun Gauge_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(gaugeCard(), Fixtures.battery, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "gauge (dark)", showBackground = false, widthDp = 187, heightDp = 139)
@Composable
fun Gauge_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(gaugeCard(), Fixtures.battery, RemoteModifier.fillMaxWidth())
  }

private fun gaugeCard() =
  card(
    """{"type":"gauge","entity":"sensor.repeater_battery","name":"Battery %",
        "min":0,"max":100,"needle":true,
        "severity":{"green":60,"yellow":30,"red":0}}""",
  )

// ——— picture-entity ———
// No `aspect_ratio`: the picture family's default 16:9, so 312 dp wide is 176 dp tall.

@Preview(name = "picture-entity (light)", showBackground = false, widthDp = 312, heightDp = 176)
@Composable
fun PictureEntity_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(pictureEntityCard(), Fixtures.driveway, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "picture-entity (dark)", showBackground = false, widthDp = 312, heightDp = 176)
@Composable
fun PictureEntity_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(pictureEntityCard(), Fixtures.driveway, RemoteModifier.fillMaxWidth())
  }

private fun pictureEntityCard() =
  card(
    """{"type":"picture-entity","entity":"camera.driveway","name":"Driveway","show_name":true}""",
  )

// ——— weather-forecast ———
//
// Taller than HA's 168 dp reference card on purpose: the full app card
// folds the current-conditions chips (feels / humidity / wind / pressure)
// under the forecast strip, which HA surfaces in separate sibling cards.
// The canvas is sized to that taller content (measured via
// `scripts/check-preview-waste.py`), not the HA capture.

@Preview(name = "weather-forecast (light)", showBackground = false, widthDp = 381, heightDp = 232)
@Composable
fun WeatherForecast_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(weatherForecastCard(), Fixtures.weather, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "weather-forecast (dark)", showBackground = false, widthDp = 381, heightDp = 232)
@Composable
fun WeatherForecast_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(weatherForecastCard(), Fixtures.weather, RemoteModifier.fillMaxWidth())
  }

private fun weatherForecastCard() =
  card(
    """{"type":"weather-forecast","entity":"weather.forecast_home",
        "show_current":true,"show_forecast":true}""",
  )

// ——— logbook ———

@Preview(name = "logbook (light)", showBackground = false, widthDp = 381, heightDp = 150)
@Composable
fun Logbook_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(logbookCard(), Fixtures.activity, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "logbook (dark)", showBackground = false, widthDp = 381, heightDp = 150)
@Composable
fun Logbook_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(logbookCard(), Fixtures.activity, RemoteModifier.fillMaxWidth())
  }

private fun logbookCard() =
  card(
    """{"type":"logbook","title":"Recent activity","hours_to_show":24,
        "entities":["binary_sensor.front_door","binary_sensor.garage_motion"]}""",
  )

// ——— history-graph ———

@Preview(name = "history-graph (light)", showBackground = false, widthDp = 381, heightDp = 180)
@Composable
fun HistoryGraph_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(historyGraphCard(), Fixtures.temperatureHistory, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "history-graph (dark)", showBackground = false, widthDp = 381, heightDp = 180)
@Composable
fun HistoryGraph_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(historyGraphCard(), Fixtures.temperatureHistory, RemoteModifier.fillMaxWidth())
  }

private fun historyGraphCard() =
  card(
    """{"type":"history-graph","title":"Temperature","hours_to_show":24,
        "entities":["sensor.outside_temp","sensor.upstairs_temp"]}""",
  )

// A text state draws a bar of coloured runs, heating in red.

@Preview(
  name = "history-graph state bar (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 160,
)
@Composable
fun HistoryGraphStateBar_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(stateBarCard(), Fixtures.boilerHistory, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "history-graph state bar (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 160,
)
@Composable
fun HistoryGraphStateBar_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(stateBarCard(), Fixtures.boilerHistory, RemoteModifier.fillMaxWidth())
  }

private fun stateBarCard() =
  card(
    """{"type":"history-graph","title":"Boiler","hours_to_show":24,
        "entities":["select.boiler","sensor.outside_temp"]}""",
  )

// Every series empty (recorder exclusions, a fresh install): one card-level
// "No history in the last 2 weeks" with the series' names on one line below
// it, instead of a "no data" + "No samples" pair per row. The canvas is
// deliberately narrow (300 dp) so the long repo names have to truncate on
// that one legend line. No HA reference exists for this synthetic case.

@Preview(
  name = "history-graph no-data (light)",
  showBackground = false,
  widthDp = 300,
  heightDp = 140,
)
@Composable
fun HistoryGraphNoData_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(issuesGraphCard(), Fixtures.issuesNoData, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "history-graph no-data (dark)",
  showBackground = false,
  widthDp = 300,
  heightDp = 140,
)
@Composable
fun HistoryGraphNoData_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(issuesGraphCard(), Fixtures.issuesNoData, RemoteModifier.fillMaxWidth())
  }

// Per-row `name:` overrides label the rows ("Import", "Export") instead of the
// meters' long friendly names, and the two series with no history shrink to
// one line each while the one with history keeps its graph.

@Preview(
  name = "history-graph named, partly empty (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 180,
)
@Composable
fun HistoryGraphNamedPartlyEmpty_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(meterGraphCard(), Fixtures.meterPartlyEmpty, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "history-graph named, partly empty (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 180,
)
@Composable
fun HistoryGraphNamedPartlyEmpty_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(meterGraphCard(), Fixtures.meterPartlyEmpty, RemoteModifier.fillMaxWidth())
  }

private fun meterGraphCard() =
  card(
    """{"type":"history-graph","title":"Electricity","hours_to_show":168,
        "entities":[{"entity":"sensor.meter_import_rate","name":"Import"},
        {"entity":"sensor.meter_export_rate","name":"Export"},"sensor.solaredge_power"]}""",
  )

private fun issuesGraphCard() =
  card(
    """{"type":"history-graph","title":"Open issues per repo","hours_to_show":336,
        "entities":["sensor.gh_meshcore_mobile_issues","sensor.gh_compose_ai_tools_issues",
        "sensor.gh_remotecompose_issues","sensor.gh_cadence_issues"]}""",
  )

// ——— bambu print-status ———

@Preview(name = "bambu print-status (light)", showBackground = false, widthDp = 381, heightDp = 168)
@Composable
fun BambuPrintStatus_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuPrinting, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "bambu print-status (dark)", showBackground = false, widthDp = 381, heightDp = 168)
@Composable
fun BambuPrintStatus_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuPrinting, RemoteModifier.fillMaxWidth())
  }

// ——— M3 Expressive building blocks in cards ———

/** [CardHost] under the Material 3 Expressive card style. */
@Composable
private fun ExpressiveCardHost(content: @Composable () -> Unit) =
  CapturingRemoteContentPreview(profile = androidXExperimental) {
    CompositionLocalProvider(LocalHaClock provides FixedHaClock(PreviewNow)) {
      ProvideCardRegistry(defaultRegistry()) {
        ProvideHaUberTheme(HaUberTheme.Expressive, darkTheme = false) { content() }
      }
    }
  }

/** The wavy progress ring of a printing printer, frozen at its first frame. */
@Preview(
  name = "bambu print-status (expressive)",
  showBackground = false,
  widthDp = 381,
  heightDp = 168,
)
@Composable
fun BambuPrintStatus_Expressive() = ExpressiveCardHost {
  RenderChild(bambuPrintStatusCard(), Fixtures.bambuPrinting, RemoteModifier.fillMaxWidth())
}

/** The button's chip morph: round while the light is off, squarer while it is on. */
@Preview(name = "button off (expressive)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_Expressive_Off() = ExpressiveCardHost {
  RenderChild(buttonCard(), KitchenLightOff, RemoteModifier.fillMaxWidth())
}

@Preview(name = "button on (expressive)", showBackground = false, widthDp = 187, heightDp = 91)
@Composable
fun Button_Expressive_On() = ExpressiveCardHost {
  RenderChild(buttonCard(), KitchenLightOn, RemoteModifier.fillMaxWidth())
}

@Preview(
  name = "bambu print-status idle (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 100,
)
@Composable
fun BambuPrintStatusIdle_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuIdle, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-status idle (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 100,
)
@Composable
fun BambuPrintStatusIdle_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuIdle, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-status finished (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 100,
)
@Composable
fun BambuPrintStatusFinished_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuFinished, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-status finished (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 100,
)
@Composable
fun BambuPrintStatusFinished_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuFinished, RemoteModifier.fillMaxWidth())
  }

private fun bambuPrintStatusCard() =
  card(
    """{"type":"custom:ha-bambulab-print_status-card",
        "printer":"<device-id-placeholder>","style":"full"}""",
  )

// ——— bambu print-control ———

@Preview(
  name = "bambu print-control (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 124,
)
@Composable
fun BambuPrintControl_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintControlCard(), Fixtures.bambuPrintControl, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "bambu print-control (dark)", showBackground = false, widthDp = 381, heightDp = 124)
@Composable
fun BambuPrintControl_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuPrintControlCard(), Fixtures.bambuPrintControl, RemoteModifier.fillMaxWidth())
  }

private fun bambuPrintControlCard() =
  card("""{"type":"custom:ha-bambulab-print_control-card","printer":"<device-id-placeholder>"}""")

@Preview(
  name = "bambu print-control paused (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 124,
)
@Composable
fun BambuPrintControlPaused_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(
      bambuPrintControlCard(),
      Fixtures.bambuPrintControlPaused,
      RemoteModifier.fillMaxWidth(),
    )
  }

@Preview(
  name = "bambu print-control unavailable (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 124,
)
@Composable
fun BambuPrintControlUnavailable_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(
      bambuPrintControlCard(),
      Fixtures.bambuPrintControlUnavailable,
      RemoteModifier.fillMaxWidth(),
    )
  }

@Preview(
  name = "bambu print-control unavailable (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 124,
)
@Composable
fun BambuPrintControlUnavailable_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(
      bambuPrintControlCard(),
      Fixtures.bambuPrintControlUnavailable,
      RemoteModifier.fillMaxWidth(),
    )
  }

@Preview(
  name = "bambu print-control idle (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 80,
)
@Composable
fun BambuPrintControlIdle_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintControlCard(), bambuIdleWithButtons, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-control ambiguous printer (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 110,
)
@Composable
fun BambuPrintControlAmbiguous_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintControlCard(), Fixtures.bambuTwoPrinters, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-control ambiguous printer (dark)",
  showBackground = false,
  widthDp = 381,
  heightDp = 110,
)
@Composable
fun BambuPrintControlAmbiguous_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuPrintControlCard(), Fixtures.bambuTwoPrinters, RemoteModifier.fillMaxWidth())
  }

@Preview(
  name = "bambu print-status ambiguous printer (light)",
  showBackground = false,
  widthDp = 381,
  heightDp = 110,
)
@Composable
fun BambuPrintStatusAmbiguous_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuPrintStatusCard(), Fixtures.bambuTwoPrinters, RemoteModifier.fillMaxWidth())
  }

/** The demo's idle A1 mini with its (unavailable) print buttons: nothing to control. */
private val bambuIdleWithButtons =
  HaSnapshot(
    states =
      Fixtures.bambuIdle.states +
        listOf("pause", "resume", "stop").associate { action ->
          val id = "button.a1mini_sn1_${action}_printing"
          id to EntityState(id, "unavailable")
        },
  )

// ——— bambu ams ———

@Preview(name = "bambu ams (light)", showBackground = false, widthDp = 381, heightDp = 130)
@Composable
fun BambuAms_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuAmsCard(), Fixtures.bambuAms, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "bambu ams (dark)", showBackground = false, widthDp = 381, heightDp = 130)
@Composable
fun BambuAms_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuAmsCard(), Fixtures.bambuAms, RemoteModifier.fillMaxWidth())
  }

private fun bambuAmsCard() =
  card("""{"type":"custom:ha-bambulab-ams-card","ams":"<device-id-placeholder>","style":"full"}""")

// ——— bambu spool ———

@Preview(name = "bambu spool (light)", showBackground = false, widthDp = 381, heightDp = 96)
@Composable
fun BambuSpool_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(bambuSpoolCard(), Fixtures.bambuSpool, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "bambu spool (dark)", showBackground = false, widthDp = 381, heightDp = 96)
@Composable
fun BambuSpool_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(bambuSpoolCard(), Fixtures.bambuSpool, RemoteModifier.fillMaxWidth())
  }

private fun bambuSpoolCard() =
  card("""{"type":"custom:ha-bambulab-spool-card","spool":"<spool-id-placeholder>"}""")

// ——— thermostat / humidifier / light arc dials ———

// The integration reference's width (references/thermostat), a full section-row card. Taller than
// its 238 dp: the card wraps its dial and buttons in 274 dp, where HA's fits them in 238.
@Preview(name = "thermostat (light)", showBackground = false, widthDp = 381, heightDp = 274)
@Composable
fun Thermostat_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(thermostatCard(), Fixtures.thermostat, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "thermostat (dark)", showBackground = false, widthDp = 381, heightDp = 274)
@Composable
fun Thermostat_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(thermostatCard(), Fixtures.thermostat, RemoteModifier.fillMaxWidth())
  }

private fun thermostatCard() = card("""{"type":"thermostat","entity":"climate.living_room"}""")

// The integration reference's width (references/humidifier), a full section-row card. Taller than
// its 238 dp: the card wraps its dial and buttons in 274 dp, where HA's fits them in 238.
@Preview(name = "humidifier (light)", showBackground = false, widthDp = 381, heightDp = 274)
@Composable
fun Humidifier_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(humidifierCard(), Fixtures.humidifier, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "humidifier (dark)", showBackground = false, widthDp = 381, heightDp = 274)
@Composable
fun Humidifier_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(humidifierCard(), Fixtures.humidifier, RemoteModifier.fillMaxWidth())
  }

private fun humidifierCard() = card("""{"type":"humidifier","entity":"humidifier.bedroom"}""")

@Preview(name = "light card (light)", showBackground = false, widthDp = 381, heightDp = 201)
@Composable
fun LightCard_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(lightCardConfig(), Fixtures.brightLight, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "light card (dark)", showBackground = false, widthDp = 381, heightDp = 201)
@Composable
fun LightCard_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(lightCardConfig(), Fixtures.brightLight, RemoteModifier.fillMaxWidth())
  }

private fun lightCardConfig() = card("""{"type":"light","entity":"light.kitchen"}""")

// ——— clock ———
//
// Production binds RemoteTimeDefaults.defaultTimeString so the player
// ticks the time once a minute without a re-encode. Previews install a
// FixedHaClock (LocalHaClock.isFrozen == true) via CardHost, which
// forces the converter onto its static-label path — the rendered PNG
// always shows the same time so the screenshot diff stays meaningful.

@Preview(name = "clock (light)", showBackground = false, widthDp = 200, heightDp = 100)
@Composable
fun Clock_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(clockCard(), Fixtures.mixed, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "clock (dark)", showBackground = false, widthDp = 200, heightDp = 100)
@Composable
fun Clock_Dark() =
  CardHost(HaTheme.Dark) { RenderChild(clockCard(), Fixtures.mixed, RemoteModifier.fillMaxWidth()) }

@Preview(name = "clock (seconds)", showBackground = false, widthDp = 220, heightDp = 100)
@Composable
fun Clock_Seconds() =
  CardHost(HaTheme.Light) {
    RenderChild(
      card("""{"type":"clock","clock_size":"medium","time_format":"24","show_seconds":"true"}"""),
      Fixtures.mixed,
      RemoteModifier.fillMaxWidth(),
    )
  }

@Preview(name = "clock (zone)", showBackground = false, widthDp = 220, heightDp = 100)
@Composable
fun Clock_Zone() =
  CardHost(HaTheme.Light) {
    RenderChild(
      card(
        """{"type":"clock","clock_size":"medium","time_format":"24","time_zone":"America/Los_Angeles"}""",
      ),
      Fixtures.mixed,
      RemoteModifier.fillMaxWidth(),
    )
  }

private fun clockCard() = card("""{"type":"clock","clock_size":"medium","time_format":"24"}""")

// ——— statistics-graph ———

@Preview(name = "statistics-graph (light)", showBackground = false, widthDp = 381, heightDp = 244)
@Composable
fun StatisticsGraph_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(statsGraphCard(), Fixtures.energyStatistics, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "statistics-graph (dark)", showBackground = false, widthDp = 381, heightDp = 244)
@Composable
fun StatisticsGraph_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(statsGraphCard(), Fixtures.energyStatistics, RemoteModifier.fillMaxWidth())
  }

private fun statsGraphCard() =
  card(
    """{"type":"statistics-graph","title":"Power","period":"hour","days_to_show":1,
        "stat_types":["mean"],"entities":["sensor.house_power","sensor.solar_power"]}""",
  )

@Preview(name = "statistics-graph bars (light)", widthDp = 381, heightDp = 244)
@Composable
fun StatisticsGraphBars_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(energyBarsCard(), Fixtures.meterStatistics, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "statistics-graph range (dark)", widthDp = 381, heightDp = 222)
@Composable
fun StatisticsGraphRange_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(outsideCard(), Fixtures.meterStatistics, RemoteModifier.fillMaxWidth())
  }

private fun energyBarsCard() =
  card(
    """{"type":"statistics-graph","title":"Electricity","chart_type":"bar-stack","period":"day",
        "entities":[{"entity":"sensor.grid_energy","name":"Grid"},
        {"entity":"sensor.solar_energy","name":"Solar"}]}""",
  )

private fun outsideCard() =
  card(
    """{"type":"statistics-graph","title":"Outside","period":"day",
        "entities":["sensor.outside"]}""",
  )

// ——— alarm-panel ———

@Preview(name = "alarm-panel (light)", showBackground = false, widthDp = 381, heightDp = 382)
@Composable
fun AlarmPanel_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(alarmPanelCard(), Fixtures.alarmDisarmed, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "alarm-panel (dark)", showBackground = false, widthDp = 381, heightDp = 382)
@Composable
fun AlarmPanel_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(alarmPanelCard(), Fixtures.alarmDisarmed, RemoteModifier.fillMaxWidth())
  }

private fun alarmPanelCard() =
  card(
    """{"type":"alarm-panel","entity":"alarm_control_panel.house",
        "states":["arm_away","arm_home"]}""",
  )

// ——— media-control ———

@Preview(name = "media-control (light)", showBackground = false, widthDp = 381, heightDp = 168)
@Composable
fun MediaControl_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(mediaControlCard(), Fixtures.mediaPlaying, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "media-control (dark)", showBackground = false, widthDp = 381, heightDp = 168)
@Composable
fun MediaControl_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(mediaControlCard(), Fixtures.mediaPlaying, RemoteModifier.fillMaxWidth())
  }

private fun mediaControlCard() =
  card("""{"type":"media-control","entity":"media_player.office_speaker"}""")

// ——— todo-list ———
// The integration reference's width (references/todo-list), a full section-row card, at the
// 248 dp this card wraps in; HA's, with its add-item field, is 317.

@Preview(name = "todo-list (light)", showBackground = false, widthDp = 381, heightDp = 248)
@Composable
fun TodoList_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(todoListCard(), Fixtures.shoppingList, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "todo-list (dark)", showBackground = false, widthDp = 381, heightDp = 248)
@Composable
fun TodoList_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(todoListCard(), Fixtures.shoppingList, RemoteModifier.fillMaxWidth())
  }

private fun todoListCard() =
  card("""{"type":"todo-list","entity":"todo.shopping","title":"Shopping list"}""")

// ——— calendar ———

@Preview(name = "calendar (light)", showBackground = false, widthDp = 381, heightDp = 220)
@Composable
fun Calendar_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(calendarCard(), Fixtures.calendarEvents, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "calendar (dark)", showBackground = false, widthDp = 381, heightDp = 220)
@Composable
fun Calendar_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(calendarCard(), Fixtures.calendarEvents, RemoteModifier.fillMaxWidth())
  }

private fun calendarCard() =
  card(
    """{"type":"calendar","title":"Family calendar","initial_view":"listWeek",
        "entities":["calendar.family"]}""",
  )

// ——— area ———

@Preview(name = "area (light)", showBackground = false, widthDp = 280, heightDp = 140)
@Composable
fun Area_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(areaCard(), Fixtures.livingRoomArea, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "area (dark)", showBackground = false, widthDp = 280, heightDp = 140)
@Composable
fun Area_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(areaCard(), Fixtures.livingRoomArea, RemoteModifier.fillMaxWidth())
  }

private fun areaCard() =
  card(
    """{"type":"area","name":"Living room",
        "entities":["sensor.living_room_temp","sensor.living_room_humidity",
                    "light.living_room_lamp","switch.living_room_speaker",
                    "cover.living_room_blinds"]}""",
  )

// ——— picture ———
// Default 16:9 at 320 dp. picture-glance below: a 16:9 image (214 dp at 381) over its 48 dp strip.

@Preview(name = "picture (light)", showBackground = false, widthDp = 320, heightDp = 180)
@Composable
fun Picture_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(pictureCardConfig(), Fixtures.driveway, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "picture (dark)", showBackground = false, widthDp = 320, heightDp = 180)
@Composable
fun Picture_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(pictureCardConfig(), Fixtures.driveway, RemoteModifier.fillMaxWidth())
  }

private fun pictureCardConfig() =
  card("""{"type":"picture","image":"/local/floorplan.png","name":"Floor plan"}""")

// ——— picture-glance ———

@Preview(name = "picture-glance (light)", showBackground = false, widthDp = 381, heightDp = 262)
@Composable
fun PictureGlance_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(pictureGlanceCardConfig(), Fixtures.livingRoomGlance, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "picture-glance (dark)", showBackground = false, widthDp = 381, heightDp = 262)
@Composable
fun PictureGlance_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(pictureGlanceCardConfig(), Fixtures.livingRoomGlance, RemoteModifier.fillMaxWidth())
  }

private fun pictureGlanceCardConfig() =
  card(
    """{"type":"picture-glance","title":"Living room","image":"/local/lr.png",
        "entities":["light.living_room_lamp","light.kitchen_lights",
                    "cover.living_room_blinds","switch.fan"]}""",
  )

// ——— picture-elements ———

@Preview(name = "picture-elements (light)", showBackground = false, widthDp = 381, heightDp = 180)
@Composable
fun PictureElements_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(
      pictureElementsCardConfig(),
      Fixtures.livingRoomGlance,
      RemoteModifier.fillMaxWidth(),
    )
  }

@Preview(name = "picture-elements (dark)", showBackground = false, widthDp = 381, heightDp = 180)
@Composable
fun PictureElements_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(
      pictureElementsCardConfig(),
      Fixtures.livingRoomGlance,
      RemoteModifier.fillMaxWidth(),
    )
  }

private fun pictureElementsCardConfig() =
  card(
    """{"type":"picture-elements","image":"/local/floorplan.png",
        "elements":[
          {"type":"state-icon","entity":"light.living_room_lamp",
           "style":{"left":"22%","top":"30%"}},
          {"type":"state-icon","entity":"cover.living_room_blinds",
           "style":{"left":"68%","top":"22%"}},
          {"type":"state-label","entity":"light.living_room_lamp",
           "style":{"left":"30%","top":"55%"}},
          {"type":"service-button","title":"All off",
           "tap_action":{"action":"call-service","service":"light.turn_off","target":{"entity_id":"light.living_room_lamp"}}}
        ]}""",
  )

// ——— statistic ———

@Preview(name = "statistic (light)", showBackground = false, widthDp = 240, heightDp = 110)
@Composable
fun Statistic_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(statisticCardConfig(), Fixtures.energyStatistics, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "statistic (dark)", showBackground = false, widthDp = 240, heightDp = 110)
@Composable
fun Statistic_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(statisticCardConfig(), Fixtures.energyStatistics, RemoteModifier.fillMaxWidth())
  }

private fun statisticCardConfig() =
  card("""{"type":"statistic","entity":"sensor.house_power","stat_type":"mean","period":"day"}""")

@Preview(name = "statistic meter (light)", widthDp = 381, heightDp = 106)
@Composable
fun StatisticMeter_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(meterCardConfig(), Fixtures.meterStatistics, RemoteModifier.fillMaxWidth())
  }

private fun meterCardConfig() =
  card(
    """{"type":"statistic","entity":"sensor.solar_energy","name":"Solar","stat_type":"change",
        "period":{"calendar":{"period":"month"}}}""",
  )

// ——— sensor ———

@Preview(name = "sensor (light)", showBackground = false, widthDp = 320, heightDp = 130)
@Composable
fun Sensor_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(sensorCardConfig(), Fixtures.temperatureHistory, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "sensor (dark)", showBackground = false, widthDp = 320, heightDp = 130)
@Composable
fun Sensor_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(sensorCardConfig(), Fixtures.temperatureHistory, RemoteModifier.fillMaxWidth())
  }

private fun sensorCardConfig() =
  card("""{"type":"sensor","entity":"sensor.outside_temp","hours_to_show":24}""")

// ——— entity-filter ———

@Preview(name = "entity-filter (light)", showBackground = false, widthDp = 381, heightDp = 120)
@Composable
fun EntityFilter_Light() =
  CardHost(HaTheme.Light) {
    RenderChild(entityFilterCardConfig(), Fixtures.mixed, RemoteModifier.fillMaxWidth())
  }

@Preview(name = "entity-filter (dark)", showBackground = false, widthDp = 381, heightDp = 120)
@Composable
fun EntityFilter_Dark() =
  CardHost(HaTheme.Dark) {
    RenderChild(entityFilterCardConfig(), Fixtures.mixed, RemoteModifier.fillMaxWidth())
  }

private fun entityFilterCardConfig() =
  card(
    """{"type":"entity-filter","state_filter":["on"],
        "entities":["light.kitchen","light.office_lamp","switch.coffee_maker","lock.front_door"],
        "card":{"type":"glance","title":"On now"}}""",
  )

// ——— tile, state variants via PreviewParameter ———

@Preview(name = "tile light (light)", showBackground = false, widthDp = 187, heightDp = 56)
@Composable
fun Tile_Light_States(
  @PreviewParameter(KitchenLightStatesProvider::class) param: Pair<String, HaSnapshot>,
) =
  CardHost(HaTheme.Light) {
    RenderChild(card("""{"type":"tile","entity":"light.kitchen"}"""), param.second)
  }

@Preview(name = "tile cover (light)", showBackground = false, widthDp = 187, heightDp = 56)
@Composable
fun Tile_Cover_States(
  @PreviewParameter(GarageCoverStatesProvider::class) param: Pair<String, HaSnapshot>,
) =
  CardHost(HaTheme.Light) {
    RenderChild(card("""{"type":"tile","entity":"cover.garage"}"""), param.second)
  }

@Preview(name = "tile lock (light)", showBackground = false, widthDp = 187, heightDp = 56)
@Composable
fun Tile_Lock_States(
  @PreviewParameter(FrontDoorLockStatesProvider::class) param: Pair<String, HaSnapshot>,
) =
  CardHost(HaTheme.Light) {
    RenderChild(card("""{"type":"tile","entity":"lock.front_door"}"""), param.second)
  }
