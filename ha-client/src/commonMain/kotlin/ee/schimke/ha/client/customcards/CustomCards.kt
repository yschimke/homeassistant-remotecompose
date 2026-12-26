package ee.schimke.ha.client.customcards

import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import kotlin.io.encoding.Base64
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull

/**
 * A design this home's Card Designs add-on made for one custom card Terrazzo has no drawing for
 * (`terrazzo/custom_cards/build`, docs/architecture/card-adapters.md).
 *
 * [design] draws nothing of its own accord: it is values-free, and [playback], the entities it
 * follows and what a tap on each does, comes from the home. [id] names the adapter that drew it, so
 * a design keeps its [id] while the home's own data changes, and an approval of it holds.
 */
@Serializable
data class CustomCardDesign(
  val id: String,
  val sha256: String,
  val playback: CardConfig,
  /** What the adapter doesn't draw, in its own words, with how many of each. */
  val leftOut: Map<String, Int> = emptyMap(),
  /** The document, in Base64. */
  val design: String,
) {
  /** The document's bytes. */
  fun document(): ByteArray = Base64.decode(design)
}

/** Whether [designId] is a home-made design of a custom card, which no design server has. */
fun isCustomCardDesignId(designId: String): Boolean = designId.startsWith(DESIGN_ID_PREFIX)

private const val DESIGN_ID_PREFIX = "custom-card:"

/**
 * `terrazzo/custom_cards/build`'s [answer] as a design: null when the home draws no such card. The
 * document is left out of an answer about the one in [held], which it is then read from. An answer
 * that isn't whole fails, as does a document that isn't the one it names.
 */
internal fun customCardDesignOf(answer: JsonObject, held: CustomCardDesign?): CustomCardDesign? {
  fun text(key: String) =
    requireNotNull((answer[key] as? JsonPrimitive)?.contentOrNull) { "The design has no $key" }
  if (text("available") != "true") return null
  val sha256 = text("sha256")
  val playback = requireNotNull(answer["playback"] as? JsonObject) { "The design has no playback" }
  val document =
    if ("design" in answer) text("design")
    else
      requireNotNull(held?.takeIf { it.sha256 == sha256 }) { "The design has no document" }.design
  val design =
    CustomCardDesign(
      id = text("design_id"),
      sha256 = sha256,
      playback =
        CardConfig(
          requireNotNull((playback["type"] as? JsonPrimitive)?.contentOrNull) {
            "The design plays no card"
          },
          playback,
        ),
      leftOut =
        (answer["left_out"] as? JsonObject)
          .orEmpty()
          .mapNotNull { (name, count) ->
            (count as? JsonPrimitive)?.intOrNull?.let { name to it }
          }
          .toMap(),
      design = document,
    )
  require(isCustomCardDesignId(design.id)) { "The design has another kind's id" }
  require(Sha256.hex(design.document()) == sha256) { "The design isn't the one it names" }
  return design
}

/**
 * A home's answer about one custom card: its [design], or null when it has none, and whether it
 * [canWrite] one, or another in place of one it wrote.
 */
data class CustomCardAnswer(val design: CustomCardDesign?, val canWrite: Boolean = false)

internal fun customCardAnswerOf(answer: JsonObject, held: CustomCardDesign?) =
  CustomCardAnswer(
    customCardDesignOf(answer, held),
    canWrite = (answer["can_write"] as? JsonPrimitive)?.contentOrNull == "true",
  )

/** The home's AI working out how to draw a type of custom card (`terrazzo/custom_cards/write`). */
sealed interface CustomCardWriting {
  /** It can be asked to. */
  data object Possible : CustomCardWriting

  /** It is at [step], in words for the person. */
  data class Working(val step: String?) : CustomCardWriting

  /** It gave up, or couldn't start: [reason] in words for the person, when the home gave one. */
  data class Failed(val reason: String?) : CustomCardWriting
}

/** The answer of `write` and of `writing`. */
internal fun customCardWritingOf(answer: JsonObject): CustomCardWriting {
  fun text(key: String) = (answer[key] as? JsonPrimitive)?.contentOrNull
  return when (text("state")) {
    "writing" -> CustomCardWriting.Working(text("step"))
    "failed" -> CustomCardWriting.Failed(text("error"))
    // Never asked, or done: its design is the home's answer about the card.
    else -> CustomCardWriting.Possible
  }
}

/** What [CustomCards] asks of a home. */
interface CustomCardHome {
  /** Whether the home can be asked now; it is asked again each time it can. */
  val connected: Flow<Boolean>

  /** The home's answer about [card]; [held] is its design already here. */
  suspend fun design(card: CardConfig, dark: Boolean, held: CustomCardDesign?): CustomCardAnswer

  /** Has the home's AI work out how to draw [card], which spends the AI provider's credit. */
  suspend fun write(card: CardConfig): CustomCardWriting

  /** How [write] goes for the cards of [cardType]. */
  suspend fun writing(cardType: String): CustomCardWriting

  /** Records the person's choice of [designId] for the card with [fingerprint], null for none. */
  suspend fun choose(fingerprint: String, designId: String?)
}

/** Keeps the designs a person approved between runs. It holds the home's names and entity ids. */
interface CustomCardStore {
  fun get(key: String): CustomCardDesign?

  /** Keeps [design] under [key], or forgets the one there when null. */
  fun put(key: String, design: CustomCardDesign?)

  /** Forgets every design but those that [ids] name by their key. */
  fun keepOnly(ids: Map<String, String>)
}

/** What a dashboard shows for a custom card no converter draws. */
sealed interface CustomCardView {
  /** What it always showed: the card's entities, or a placeholder. */
  data object Plain : CustomCardView

  /** As [Plain], and [design] can be previewed. */
  data class Offered(val design: CustomCardDesign) : CustomCardView

  /**
   * The design the person approved. [newer] is one of another adapter that they haven't: a Card
   * Designs update may draw the card differently, which is theirs to accept.
   */
  data class Approved(val design: CustomCardDesign, val newer: CustomCardDesign? = null) :
    CustomCardView
}

/**
 * The custom cards of one home and one person that no converter draws. A design is only offered
 * until the person approves it, which is their choice of its id for the card, shared across their
 * devices ([readSelections]).
 */
class CustomCards(private val home: CustomCardHome, private val store: CustomCardStore? = null) {
  /** [designs] are from this home now; [kept] are the approved ones, of this run or an earlier. */
  data class State(
    val selections: Map<String, String>? = null,
    val designs: Map<String, CustomCardDesign> = emptyMap(),
    val kept: Map<String, CustomCardDesign?> = emptyMap(),
    /** By card type; none for a type the home can't have drawn. */
    val writing: Map<String, CustomCardWriting> = emptyMap(),
  )

  private val _state = MutableStateFlow(State())
  val state: StateFlow<State> = _state.asStateFlow()

  /** Counts [write]s, for whoever follows a card to look again at once. */
  private val writes = MutableStateFlow(0)

  /** A choice being saved and the choices being read don't overlap, so no read undoes one. */
  private val choices = Mutex()

  /**
   * Reads the person's choices, by card fingerprint, as the home has them now. A null answer (the
   * home can't say) leaves them as they were.
   */
  suspend fun <T : Map<String, String>?> readSelections(read: suspend () -> T): T =
    choices.withLock {
      val now = read()
      if (now != null) {
        val before = _state.value.selections
        _state.update { it.copy(selections = now) }
        if (now != before) reconcile(now)
      }
      now
    }

  /**
   * What to show for [card] in [state]. A design kept from an earlier run shows until the home is
   * heard from: from then on, only while the person's choice for the card still stands.
   */
  fun view(state: State, card: CardConfig, dark: Boolean): CustomCardView {
    val key = key(card, dark)
    val chosen = state.selections?.get(cardFingerprint(card))
    val design = state.designs[key]
    val kept = state.kept[key]
    return when {
      design != null && design.id == chosen -> CustomCardView.Approved(design)
      kept != null && state.selections == null -> CustomCardView.Approved(kept)
      kept != null && kept.id == chosen -> CustomCardView.Approved(kept, newer = design)
      design != null && state.selections != null -> CustomCardView.Offered(design)
      else -> CustomCardView.Plain
    }
  }

  /** Whether [card] is drawn with a design the person approved. */
  fun approves(card: CardConfig): Boolean =
    listOf(false, true).any { view(_state.value, card, it) is CustomCardView.Approved }

  /** Reads what an earlier run kept for [card], once, so that its first frame is drawn with it. */
  fun restore(card: CardConfig, dark: Boolean) = restore(key(card, dark))

  private fun restore(key: String) {
    val store = store ?: return
    if (key in _state.value.kept) return
    val kept = runCatching { store.get(key) }.getOrNull()
    _state.update { it.copy(kept = it.kept + (key to kept)) }
  }

  /** Keeps [card]'s design as the home has it for as long as it is collected (a card on screen). */
  suspend fun follow(card: CardConfig, dark: Boolean) {
    combine(home.connected, writes, ::Pair).distinctUntilChanged().collectLatest { (connected, _) ->
      while (connected) {
        val asked =
          try {
            refresh(card, dark)
            true
          } catch (e: CancellationException) {
            throw e
          } catch (_: Exception) {
            // It couldn't be asked, or build it, just now: what is shown stays.
            false
          }
        val working = _state.value.writing[card.type] is CustomCardWriting.Working
        delay(if (working) WATCH else if (asked) CHECK_AGAIN else TRY_AGAIN)
      }
    }
  }

  /** Asks the home for [card]'s design once. */
  suspend fun refresh(card: CardConfig, dark: Boolean) {
    val key = key(card, dark)
    val held = _state.value.run { designs[key] ?: kept[key] }
    // How the writing goes is read first, so that one that ends now has its design in the answer.
    var writing = _state.value.writing[card.type]?.let { home.writing(card.type) }
    val (design, canWrite) = home.design(card, dark, held)
    if (canWrite && writing == null) writing = home.writing(card.type)
    // The one here may be approved by now, and then it outlives the one replacing it.
    keep(card, dark)
    _state.update {
      it.copy(
        designs = if (design == null) it.designs - key else it.designs + (key to design),
        writing =
          if (canWrite && writing != null) it.writing + (card.type to writing)
          else it.writing - card.type,
      )
    }
    keep(card, dark)
  }

  /**
   * Has the home work out how to draw [card]. Its design, once there is one, is offered as any is.
   */
  suspend fun write(card: CardConfig) {
    val writing =
      try {
        home.write(card)
      } catch (e: CancellationException) {
        throw e
      } catch (_: Exception) {
        CustomCardWriting.Failed(null)
      }
    _state.update { it.copy(writing = it.writing + (card.type to writing)) }
    if (writing is CustomCardWriting.Working) writes.update { it + 1 }
  }

  /** Approves [design] for [card] on all of the person's devices. */
  suspend fun approve(card: CardConfig, dark: Boolean, design: CustomCardDesign) {
    choose(card, design.id)
    // The one approved is the one previewed, which another may have replaced here meanwhile.
    val key = key(card, dark)
    if (_state.value.designs[key]?.id != design.id) retain(key, design)
  }

  /** Takes back the approval of [card]'s design. */
  suspend fun withdraw(card: CardConfig) = choose(card, null)

  private suspend fun choose(card: CardConfig, designId: String?) {
    val fingerprint = cardFingerprint(card)
    choices.withLock {
      home.choose(fingerprint, designId)
      _state.update {
        it.copy(
          selections =
            if (designId == null) it.selections?.minus(fingerprint)
            else it.selections?.plus(fingerprint to designId),
        )
      }
      // Light and dark share the choice, whichever of them it was made in.
      for (key in keys(fingerprint)) {
        restore(key)
        keep(key, designId)
      }
    }
  }

  /** Makes what is kept, here and in any store, what [card] is approved to show, or nothing. */
  private fun keep(card: CardConfig, dark: Boolean) {
    // Until the choices are known, what was kept is still the best answer.
    val selections = _state.value.selections ?: return
    keep(key(card, dark), selections[cardFingerprint(card)])
  }

  private fun keep(key: String, chosen: String?) {
    val state = _state.value
    retain(key, listOf(state.designs[key], state.kept[key]).firstOrNull { it?.id == chosen })
  }

  /**
   * Keeps what [selections] approve and forgets the rest, cards not on screen included, as the next
   * start may have no home to ask. An approval may have been changed on another device.
   */
  private fun reconcile(selections: Map<String, String>) {
    val ids =
      selections
        .filterValues(::isCustomCardDesignId)
        .flatMap { (fingerprint, id) -> keys(fingerprint).map { it to id } }
        .toMap()
    for (key in _state.value.run { designs.keys + kept.keys }) keep(key, ids[key])
    runCatching { store?.keepOnly(ids) }
  }

  private fun retain(key: String, approved: CustomCardDesign?) {
    val kept = _state.value.kept
    if (key in kept && kept[key] == approved) return
    _state.update { it.copy(kept = it.kept + (key to approved)) }
    runCatching { store?.put(key, approved) }
  }

  private fun key(card: CardConfig, dark: Boolean) = keys(cardFingerprint(card))[if (dark) 1 else 0]

  private fun keys(fingerprint: String) = listOf("$fingerprint-light", "$fingerprint-dark")

  private companion object {
    /** The home's own data (a room renamed, a device moved) changes a design without a word. */
    val CHECK_AGAIN = 5.minutes
    val TRY_AGAIN = 30.seconds
    val WATCH = 3.seconds
  }
}
