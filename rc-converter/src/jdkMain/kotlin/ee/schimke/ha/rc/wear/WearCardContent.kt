@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc.wear

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import ee.schimke.composeai.rccreation.compose.layout.RemoteBox
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxSize
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rccreation.compose.state.RemoteColor
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.BreakpointAxis
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.CardSizeMode
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.ProvideCardSizeMode
import ee.schimke.ha.rc.ProvideFixedCanvasAxis
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalHostDownloadsFonts
import ee.schimke.ha.rc.components.LocalPictureImageStrategy
import ee.schimke.ha.rc.components.LocalTemplateBindings
import ee.schimke.ha.rc.components.PictureImageStrategy
import ee.schimke.ha.rc.components.ProvideCardChrome
import ee.schimke.ha.rc.components.ProvideExpressionNames
import ee.schimke.ha.rc.components.ProvideFlowLayoutSupport
import ee.schimke.ha.rc.components.ProvideHaControlLockMode
import ee.schimke.ha.rc.components.ProvideHaUberStyle
import ee.schimke.ha.rc.components.ProvideHaUberTheme
import ee.schimke.ha.rc.components.ProvideRemoteHaTheme
import ee.schimke.ha.rc.components.RemoteHaControlLockFrame
import ee.schimke.ha.rc.components.RemoteHaTheme
import ee.schimke.ha.rc.components.TemplateBindings
import ee.schimke.ha.rc.components.wearBackground
import ee.schimke.rc.m3.LocalRcAmbientAware
import ee.schimke.rc.m3.LocalRcInteractivePlayer
import ee.schimke.rc.m3.LocalRcSpringsSupported

/**
 * The Wear palette as the card roles. Each is the `WearM3.<role>` named colour of the role it is
 * drawn from, with the given value as its default, so a host's updates to those names re-colour the
 * card. Link text reads `primary` and the unknown-state accent `onSurfaceVariant`.
 */
fun wearHaTheme(
  surfaceContainerHigh: Color,
  surfaceContainer: Color,
  background: Color,
  onSurface: Color,
  onSurfaceVariant: Color,
  primary: Color,
  primaryContainer: Color,
  outlineVariant: Color,
): RemoteHaTheme =
  RemoteHaTheme(
    cardBackground = named("surfaceContainerHigh", surfaceContainerHigh),
    dashboardBackground = named("background", background),
    sectionBackground = named("surfaceContainer", surfaceContainer),
    primaryText = named("onSurface", onSurface),
    secondaryText = named("onSurfaceVariant", onSurfaceVariant),
    linkText = named("primary", primary),
    divider = named("outlineVariant", outlineVariant),
    placeholderAccent = named("primary", primary),
    placeholderBackground = named("primaryContainer", primaryContainer),
    unknownAccent = named("onSurfaceVariant", onSurfaceVariant),
  )

private fun named(role: String, color: Color): RemoteColor =
  RemoteColor.createNamedRemoteColor("WearM3.$role", color.toArgb())

/** A widget draws no picture it hasn't been given: see [WearCardContent]. */
private val NO_PICTURES = PictureImageStrategy.Inline { null }

/**
 * A document for the watch's system widget renderer, whose spring support is unverified: a style's
 * springs encode as tweens of about the same length, with no press feedback or clock loops, and no
 * ambient flag, which the system renderer never writes. The app's own players run springs, so
 * `WearRemoteCard`'s direct captures stay outside this.
 */
@Composable
fun ForWearWidgetRenderer(content: @Composable () -> Unit) {
  CompositionLocalProvider(
    LocalRcSpringsSupported provides false,
    LocalRcInteractivePlayer provides false,
    LocalRcAmbientAware provides false,
    content = content,
  )
}

/**
 * What a widget shows inside its container: the card under the Wear theme, Fixed size mode, without
 * its own chrome.
 *
 * [controlLock] is how its controls take a touch ([HaControlLockMode]): read-only on a widget,
 * whose every tap opens the app (a slider shows its value but doesn't drag); the Wear app's list
 * locks a card with a slider behind "Slide to unlock", and its full-screen card, opened
 * deliberately, doesn't.
 */
@Composable
fun WearCardContent(
  registry: CardRegistry,
  theme: RemoteHaTheme,
  card: CardConfig?,
  snapshot: HaSnapshot,
  template: Boolean,
  cardStyle: HaUberTheme,
  controlLock: HaControlLockMode = HaControlLockMode.ReadOnly,
  // What draws the card: its converter, or a card design authored in UI Builder captured for the
  // card's key (server-owned-card-designs.md, "One source, every surface").
  // What a widget with no card draws.
  placeholder: @Composable () -> Unit = {},
  content: @Composable (RemoteModifier) -> Unit = { RenderChild(card!!, snapshot, it) },
) {
  // The watch's widget host has no image loader. A template names its slot pictures by URL, and
  // baking embeds the phone-synced bytes; a direct capture can't, so it shows the card's icon.
  CompositionLocalProvider(
    LocalTemplateBindings provides if (template) TemplateBindings() else null,
    LocalPictureImageStrategy provides
      if (template) PictureImageStrategy.DefaultAppUrl else NO_PICTURES,
  ) {
    ProvideCardRegistry(registry) {
      run {
        ProvideRemoteHaTheme(theme) {
          // The user's card style brings its instruments, type and shapes. Classic keeps the
          // watch's own palette (the WearM3 colours the widget host updates); a style with a
          // surface of its own ([wearBackground]) fills the container with it, so it brings the
          // palette its text reads on, too.
          WearCardStyle(cardStyle) {
            ProvideCardSizeMode(CardSizeMode.Fixed) {
              // The Glance Wear container already supplies its own shape + brush via
              // WearWidgetBrush, so suppress the per-card rounded clip + divider border that would
              // otherwise double up.
              //
              // Glance Wear's capture profile is fixed by AndroidX to a stable op set that rejects
              // FlowLayout (op 240). Tell HA card components to use a non-wrapping row fallback so
              // cards that lean on `RemoteFlowRow` (glance / grid / entity-filter) capture instead
              // of throwing.
              ProvideCardChrome(enabled = false) {
                ProvideFixedCanvasAxis(BreakpointAxis.Height) {
                  ProvideFlowLayoutSupport(enabled = false, compactEntities = true) {
                    if (card != null) {
                      // One card per slot document: its expressions are named in composition
                      // order, as its template's are.
                      ProvideExpressionNames {
                        ProvideHaControlLockMode(controlLock) {
                          if (controlLock == HaControlLockMode.Locked) {
                            // The lock's badge and strip overlay the card: a box to draw them in.
                            RemoteBox(modifier = RemoteModifier.fillMaxSize()) {
                              RemoteHaControlLockFrame { content(RemoteModifier.fillMaxWidth()) }
                            }
                          } else {
                            content(RemoteModifier.fillMaxWidth())
                          }
                        }
                      }
                    } else {
                      placeholder()
                    }
                  }
                }
              }
            }
          }
        }
      }
    }
  }
}

/** [cardStyle] for a widget's card: see [SlotContent]. */
@Composable
private fun WearCardStyle(cardStyle: HaUberTheme, content: @Composable () -> Unit) {
  // The watch's widget host plays with the device's own faces.
  CompositionLocalProvider(LocalHostDownloadsFonts provides false) {
    if (cardStyle.wearBackground() == null) ProvideHaUberStyle(cardStyle, darkTheme = true, content)
    else ProvideHaUberTheme(cardStyle, darkTheme = true, content)
  }
}
