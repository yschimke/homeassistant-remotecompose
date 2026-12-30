package ee.schimke.ha.design

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Card design server — wire model shared by the template builder, the client repository and any
 * server that hosts the files. See `docs/architecture/card-design-server.md`.
 *
 * A *design* is a RemoteCompose document with named bindings but no Home Assistant values. The
 * server only ever knows designs and binding names, never a user's entities.
 *
 * **Spike status.** This is the first end-to-end slice: one card type (`tile`), designs keyed by a
 * baked theme (the `theme.*` colour bindings are spike S2), no signature check beyond what
 * [DesignManifest.signature] reserves, and no inbuilt designs bundled in the app. The client is off
 * unless a design server URL is configured.
 */

/** Which kind of host a design is built for. Wire names are stable; do not localise. */
@Serializable
enum class DesignSurface(val wire: String) {
  @SerialName("mobile-app") MobileApp("mobile-app"),
  @SerialName("launcher") Launcher("launcher"),
  @SerialName("wear-widget") WearWidget("wear-widget"),
  @SerialName("wear-app") WearApp("wear-app"),
}

/**
 * Everything that picks one design document. Two cards that resolve to equal keys can share bytes.
 *
 * @property shape the card's generation properties ([DesignProperties.shape]). Never a value.
 * @property theme how colours are resolved. Classic cards are baked in an app palette
 *   (`baked:<ThemeStyle>:<light|dark>`); a card style with its own palette is `style:<id>:<mode>`
 *   ([styledTheme]), since the app palette doesn't change it. `host` is reserved for designs whose
 *   colours come from `theme.*` bindings, `ColorTheme` or `WearM3`.
 * @property container which Glance Wear widget container a `wear-widget` design fills ([WEAR_SMALL]
 *   or [WEAR_LARGE]), null on every other surface. The container draws the widget's shape and
 *   background into the document, so a Wear design is made per container: its card's design
 *   ([forWearWidget]) without the card's own surface.
 * @property widthDp the width in dp the design is played at, when its player knows it (a wall
 *   panel's screen: `POST /api/cards/resolve` with a `player` width). A layout that depends on its
 *   width (a grid's columns) is then chosen when the design is captured, not at playback. Null for
 *   a design that plays at any width, as every library design does; a key without one encodes as it
 *   did before the field, so its id is unchanged.
 */
@Serializable
data class DesignKey(
  val cardType: String,
  val variant: String = DEFAULT_VARIANT,
  val surface: DesignSurface,
  val rcApiLevel: Int,
  val shape: String,
  val theme: String,
  val schema: Int = BINDING_SCHEMA_VERSION,
  val container: String? = null,
  val widthDp: Int? = null,
) {
  /**
   * Whether a design published under this key draws a card keyed [card]: the same key but for its
   * variant, which doesn't split a design, with this key's shape [DesignProperties.accepts]ing the
   * card's (a property published as [DesignProperties.ANY] matches any value).
   */
  fun accepts(card: DesignKey): Boolean =
    copy(variant = DEFAULT_VARIANT, shape = "") ==
      card.copy(variant = DEFAULT_VARIANT, shape = "") &&
      (shape == card.shape ||
        DesignProperties.parse(shape).accepts(DesignProperties.parse(card.shape)))

  /**
   * [accepts], whatever glyph the entity's state gives the card ([DesignProperties.STATE_ICON]): a
   * design published while a garage door was closed (`garage`) draws the same door `opening`
   * (`arrow-up-box`) or open (`garage-open`).
   */
  fun acceptsInAnyState(card: DesignKey): Boolean =
    copy(shape = DesignProperties.parse(shape).anyOf(DesignProperties.STATE_ICON).shape)
      .accepts(card)

  /**
   * [acceptsInAnyState], whatever card style or app palette the card is in, in the same light or
   * dark mode: how a card draws a design it names that was never made in its style.
   */
  fun acceptsInAnyStyle(card: DesignKey): Boolean =
    theme.split(':').getOrNull(2) == card.theme.split(':').getOrNull(2) &&
      copy(theme = card.theme).acceptsInAnyState(card)

  /** This design's Wear widget design for [container]: the same card, variant and theme. */
  fun forWearWidget(container: String): DesignKey =
    copy(surface = DesignSurface.WearWidget, container = container)

  /**
   * The card style (uber theme id) this design is drawn in: the `style` tag. [CLASSIC_STYLE] for a
   * design baked in an app palette. A legacy `baked:<palette>:<mode>:<id>` theme names it last.
   */
  val cardStyle: String
    get() {
      val parts = theme.split(':')
      return when {
        parts.size == 3 && parts[0] == STYLED -> parts[1]
        parts.size == 4 && parts[0] == BAKED -> parts[3]
        else -> CLASSIC_STYLE
      }
    }

  companion object {
    const val DEFAULT_VARIANT: String = "default"
    const val BINDING_SCHEMA_VERSION: Int = 1

    /** The Small Glance Wear widget container: a [container]. */
    const val WEAR_SMALL: String = "small"

    /** The Large Glance Wear widget container: a [container]. */
    const val WEAR_LARGE: String = "large"

    /** Every Wear widget container a design is made for. */
    val WEAR_CONTAINERS: List<String> = listOf(WEAR_SMALL, WEAR_LARGE)

    /** The card style of every design baked in an app palette. */
    const val CLASSIC_STYLE: String = "classic"

    private const val BAKED = "baked"
    private const val STYLED = "style"

    fun bakedTheme(style: String, dark: Boolean): String =
      "$BAKED:$style:${if (dark) "dark" else "light"}"

    /** The theme of a design in card style [cardStyle], which brings its own palette. */
    fun styledTheme(cardStyle: String, dark: Boolean): String =
      "$STYLED:$cardStyle:${if (dark) "dark" else "light"}"
  }
}

/**
 * A design by key, as the design server answers `POST <base>/generate` with a [DesignKey]: the
 * library's design for the key, or one the server captured on request ([generated]). Its blob is
 * served beside the library's ([DesignManifest.blobPath]).
 */
@Serializable
data class GeneratedDesign(
  val sha256: String,
  /** Where its `.rc` is served, from the server's root. */
  val blob: String,
  val key: DesignKey,
  /** Slot count the template binds (`<domain>.s0` … `<domain>.s<n-1>`). */
  val slots: Int,
  /** True when captured on request rather than taken from the library. */
  val generated: Boolean,
)

/** One design in a [DesignManifest]: its key, and the content-addressed blob that holds it. */
@Serializable
data class DesignEntry(
  val key: DesignKey,
  val sha256: String,
  val bytes: Int,
  /** Slot count the template binds (`<domain>.s0` … `<domain>.s<n-1>`). */
  val slots: Int,
  val revoked: Boolean = false,
  /**
   * Who made the design: [BUILTIN_AUTHOR] for the library generated from the app's own converters,
   * a person's id (`github:<login>`) for one published from UI Builder. The `author` tag.
   */
  val author: String = BUILTIN_AUTHOR,
  /**
   * The devices this design is made for (a boiler's flow temperature), or null for a generic
   * design. A client prefers the most specific matching design for a card's entity's device over
   * the generic one with the same [key]; see [DeviceMatch.pick].
   */
  val device: DeviceMatch? = null,
  /**
   * The design this entry is one key of: one id names one design across every key it covers (its
   * themes, surfaces, shapes, variants and devices), so a client can store a choice of design and
   * find it again in a later manifest. [libraryDesignId] for the library, [userDesignId] for a
   * person's published UI Builder design. Null in a manifest written before ids existed; see
   * [stableDesignId].
   */
  val designId: String? = null,
  /** What a picker calls the design ([LIBRARY_TITLE], or its UI Builder title); null for none. */
  val title: String? = null,
) {
  /**
   * [designId], or for a library entry from a manifest written before ids existed the id the
   * library gives it now ([libraryDesignId]); null for any other entry without one, which can't be
   * chosen by id.
   */
  val stableDesignId: String?
    get() = designId ?: libraryDesignId(key.cardType).takeIf { author == BUILTIN_AUTHOR }

  companion object {
    const val BUILTIN_AUTHOR: String = "terrazzo"

    /** What a picker calls the library's own design for a card type. */
    const val LIBRARY_TITLE: String = "Built-in"

    /** The id of the library's design for [cardType]: every key of that card type. */
    fun libraryDesignId(cardType: String): String = "library:$cardType"

    /** The id of a person's design published from UI Builder design [uiBuilderDesignId]. */
    fun userDesignId(uiBuilderDesignId: String): String = "user:$uiBuilderDesignId"
  }
}

/**
 * The index a client fetches. Blobs live at `blobs/<sha256>.rc` next to it and never change.
 *
 * @property serial monotonic release number. A client rejects a manifest with a lower serial than
 *   one it already accepted, so a host can't replay an old manifest to hide a revocation.
 * @property expiresAtEpochMs after this, the manifest no longer counts as a successful refresh.
 * @property signature reserved for the Ed25519 signature over the manifest body. The spike accepts
 *   unsigned manifests only when the client is configured with `allowUnsigned`.
 */
@Serializable
data class DesignManifest(
  val schema: Int = 1,
  val serial: Long,
  val generatedAtEpochMs: Long,
  val expiresAtEpochMs: Long,
  val ttlSeconds: Long = DEFAULT_TTL_SECONDS,
  val minClient: Int = 0,
  val designs: List<DesignEntry>,
  val signature: String? = null,
  /**
   * Signed-in owner's live UI Builder designs whose latest revision could not be published, keyed
   * by `designId` (`user:<id>`) to the server's reason. Empty for anonymous manifests and when
   * every live design published cleanly.
   */
  val refusals: Map<String, String> = emptyMap(),
) {
  companion object {
    const val DEFAULT_TTL_SECONDS: Long = 24 * 60 * 60

    fun blobPath(sha256: String): String = "blobs/$sha256.rc"
  }
}
