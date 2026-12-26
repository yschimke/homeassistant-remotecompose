package ee.schimke.ha.designs

import ee.schimke.ha.design.DesignKey
import ee.schimke.ha.design.DesignSurface
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.adapter.AdaptedCard
import ee.schimke.ha.design.adapter.AdapterException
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

/**
 * An adapter with the hash of its file, which says which version of it a person approves. Most are
 * a home's own ([of]); [AdaptedCardDesigner.checkedIn] ship with the builder.
 */
class VersionedAdapter(val sha256: String, val adapter: CardAdapter) {
  companion object {
    /** The adapter in [bytes]. Throws [AdapterException] when it isn't one. */
    fun of(bytes: ByteArray): VersionedAdapter {
      val json =
        try {
          Json.parseToJsonElement(bytes.decodeToString()).jsonObject
        } catch (_: IllegalArgumentException) {
          throw AdapterException("the adapter", "isn't a JSON object")
        }
      return VersionedAdapter(Sha256.hex(bytes), CardAdapter.parse(json))
    }
  }
}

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
  val checkedIn: Map<String, VersionedAdapter> by lazy {
    CHECKED_IN.map { file ->
        val stream = requireNotNull(javaClass.getResourceAsStream("/card-adapters/$file")) { file }
        VersionedAdapter.of(stream.use { it.readBytes() })
      }
      .associateBy { it.adapter.cardType }
  }

  private val CHECKED_IN = listOf("houseplan-space-card.json")
}
