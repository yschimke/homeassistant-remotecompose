package ee.schimke.ha.client

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.customcards.CustomCardAnswer
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardHome
import ee.schimke.ha.client.customcards.CustomCardStore
import ee.schimke.ha.client.customcards.CustomCardView
import ee.schimke.ha.client.customcards.CustomCardWriting
import ee.schimke.ha.client.customcards.CustomCards
import ee.schimke.ha.client.customcards.customCardDesignOf
import ee.schimke.ha.client.customcards.customCardWritingOf
import ee.schimke.ha.design.Sha256
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import kotlin.io.encoding.Base64
import kotlin.test.*
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.serialization.json.*

val CustomCardsTest by testSuite {
  test("a design is offered, and drawn only once approved") {
    val home = FakeHome(design("custom-card:a"))
    val cards = CustomCards(home)
    cards.refresh(card, dark = false)
    assertEquals(CustomCardView.Plain, cards.shown(), "nothing until the choices are known")
    cards.readSelections { emptyMap() }
    assertEquals(CustomCardView.Offered(design("custom-card:a")), cards.shown())

    cards.approve(card, dark = false, design("custom-card:a"))
    assertEquals(CustomCardView.Approved(design("custom-card:a")), cards.shown())
    assertEquals<Map<String, String?>>(
      mapOf(cardFingerprint(card) to "custom-card:a"),
      home.chosen,
    )
  }

  test("an approval holds while the home's data changes the design") {
    val home = FakeHome(design("custom-card:a", "one"))
    val cards = CustomCards(home)
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    cards.refresh(card, dark = false)
    home.answer = design("custom-card:a", "two")
    cards.refresh(card, dark = false)
    assertEquals(CustomCardView.Approved(design("custom-card:a", "two")), cards.shown())
  }

  for ((what, store) in
    mapOf("" to { FakeStore() }, " where nothing can be stored" to { null })) test(
    "another adapter's design waits for approval beside the approved one$what",
  ) {
    val home = FakeHome(design("custom-card:a"))
    val cards = CustomCards(home, store())
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    cards.refresh(card, dark = false)
    home.answer = design("custom-card:b")
    cards.refresh(card, dark = false)
    assertEquals(
      CustomCardView.Approved(design("custom-card:a"), newer = design("custom-card:b")),
      cards.shown(),
    )
  }

  test("a design that came before the choices did is kept when another replaces it") {
    val home = FakeHome(design("custom-card:a"))
    val cards = CustomCards(home, FakeStore())
    cards.refresh(card, dark = false)
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    home.answer = design("custom-card:b")
    cards.refresh(card, dark = false)
    assertEquals(
      CustomCardView.Approved(design("custom-card:a"), newer = design("custom-card:b")),
      cards.shown(),
    )
  }

  test("another adapter's design is never drawn unapproved without the approved one at hand") {
    val cards = CustomCards(FakeHome(design("custom-card:b")), FakeStore())
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    cards.refresh(card, dark = false)
    assertEquals(CustomCardView.Offered(design("custom-card:b")), cards.shown())
  }

  test("an approved design is drawn at the next start before the home answers") {
    val store = FakeStore()
    CustomCards(FakeHome(design("custom-card:a")), store).run {
      readSelections { emptyMap() }
      refresh(card, dark = false)
      approve(card, dark = false, design("custom-card:a"))
    }
    val next = CustomCards(FakeHome(null), store)
    next.restore(card, dark = false)
    assertEquals(CustomCardView.Approved(design("custom-card:a")), next.shown())
    assertEquals(CustomCardView.Plain, next.view(next.state.value, card, dark = true))
  }

  test("a design only offered isn't kept") {
    val store = FakeStore()
    val cards = CustomCards(FakeHome(design("custom-card:a")), store)
    cards.readSelections { emptyMap() }
    cards.refresh(card, dark = false)
    assertTrue(store.held.isEmpty())
  }

  test("an approval withdrawn on another device stops the kept design") {
    val store = FakeStore()
    val cards = CustomCards(FakeHome(design("custom-card:a")), store)
    cards.readSelections { emptyMap() }
    cards.refresh(card, dark = false)
    cards.approve(card, dark = false, design("custom-card:a"))
    cards.readSelections { emptyMap() }
    assertIs<CustomCardView.Offered>(cards.shown())
    assertTrue(store.held.isEmpty(), "without waiting to be asked for again")
  }

  test("an approval withdrawn elsewhere forgets a card that isn't on screen") {
    val store = FakeStore()
    CustomCards(FakeHome(design("custom-card:a")), store)
      .approve(card, dark = false, design("custom-card:a"))
    val next = CustomCards(FakeHome(null), store)
    next.readSelections { null }
    assertEquals(1, store.held.size, "the home couldn't say")
    next.readSelections { emptyMap() }
    assertTrue(store.held.isEmpty())
  }

  test("a design that came before the choices did is stored once they approve it") {
    val store = FakeStore()
    val cards = CustomCards(FakeHome(design("custom-card:a")), store)
    cards.refresh(card, dark = false)
    assertTrue(store.held.isEmpty())
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    assertEquals(listOf(design("custom-card:a")), store.held.values.toList())
  }

  test("a design replaced elsewhere is forgotten for a card that isn't on screen") {
    val store = FakeStore()
    CustomCards(FakeHome(null), store).approve(card, dark = false, design("custom-card:a"))
    CustomCards(FakeHome(null), store).readSelections {
      mapOf(cardFingerprint(card) to "custom-card:b")
    }
    assertTrue(store.held.isEmpty())
  }

  test("approving in dark replaces what light kept, in an earlier run too") {
    val store = FakeStore()
    CustomCards(FakeHome(null), store).approve(card, dark = false, design("custom-card:a"))
    val next = CustomCards(FakeHome(design("custom-card:b")), store)
    next.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    next.approve(card, dark = true, design("custom-card:b"))
    assertEquals(listOf(design("custom-card:b")), store.held.values.toList())
  }

  test("a choice made before the others are known leaves their cards as they were") {
    val other = CardConfig("custom:other", buildJsonObject { put("type", "custom:other") })
    val store = FakeStore()
    CustomCards(FakeHome(null), store).run {
      approve(card, dark = false, design("custom-card:a"))
      approve(other, dark = false, design("custom-card:o"))
    }
    val next = CustomCards(FakeHome(null), store)
    next.restore(card, dark = false)
    next.restore(other, dark = false)
    next.withdraw(card)
    assertEquals(CustomCardView.Plain, next.shown())
    assertTrue(next.approves(other))
    assertEquals(listOf(design("custom-card:o")), store.held.values.toList())
  }

  test("the design approved is the one previewed, though another came meanwhile") {
    val store = FakeStore()
    val cards = CustomCards(FakeHome(design("custom-card:b")), store)
    cards.readSelections { emptyMap() }
    cards.refresh(card, dark = false)
    cards.approve(card, dark = false, design("custom-card:a"))
    assertEquals(
      CustomCardView.Approved(design("custom-card:a"), newer = design("custom-card:b")),
      cards.shown(),
    )
    assertEquals(listOf(design("custom-card:a")), store.held.values.toList())
  }

  test("withdrawing goes back to the plain card and forgets the design") {
    val store = FakeStore()
    val home = FakeHome(design("custom-card:a"))
    val cards = CustomCards(home, store)
    cards.readSelections { mapOf(cardFingerprint(card) to "custom-card:a") }
    cards.refresh(card, dark = false)
    assertTrue(cards.approves(card))
    cards.withdraw(card)
    assertFalse(cards.approves(card))
    assertTrue(store.held.isEmpty())
    assertEquals<Map<String, String?>>(mapOf(cardFingerprint(card) to null), home.chosen)
  }

  test("a choice the home refused changes nothing") {
    val home = FakeHome(design("custom-card:a"), refuses = true)
    val cards = CustomCards(home, FakeStore())
    cards.readSelections { emptyMap() }
    cards.refresh(card, dark = false)
    assertFails { cards.approve(card, dark = false, design("custom-card:a")) }
    assertIs<CustomCardView.Offered>(cards.shown())
  }

  test("a read of the choices under way doesn't undo one made meanwhile") {
    testScope.run {
      val cards = CustomCards(FakeHome(design("custom-card:a")))
      cards.refresh(card, dark = false)
      val answer = CompletableDeferred<Map<String, String>>()
      val reading = launch { cards.readSelections { answer.await() } }
      runCurrent()
      val approving = launch { cards.approve(card, dark = false, design("custom-card:a")) }
      runCurrent()
      answer.complete(emptyMap())
      reading.join()
      approving.join()
      assertIs<CustomCardView.Approved>(cards.shown())
    }
  }

  test("the home is asked as soon as it is connected, and again after a reconnect") {
    testScope.run {
      val home = FakeHome(design("custom-card:a"))
      home.connected.value = false
      val following = launch { CustomCards(home).follow(card, dark = false) }
      runCurrent()
      assertEquals(0, home.asked)
      home.connected.value = true
      runCurrent()
      assertEquals(1, home.asked)
      home.connected.value = false
      runCurrent()
      home.connected.value = true
      runCurrent()
      assertEquals(2, home.asked)
      following.cancel()
    }
  }

  test("a card the home's AI can draw is offered to it, and its design once it has one") {
    testScope.run {
      val home = FakeHome(null).apply { canWrite = true }
      val cards = CustomCards(home)
      cards.readSelections { emptyMap() }
      val following = launch { cards.follow(card, dark = false) }
      runCurrent()
      assertEquals(CustomCardWriting.Possible, cards.state.value.writing[card.type])

      cards.write(card)
      assertIs<CustomCardWriting.Working>(cards.state.value.writing[card.type])
      home.writing = CustomCardWriting.Possible
      home.answer = design("custom-card:a")
      testScheduler.advanceTimeBy(4_000)
      runCurrent()
      assertIs<CustomCardView.Offered>(cards.shown())
      following.cancel()
    }
  }

  test("a home that can't have a card drawn says nothing of it") {
    val cards = CustomCards(FakeHome(null))
    cards.refresh(card, dark = false)
    assertTrue(cards.state.value.writing.isEmpty())
  }

  test("a home that refuses to start is told as a failure") {
    val cards = CustomCards(FakeHome(null, refuses = true))
    cards.write(card)
    assertEquals(CustomCardWriting.Failed(null), cards.state.value.writing[card.type])
  }

  for ((answer, expected) in
    mapOf(
      """{"state":"idle"}""" to CustomCardWriting.Possible,
      """{"state":"writing","step":"Drawing it"}""" to CustomCardWriting.Working("Drawing it"),
      """{"state":"done","summary":"A plan"}""" to CustomCardWriting.Possible,
      """{"state":"failed","error":"No code"}""" to CustomCardWriting.Failed("No code"),
      """{"state":7}""" to CustomCardWriting.Possible,
    )) test("the home's $answer reads as $expected") {
    assertEquals(expected, customCardWritingOf(Json.parseToJsonElement(answer).jsonObject))
  }

  test("an answer reads as a design") {
    assertEquals(
      design("custom-card:a").copy(leftOut = mapOf("cameras" to 2)),
      customCardDesignOf(answer(), held = null),
    )
  }

  test("an answer without its document is the one held") {
    val held = design("custom-card:a")
    assertEquals(held.design, customCardDesignOf(answer() - "design", held)?.design)
  }

  test("an answer that the home draws no such card is no design") {
    assertNull(customCardDesignOf(buildJsonObject { put("available", false) }, held = null))
  }

  for ((what, broken) in
    mapOf(
      "without a document nobody holds" to answer() - "design",
      "with another document than it names" to answer() + ("sha256" to JsonPrimitive("0")),
      "with a published design's id" to answer() + ("design_id" to JsonPrimitive("library:tile")),
      "without a card to play" to answer() - "playback",
    )) test("an answer $what fails") {
    assertFails { customCardDesignOf(JsonObject(broken), held = null) }
  }
}

private fun customCardDesignOf(answer: Map<String, JsonElement>, held: CustomCardDesign?) =
  customCardDesignOf(JsonObject(answer), held)

private val card = CardConfig("custom:plan", buildJsonObject { put("type", "custom:plan") })

private val playback =
  CardConfig(
    "custom:plan",
    buildJsonObject {
      put("type", "custom:plan")
      put("entities", buildJsonArray { add("light.hall") })
    },
  )

private fun design(id: String, document: String = "document") =
  CustomCardDesign(
    id = id,
    sha256 = Sha256.hex(document.encodeToByteArray()),
    playback = playback,
    design = Base64.encode(document.encodeToByteArray()),
  )

private fun answer(): JsonObject = buildJsonObject {
  val design = design("custom-card:a")
  put("available", true)
  put("design_id", design.id)
  put("sha256", design.sha256)
  put("playback", playback.raw)
  put("left_out", buildJsonObject { put("cameras", 2) })
  put("design", design.design)
}

private fun CustomCards.shown() = view(state.value, card, dark = false)

private class FakeHome(var answer: CustomCardDesign?, val refuses: Boolean = false) :
  CustomCardHome {
  val chosen = mutableMapOf<String, String?>()
  override val connected = MutableStateFlow(true)
  var asked = 0

  var canWrite = false
  var writing: CustomCardWriting = CustomCardWriting.Possible

  override suspend fun design(card: CardConfig, dark: Boolean, held: CustomCardDesign?) =
    CustomCardAnswer(answer, canWrite).also { asked++ }

  override suspend fun write(card: CardConfig): CustomCardWriting {
    check(!refuses) { "refused" }
    writing = CustomCardWriting.Working("Drawing it")
    return writing
  }

  override suspend fun writing(cardType: String) = writing

  override suspend fun choose(fingerprint: String, designId: String?) {
    check(!refuses) { "refused" }
    chosen[fingerprint] = designId
  }
}

private class FakeStore : CustomCardStore {
  val held = mutableMapOf<String, CustomCardDesign>()

  override fun get(key: String) = held[key]

  override fun put(key: String, design: CustomCardDesign?) {
    if (design == null) held -= key else held[key] = design
  }

  override fun keepOnly(ids: Map<String, String>) {
    held.entries.retainAll { (key, design) -> ids[key] == design.id }
  }
}
