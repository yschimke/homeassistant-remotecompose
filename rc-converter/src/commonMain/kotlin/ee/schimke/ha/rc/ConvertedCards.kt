@file:Suppress("RestrictedApi")

package ee.schimke.ha.rc

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.CardTypes
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.cards.cardVisibilitySignature
import ee.schimke.ha.rc.components.HaControlLockMode
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.LocalHostEditsInputs
import ee.schimke.ha.rc.components.LocalPictureImageStrategy
import ee.schimke.ha.rc.components.PictureImageStrategy
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ProvideExpressionNames
import ee.schimke.ha.rc.components.ProvideHaControlLockMode
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What this platform's converter captures run in, for its own Compose player. */
@Composable expect fun rememberCaptureHost(): CaptureHost

/**
 * Cards drawn by their own converter ([CardConverter.Render]) on a host with the Compose player:
 * how a card that no design draws still looks as it does in the Android app, whose dashboard does
 * the same through `CachedCardPreview`.
 */
object ConvertedCards {
  /**
   * What decides a converted card's document. Values a document binds aren't in it, so the document
   * lasts while only they change; [data] is the content the converter bakes ([cardDataSignature]),
   * null when it bakes none. [controlLock] is how its controls take a touch.
   */
  data class Key(
    val card: CardConfig,
    val style: ThemeStyle,
    val dark: Boolean,
    val cardStyle: String,
    val data: String?,
    val controlLock: HaControlLockMode,
    private val entities: List<List<String?>>,
    private val icons: String?,
    private val visibility: String?,
    private val pictures: String,
    private val clock: CardSnapshotBindings?,
  )

  /**
   * What a converter bakes of an entity that its values don't cover: the name, and what picks its
   * glyph, colour and scale. With whether the entity is there at all, since a dashboard can draw
   * before its states arrive.
   */
  private val BAKED_ATTRIBUTES =
    listOf("friendly_name", "icon", "device_class", "unit_of_measurement")

  /**
   * Whether [card] bakes something that moves with the clock and no entity: the clock card's date
   * line and zone offset. Its host takes a new [key] now and then, which changes only with those.
   */
  fun followsClock(card: CardConfig): Boolean = card.type == CardTypes.CLOCK

  fun key(
    card: CardConfig,
    snapshot: HaSnapshot,
    style: ThemeStyle,
    dark: Boolean,
    cardStyle: HaUberTheme,
    registry: CardRegistry,
    clock: HaClock = SystemHaClock,
    controlLock: HaControlLockMode = HaControlLockMode.Off,
  ): Key =
    Key(
      card,
      style,
      dark,
      cardStyle.id,
      registry.cardDataSignature(card, snapshot),
      controlLock,
      cardEntityIds(card).map { id ->
        val attributes = snapshot.states[id]?.attributes
        listOf(id, (attributes != null).toString()) +
          BAKED_ATTRIBUTES.map { (attributes?.get(it) as? JsonPrimitive)?.contentOrNull }
      },
      cardIconSignature(card, snapshot),
      cardVisibilitySignature(card, snapshot),
      cardPictureSignature(card, snapshot),
      if (followsClock(card)) registry.get(card.type)?.designBindings(card, snapshot, clock)
      else null,
    )

  /**
   * The values to push to [key]'s document for [snapshot]. None for a card that bakes its content:
   * a raw value would replace the text it formatted.
   */
  fun bindings(key: Key, snapshot: HaSnapshot): CardSnapshotBindings =
    cardSnapshotBindings(if (key.data == null) cardEntityIds(key.card) else emptySet(), snapshot)

  /**
   * [key]'s document, captured from [snapshot] at the player's density. With [hostColors] its
   * palette is written as named colours ([ProvideCardStyle]), for a player that has its own.
   */
  suspend fun capture(
    host: CaptureHost,
    key: Key,
    snapshot: HaSnapshot,
    registry: CardRegistry,
    hostColors: Boolean = false,
    /** How the document carries its pictures. A player that can't fetch one needs them inline. */
    pictures: PictureImageStrategy = PictureImageStrategy.DefaultAppUrl,
    /** For a player that can't edit in the card: input helpers are plain rows, edited by a tap. */
    hostEditsInputs: Boolean = false,
  ): ByteArray {
    val cardStyle = HaUberTheme.byId(key.cardStyle)
    val palette = cardStyle.cardPalette(key.style, key.dark)
    return captureTemplateDocument(host, CardDesignTemplates.TEMPLATE_DISPLAY) {
      ProvideExpressionNames {
        ProvideCardRegistry(registry) {
          ProvideCardStyle(cardStyle, palette, key.dark, hostColors) {
            CompositionLocalProvider(
              LocalPictureImageStrategy provides pictures,
              LocalHostEditsInputs provides hostEditsInputs,
            ) {
              ProvideHaControlLockMode(key.controlLock) {
                RenderChild(key.card, snapshot, RemoteModifier.fillMaxWidth())
              }
            }
          }
        }
      }
    }
  }
}
