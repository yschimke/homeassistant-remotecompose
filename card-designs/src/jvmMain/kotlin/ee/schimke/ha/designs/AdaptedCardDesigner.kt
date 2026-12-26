package ee.schimke.ha.designs

import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.CardAdapter
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardDesignTemplates
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.cards.AdaptedCardConverter
import ee.schimke.ha.rc.cards.defaultRegistry
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ThemeStyle
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** An adapter that ships with the builder; [sha256], of its file, says which version of it. */
class CheckedInAdapter(val sha256: String, val adapter: CardAdapter)

/** Builds the design of an [AdaptedCard]: ordinary code, with no AI and nothing fetched. */
object AdaptedCardDesigner {
  init {
    JvmComposeGraphics.ensureRegistered()
  }

  /** The design as a Remote Compose document, played with [AdaptedCard.playbackCard]. */
  fun build(
    adapted: AdaptedCard,
    cardStyle: HaUberTheme = HaUberTheme.HomeAssistant,
    dark: Boolean = false,
  ): ByteArray {
    val converter = AdaptedCardConverter(adapted)
    val key =
      DesignKey(
        cardType = adapted.cardType,
        surface = DesignSurface.MobileApp,
        rcApiLevel = CardDesignTemplates.MOBILE_APP_API_LEVEL,
        shape = converter.designProperties(adapted.playbackCard(), HaSnapshot()).shape,
        theme = CardDesignTemplates.bakedTheme(ThemeStyle.entries.first(), dark, cardStyle),
      )
    return CardDesignTemplates.capture(
        CommonCaptureHost(LibraryCaptureProfile.OPERATIONS),
        key,
        defaultRegistry().apply { register(converter) },
      )
      .bytes
  }

  /** The adapters checked in, by the card type each draws. */
  val checkedIn: Map<String, CheckedInAdapter> by lazy {
    CHECKED_IN.map { file ->
        val stream = requireNotNull(javaClass.getResourceAsStream("/card-adapters/$file")) { file }
        val bytes = stream.use { it.readBytes() }
        CheckedInAdapter(
          sha256 = Sha256.hex(bytes),
          adapter = CardAdapter.parse(Json.parseToJsonElement(bytes.decodeToString()).jsonObject),
        )
      }
      .associateBy { it.adapter.cardType }
  }

  private val CHECKED_IN = listOf("houseplan-space-card.json")
}
