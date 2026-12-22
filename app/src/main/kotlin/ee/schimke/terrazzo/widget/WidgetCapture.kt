package ee.schimke.terrazzo.widget

import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.encodeHaAction
import ee.schimke.ha.rc.platformWidgetDocument
import ee.schimke.terrazzo.capture.SessionCaptures
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import ee.schimke.terrazzo.core.capture.CardLook
import ee.schimke.terrazzo.core.capture.SessionRecorder
import ee.schimke.terrazzo.dashboard.CardDesigns
import kotlinx.serialization.json.Json

/** Reports each document an installed launcher widget is given to the running session capture. */
internal class WidgetCapture(
  private val recorder: SessionRecorder,
  private val widgetId: Int,
  private val card: CardConfig,
  private val snapshot: HaSnapshot,
  private val look: CardLook,
  private val android16Wire: Boolean,
  private val named: WidgetNamedDesigns.Result,
  private val installed: CardDesigns?,
  private val designVariant: String?,
) {
  /** [bytes], as the launcher is about to get them, with what each of its [actions] does. */
  fun drawn(bytes: ByteArray, source: String, actions: Map<Int, HaAction>) {
    val designId =
      when (named) {
        is WidgetNamedDesigns.Result.Drawn -> named.designId
        is WidgetNamedDesigns.Result.Fallback -> named.designId
        WidgetNamedDesigns.Result.NotNamed -> null
      }
    val designs = SessionCaptures.designs(designId, installed)
    recorder.card(
      slot = SessionCaptures.slot(CaptureSurfaces.WIDGET, card, widgetId),
      surface = CaptureSurfaces.WIDGET,
      card = card,
      entities = SessionCaptures.entities(card, snapshot),
      snapshot = snapshot,
      document = platformWidgetDocument(bytes, android16Wire),
      source = source,
      look = look.copy(designStyle = installed?.loadedFor?.style?.name.orEmpty()),
      // A launcher document has its values baked in: a new state is a new document.
      bindings = false,
      designId = designId,
      designVariant = designVariant,
      designs = designs,
      shared = SessionCaptures.sharedEntities(designs.map { it.bytes }),
      fallback = (named as? WidgetNamedDesigns.Result.Fallback)?.reason,
      actions = actions.mapValues { Json.parseToJsonElement(encodeHaAction(it.value)) },
    )
  }
}
