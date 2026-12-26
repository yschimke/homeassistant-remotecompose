@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.dashboard

import androidx.compose.remote.player.core.platform.BitmapLoader
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardHome
import ee.schimke.ha.client.customcards.CustomCards
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CachedCardPreview
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.LocalHaActionDispatcher
import ee.schimke.ha.rc.NoOpHaActionDispatcher
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.SessionConnectionStatus
import ee.schimke.terrazzo.core.session.terrazzo
import kotlinx.coroutines.flow.map

/**
 * The home's own designs of custom cards no converter draws ([CustomCards]); null draws such a card
 * as its entities or a placeholder.
 */
val LocalCustomCards = staticCompositionLocalOf<CustomCards?> { null }

/** Whether a custom card offers a design that isn't approved yet: only on the dashboard itself. */
val LocalCustomCardOffers = compositionLocalOf { false }

/**
 * [LocalCustomCards] of [session]'s home, for [content]; none for a session that can't have any.
 */
@Composable
internal fun ProvideCustomCards(session: HaSession, content: @Composable () -> Unit) {
  val cache = LocalTerrazzoGraph.current.offlineCache
  val cards =
    remember(session) {
      session.terrazzo?.let { home ->
        CustomCards(
          object : CustomCardHome {
            override val connected =
              session.connectionStatus.map { it == SessionConnectionStatus.Connected }

            override suspend fun design(card: CardConfig, dark: Boolean, held: CustomCardDesign?) =
              home.customCard(card, dark, held)

            override suspend fun write(card: CardConfig) = home.writeCustomCard(card)

            override suspend fun writing(cardType: String) = home.customCardWriting(cardType)

            override suspend fun choose(fingerprint: String, designId: String?) =
              home.setSharedDesignSelection(fingerprint, designId)
          },
          cache.customCards(session.baseUrl),
        )
      }
    }
  CompositionLocalProvider(LocalCustomCards provides cards, content = content)
}

/**
 * [design] drawn from [snapshot], as a design server's design of a card is played: its taps run the
 * home's own actions through the dashboard's dispatcher, locked controls refused alike.
 */
@Composable
internal fun AdaptedCard(
  design: CustomCardDesign,
  snapshot: HaSnapshot,
  bitmapLoader: BitmapLoader,
  /** What to draw when [design]'s document can't be read. */
  fallback: @Composable () -> Unit = {},
) {
  val density = LocalDensity.current.density
  val fontScale = LocalConfiguration.current.fontScale
  val template =
    remember(design, density, fontScale) {
      runCatching {
        CardDesignTemplates.playback(
          design.playback,
          CardDesignTemplates.forDisplay(design.document(), density, fontScale),
        )
      }
        .getOrNull()
    }
  if (template == null) {
    fallback()
    return
  }
  CachedCardPreview(
    cacheKey = design.sha256,
    profile = androidXExperimentalWrap,
    card = design.playback,
    snapshot = snapshot,
    bitmapLoader = bitmapLoader,
    template = template,
  ) {}
}

/** [AdaptedCard] whose taps do nothing, for a design that isn't approved yet. */
@Composable
internal fun AdaptedCardSample(
  design: CustomCardDesign,
  snapshot: HaSnapshot,
  bitmapLoader: BitmapLoader,
) {
  CompositionLocalProvider(LocalHaActionDispatcher provides NoOpHaActionDispatcher) {
    AdaptedCard(design, snapshot, bitmapLoader)
  }
}
