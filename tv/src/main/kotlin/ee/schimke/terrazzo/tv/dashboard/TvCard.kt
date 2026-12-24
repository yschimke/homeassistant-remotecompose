package ee.schimke.terrazzo.tv.dashboard

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.model.JinjaTemplate
import ee.schimke.ha.model.TemplateBindings
import ee.schimke.ha.rc.CachedCardPreview
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.LocalCardCaptureEpoch
import ee.schimke.ha.rc.LocalHaActionDispatcher
import ee.schimke.ha.rc.NoOpHaActionDispatcher
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.StablePictures
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardIconSignature
import ee.schimke.ha.rc.cards.cardVisibilitySignature
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.cardPalette
import ee.schimke.ha.rc.image.CoilBitmapLoader
import ee.schimke.ha.rc.relativeTimeTickFor
import ee.schimke.terrazzo.tv.TvApplication
import ee.schimke.terrazzo.tv.ui.LocalTvDesign
import ee.schimke.terrazzo.tv.ui.focusRing

/**
 * One of Home Assistant's cards on the TV. The remote stops on the card as a whole, not on the
 * controls drawn inside it, and OK is [onClick]: a card made for touch has parts too small to steer
 * to, and a press meant to look at a card must not switch anything. A heading isn't stopped on.
 */
@Composable
fun TvCard(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: CardRegistry,
  baseUrl: String,
  modifier: Modifier = Modifier,
  onClick: (() -> Unit)?,
) {
  if (onClick == null || (card.type == "heading" && "tap_action" !in card.raw)) {
    CardPicture(card, snapshot, registry, baseUrl, modifier)
    return
  }
  val shape = RoundedCornerShape(LocalTvDesign.current.cardStyle.shape.cornerDp.dp)
  Surface(
    onClick = onClick,
    // Named for what is on it: the picture inside says the rest.
    modifier =
      modifier.semantics { contentDescription = cardTitle(card, snapshot) ?: "${card.type} card" },
    shape = ClickableSurfaceDefaults.shape(shape),
    colors =
      ClickableSurfaceDefaults.colors(
        containerColor = Color.Transparent,
        focusedContainerColor = Color.Transparent,
        pressedContainerColor = Color.Transparent,
      ),
    scale = ClickableSurfaceDefaults.scale(focusedScale = 1f),
    border = ClickableSurfaceDefaults.border(focusedBorder = focusRing()),
  ) {
    CardPicture(card, snapshot, registry, baseUrl, Modifier)
  }
}

/** [card] drawn as the phone's dashboard draws it, with live values and no controls of its own. */
@Composable
fun CardPicture(
  card: CardConfig,
  snapshot: HaSnapshot,
  registry: CardRegistry,
  baseUrl: String,
  modifier: Modifier = Modifier,
) {
  val design = LocalTvDesign.current
  val context = LocalContext.current
  val palette = remember(design) { design.cardStyle.cardPalette(design.palette, DARK) }
  val epoch = LocalCardCaptureEpoch.current
  val templates =
    remember(card, snapshot) {
      TemplateBindings.cardTemplates(card).associate {
        it.key to JinjaTemplate.render(it.template, snapshot)
      }
    }
  val entities = remember(card) { cardEntityIds(card) }
  val tick = relativeTimeTickFor(entities, snapshot)
  // What is drawn into the card's document rather than bound to it: a change makes a new one
  // (docs/architecture/live-card-updates.md). Everything else arrives by name.
  val data = remember(card, snapshot, tick) { registry.cardDataSignature(card, snapshot) }
  val icons = remember(card, snapshot) { cardIconSignature(card, snapshot) }
  val visibility = remember(card, snapshot) { cardVisibilitySignature(card, snapshot) }
  val key =
    remember(card, design, epoch, templates, data, icons, visibility) {
      TvCardKey(card, design.id, epoch, templates, data, icons, visibility)
    }
  val images = remember(context) { (context.applicationContext as? TvApplication)?.graph?.images }
  val bitmaps =
    remember(context, baseUrl, images) {
      if (images == null) CoilBitmapLoader(context.applicationContext, baseUrl = baseUrl)
      else CoilBitmapLoader(context.applicationContext, imageLoader = images, baseUrl = baseUrl)
    }
  Box(
    modifier
      .fillMaxWidth()
      // The remote never lands inside a card.
      .focusProperties { onEnter = { cancelFocusChange() } }
      .focusGroup(),
  ) {
    CompositionLocalProvider(LocalHaActionDispatcher provides NoOpHaActionDispatcher) {
      CachedCardPreview(
        cacheKey = key,
        profile = androidXExperimentalWrap,
        card = card,
        snapshot = snapshot,
        liveBindings = data == null,
        bitmapLoader = bitmaps,
        stablePictures = true,
      ) {
        ProvideCardRegistry(registry) {
          ProvideCardStyle(design.cardStyle, palette, DARK) {
            RenderChild(
              card,
              StablePictures.snapshot(card, snapshot),
              RemoteModifier.fillMaxWidth(),
            )
          }
        }
      }
    }
  }
}

internal data class TvCardKey(
  val card: CardConfig,
  val design: String,
  val epoch: Long,
  val templates: Map<String, String?>,
  val data: Any?,
  val icons: Any?,
  val visibility: Any?,
)

/** A TV is a dark room's screen. */
private const val DARK = true
