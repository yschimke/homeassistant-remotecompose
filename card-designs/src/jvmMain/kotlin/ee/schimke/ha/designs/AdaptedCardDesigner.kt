package ee.schimke.ha.designs

import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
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

  /** The adapter checked in for [cardType] (`custom:<name>`), or null. */
  fun checkedInAdapter(cardType: String): CardAdapter? =
    CHECKED_IN[cardType]?.let { file ->
      val stream = requireNotNull(javaClass.getResourceAsStream("/card-adapters/$file")) { file }
      CardAdapter.parse(
        Json.parseToJsonElement(stream.use { it.readBytes() }.decodeToString()).jsonObject,
      )
    }

  private val CHECKED_IN = mapOf("custom:houseplan-space-card" to "houseplan-space-card.json")
}
