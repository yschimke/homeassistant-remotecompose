package ee.schimke.ha.embed

import ee.schimke.ha.client.HaAuthInvalidException
import ee.schimke.ha.client.HaClient
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.HaConfig
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.detectTerrazzo
import ee.schimke.ha.client.haBearerAllowed
import ee.schimke.ha.client.withEntityChanges
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.components.HaAction
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * [app]'s view of the Home Assistant [signIn] is signed in to. It asks Home Assistant for the
 * states of the entities in scope and no others, and finds devices added later by itself.
 */
class LiveHome(
  private val app: HomeApp,
  private val signIn: HomeSignIn,
  private val clients: (HaConfig, suspend () -> String) -> HaClient = { config, token ->
    HaClient(config, accessTokenProvider = token)
  },
  private val selectionAge: Duration = 1.minutes,
) : Home {
  override val scope: HomeScope = app.scope
  private val current = MutableStateFlow(HomeState())
  override val state: StateFlow<HomeState> = current.asStateFlow()

  @Volatile private var connected: Connected? = null

  private class Connected(val client: HaClient, val address: HomeAddress)

  override suspend fun run() {
    var failures = 0
    while (true) {
      val addresses = signIn.account.value?.addresses.orEmpty()
      if (addresses.isEmpty()) return signedOut()
      var reached = false
      for (address in addresses) {
        try {
          connect(address) { reached = true }
        } catch (_: SignInExpiredException) {
          return signedOut()
        } catch (e: CancellationException) {
          // A socket that went ends its own collection this way; only ours is to be passed on.
          currentCoroutineContext().ensureActive()
          app.log("lost ${app.name}'s home: ${e.message}")
        } catch (e: Exception) {
          app.log("can't reach the home at $address: ${e.message}")
        }
        if (reached) break
      }
      failures = if (reached) 0 else failures + 1
      current.update { it.copy(connection = HomeConnection.Offline) }
      delay(minOf(1.seconds * (1 shl minOf(failures, 6)), 1.minutes))
      current.update { it.copy(connection = HomeConnection.Connecting) }
    }
  }

  private fun signedOut() {
    current.value = HomeState(connection = HomeConnection.SignedOut)
  }

  /** Follows the home at [address] until the connection goes, which throws. */
  private suspend fun connect(address: HomeAddress, onReached: () -> Unit) {
    val token = signIn.accessToken(address)
    val client = clients(HaConfig(address.value, "")) { token }
    try {
      try {
        client.connect()
      } catch (e: HaAuthInvalidException) {
        // Revoked since it was fetched: the refresh the next try makes says for good.
        signIn.refuse(token)
        throw e
      }
      connected = Connected(client, address)
      onReached()
      coroutineScope {
        launch {
          client.state.first { it != HaClient.ConnectionState.Ready }
          throw IllegalStateException("the connection closed")
        }
        launch { optional { learnAddress(client) } }
        launch { followCustomisation(client) }
        followEntities(client)
      }
    } finally {
      connected = null
      withContext(NonCancellable) { runCatching { client.close() } }
    }
  }

  private suspend fun followEntities(client: HaClient) {
    // Subscribed to before the first look, so a device added in between isn't missed.
    // A device's name and its area are not in the entity registry, so theirs are followed too.
    val changes = REGISTRIES.map { client.subscribeEvents("${it}_registry_updated") }
    changes
      .merge()
      .onStart { emit(JsonObject(emptyMap())) }
      .collectLatest { event ->
        // One new device is many entities, each an event.
        if (event.isNotEmpty()) delay(REGISTRY_SETTLES)
        val whole =
          client.snapshotWithDevices().copy(areas = optional { client.fetchAreas() }.orEmpty())
        val scoped = scope.filter(whole)
        val names = optional { client.fetchDeviceNames() }.orEmpty()
        val used = scoped.devices.values.mapNotNull { it.deviceId }.toSet()
        current.update {
          it.copy(
            connection = HomeConnection.Connected,
            snapshot = scoped,
            deviceNames = names.filterKeys(used::contains),
            loaded = true,
          )
        }
        val ids = scoped.states.keys
        if (ids.isEmpty()) return@collectLatest
        client.subscribeEntities(ids).collect { change ->
          current.update { it.copy(snapshot = it.snapshot.withEntityChanges(change)) }
        }
      }
  }

  /** Home Assistant's address from outside, for the next time the app is away from home. */
  private suspend fun learnAddress(client: HaClient) {
    val external = client.fetchConfig().externalUrl
    signIn.learnPublicAddress(client.fetchPublicUrl(external)?.let(HomeAddress::parse))
  }

  private suspend fun followCustomisation(client: HaClient) {
    val installed = optional { client.detectTerrazzo() } is TerrazzoIntegration.Installed
    if (!installed) {
      current.update { it.copy(terrazzo = null) }
      return
    }
    client
      .subscribeEvents("lovelace_updated")
      .onStart { emit(JsonObject(emptyMap())) }
      .collectLatest {
        val cards = optional { client.fetchDashboard(app.dashboardPath).appCards() }
        var designs = emptyMap<String, String>()
        // Choosing a design on another device sends no event, so they are asked for again.
        while (true) {
          designs = optional { client.terrazzoDesignSelections() } ?: designs
          current.update { it.copy(terrazzo = TerrazzoCustomisation(cards, designs)) }
          delay(selectionAge)
        }
      }
  }

  override suspend fun call(call: HaAction.CallService) {
    val tap = scope.judge(call, state.value.snapshot)
    if (tap !is CardTap.Call) {
      throw HomeCallException((tap as? CardTap.Refused)?.reason ?: "nothing to run")
    }
    val client = connected?.client ?: throw HomeCallException("Your home can't be reached.")
    asCall("Home Assistant didn't do that.") {
      client.callService(call.domain, call.service, call.entityId, call.serviceData)
    }
  }

  override suspend fun customise(plan: HomePlan) {
    val client = connected?.client ?: throw HomeCallException("Your home can't be reached.")
    if (state.value.terrazzo == null) {
      throw HomeCallException("This Home Assistant doesn't have Terrazzo.")
    }
    val config = buildJsonObject {
      put("title", app.name)
      putJsonArray("views") {
        addJsonObject {
          put("title", app.name)
          putJsonArray("cards") {
            plan.groups.forEach { group ->
              group.items.forEach { it.cards.forEach { add(it.raw) } }
            }
          }
        }
      }
    }
    asCall("Home Assistant couldn't make the dashboard. Only an administrator can.") {
      client.createDashboard(app.dashboardPath, app.name, config, app.icon)
    }
  }

  override suspend fun picture(url: String): HomePicture? {
    if (url.startsWith("https://") && !isOurs(url)) return HomePicture(url)
    val address = connected?.address ?: return null
    val absolute = if (url.startsWith("/")) address.value + url else url
    // Anything else a card names over plain http is left out rather than asked for in the open.
    if (!haBearerAllowed(address.value, absolute)) return null
    return HomePicture(absolute, bearer = signIn.accessToken(address))
  }

  private fun isOurs(url: String): Boolean =
    connected?.let { haBearerAllowed(it.address.value, url) } == true

  private suspend fun asCall(refused: String, block: suspend () -> Unit) {
    try {
      block()
    } catch (e: CancellationException) {
      currentCoroutineContext().ensureActive()
      throw HomeCallException("Your home didn't answer.", e)
    } catch (e: HaCommandException) {
      app.log("refused: ${e.message}")
      throw HomeCallException(refused, e)
    } catch (e: Exception) {
      throw HomeCallException("Your home can't be reached.", e)
    }
  }

  /** [block]'s answer, or null from a home that refuses it: an older one, or a limited user's. */
  private suspend fun <T> optional(block: suspend () -> T): T? =
    try {
      block()
    } catch (e: CancellationException) {
      currentCoroutineContext().ensureActive()
      null
    } catch (_: Exception) {
      null
    }

  private companion object {
    val REGISTRIES = listOf("entity", "device", "area")
    val REGISTRY_SETTLES = 1_500.milliseconds
  }
}

/** Every card of a dashboard in reading order: what an app shows of one, on its own screen. */
private fun Dashboard.appCards(): List<CardConfig> = views.flatMap { view ->
  view.cards + view.sections.flatMap { it.cards }
}

/**
 * [cards] from a dashboard as a plan. A card of nothing but entities this app may not show is left
 * out, so a dashboard can't reach past [HomeScope]; so is each such entry of an entities list.
 */
internal fun customPlan(
  cards: List<CardConfig>,
  template: AppTemplate,
  state: HomeState,
): HomePlan {
  val known = state.snapshot.states.keys
  val shown = cards.mapNotNull { card ->
    val kept =
      (card.raw["entities"] as? JsonArray)?.let { rows ->
        val inScope = rows.filter { row -> rowIds(row).all { it in known } }
        cardOf(JsonObject(card.raw + ("entities" to JsonArray(inScope)))).takeIf {
          inScope.isNotEmpty() || rows.isEmpty()
        } ?: return@mapNotNull null
      } ?: card
    kept.takeIf { cardEntityIds(it).all(known::contains) }
  }
  val items = shown.mapIndexed { index, card -> PlannedItem("custom:$index", listOf(card)) }
  return HomePlan(
    template.title,
    template.style,
    if (items.isEmpty()) emptyList() else listOf(PlannedGroup(null, items)),
    template.empty,
  )
}

private fun rowIds(row: kotlinx.serialization.json.JsonElement): Set<String> =
  cardEntityIds(CardConfig("entities", JsonObject(mapOf("entities" to JsonArray(listOf(row))))))
