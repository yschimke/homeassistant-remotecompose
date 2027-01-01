package ee.schimke.terrazzo.core.session

import ee.schimke.ha.client.HaPushNotification
import ee.schimke.ha.client.PhoneAnswer
import ee.schimke.ha.client.PhoneCall
import ee.schimke.ha.client.TerrazzoIntegration
import ee.schimke.ha.client.WallPanels
import ee.schimke.ha.client.customcards.CustomCardAnswer
import ee.schimke.ha.client.customcards.CustomCardDesign
import ee.schimke.ha.client.customcards.CustomCardWriting
import ee.schimke.ha.client.dashboard.AgentChoice
import ee.schimke.ha.client.dashboard.AgentEdits
import ee.schimke.ha.client.dashboard.AgentOption
import ee.schimke.ha.client.dashboard.DashboardAgent
import ee.schimke.ha.client.dashboard.DashboardChatLine
import ee.schimke.ha.client.dashboard.DashboardChatReply
import ee.schimke.ha.model.CardConfig
import kotlinx.serialization.json.JsonObject

/**
 * The Terrazzo integration's commands, for a session with a Home Assistant behind it that may have
 * the integration ([LiveHaSession], and [CachedHaSession] around one). A session without one (demo,
 * offline, or an app's own [HaSession] over Core alone) doesn't implement it, so it carries none of
 * these: ask [HaSession.terrazzo].
 *
 * Implementing this says only that the integration can be asked, not that it is there:
 * [terrazzoIntegration] answers that, and each member answers "unsupported" (null, empty, off or
 * false) when the integration is missing, too old for the command, or leaves it out for this user.
 * Those are also the defaults, so a partial implementation (a test's fake) overrides only what it
 * has.
 */
interface TerrazzoSession {
  /**
   * Whether this Home Assistant has the Terrazzo integration, and what it offers this user
   * (`terrazzo/info`, see [ee.schimke.ha.client.detectTerrazzo]): asked once per connection. Null
   * while it can't be asked. A UI tells [TerrazzoIntegration.Absent] and
   * [TerrazzoIntegration.TooOld] ("install or update the integration") from
   * [TerrazzoIntegration.Unsupported] ("update the app").
   */
  suspend fun terrazzoIntegration(): TerrazzoIntegration? = null

  /**
   * The integration's agent edit sessions on this Home Assistant
   * (docs/architecture/dashboard-editing.md), or null when the session can't reach them.
   */
  val agentEdits: AgentEdits?
    get() = null

  /**
   * The wall panels this Home Assistant knows, or null while it has none of that or this person is
   * no administrator.
   */
  suspend fun wallPanels(): WallPanels? = null

  /**
   * The conversation agent that answers the integration's edit sessions (`terrazzo/agent/info`):
   * while one does, the app's Edit opens a chat with it. Off without the integration, or when it
   * can't be asked.
   */
  suspend fun dashboardAgent(): DashboardAgent = DashboardAgent.Off

  /**
   * One turn of the dashboard chat (`terrazzo/assist`,
   * [ee.schimke.ha.client.HaClient.terrazzoAssist]): Home Assistant's conversation agent, asked
   * from the dashboard [urlPath] the person has open. [a2uiCatalogs] are the A2UI catalogs this
   * host draws: the agent is offered only the UI tools for those. With [controlsLocked] it can look
   * but not change anything, on an integration with [DashboardAgent.homeChat]. Throws where the
   * session can't reach it.
   */
  suspend fun dashboardChat(
    text: String,
    urlPath: String?,
    view: String?,
    entityIds: List<String>,
    conversationId: String?,
    sessionId: String?,
    a2uiCatalogs: List<String> = emptyList(),
    controlsLocked: Boolean = false,
  ): DashboardChatReply =
    throw UnsupportedOperationException("The dashboard chat needs the Terrazzo integration")

  /**
   * One turn of the home chat: Home Assistant's conversation agent, asked about the home, on its
   * own or [over] the dashboard the person has open. [spoken] when the person talks and hears the
   * reply. [homeAware] is [DashboardAgent.homeChat]: an integration without it answers as from the
   * Overview dashboard, and knows no [controlsLocked] (see [refusalWhileLocked]). Throws where the
   * session can't reach it.
   */
  suspend fun homeChat(
    text: String,
    conversationId: String?,
    sessionId: String?,
    homeAware: Boolean,
    spoken: Boolean = false,
    history: List<DashboardChatLine> = emptyList(),
    a2uiCatalogs: List<String> = emptyList(),
    controlsLocked: Boolean = false,
    over: OpenDashboard? = null,
  ): DashboardChatReply =
    throw UnsupportedOperationException("The chat needs the Terrazzo integration")

  /**
   * The conversation agents an administrator can choose from, empty while no AI integration has
   * one; null when this person can't choose, or the integration is too old to ask.
   */
  suspend fun agentOptions(): List<AgentOption>? = null

  /**
   * Makes [choice] the agent the chats use ([ee.schimke.ha.client.HaClient.terrazzoChooseAgent]).
   */
  suspend fun chooseAgent(choice: AgentChoice): Unit =
    throw UnsupportedOperationException("Choosing an agent needs the Terrazzo integration")

  /**
   * Makes the change [ee.schimke.ha.client.dashboard.AgentAdvice.fix] names, and returns the agent
   * once it is back.
   */
  suspend fun fixAgent(fix: String): DashboardAgent =
    throw UnsupportedOperationException("Changing the agent needs the Terrazzo integration")

  /**
   * Registers this device's FCM token with the integration's silent push for [webhookId]: the
   * `push_url` and `push_token` to give HA, or null without the integration.
   */
  suspend fun registerSilentPush(
    webhookId: String,
    fcmToken: String,
    relayUrl: String,
  ): Pair<String, String>? = null

  /**
   * Offers this phone to Home Assistant's agents for as long as it runs (the `terrazzo/phone/`
   * commands): on every connection where the integration has phone tools, sends [report] (what
   * Android lets the app reach, found afresh) and answers each call with [run]. Returns at once
   * without a live Home Assistant; otherwise runs until cancelled, which takes the phone away
   * again.
   */
  suspend fun servePhone(
    deviceId: String,
    name: String,
    report: suspend () -> JsonObject,
    run: suspend (PhoneCall) -> PhoneAnswer,
  ) {}

  /** The notifications the integration held for [webhookId]; each is answered once. */
  suspend fun takeHeldNotifications(webhookId: String): List<HaPushNotification> = emptyList()

  /**
   * Tells the integration which entities this device's widgets read, so a change to one wakes the
   * app, with a lease of [leaseSeconds] while the app follows them itself. The lease granted, in
   * seconds, or null without the integration.
   */
  suspend fun watchStates(
    webhookId: String,
    entityIds: Collection<String>,
    leaseSeconds: Int,
  ): Int? = null

  /**
   * Whether this Home Assistant runs its own card design server (`terrazzo/design_server`, for the
   * Card Designs add-on): its API is then at `<baseUrl>/api/terrazzo/designs`, with this session's
   * access token.
   */
  suspend fun privateDesignServer(): Boolean = false

  /**
   * Hands design server device token [token] (for [serverUrl], the app's design server setting) to
   * this Home Assistant when it should hold it ([ee.schimke.ha.client.shouldLinkDesignAccount]), so
   * the web panel, the desktop app and other phones draw the account's private `user:` designs
   * through it. True when it was linked now; false when nothing was needed or possible.
   */
  suspend fun linkDesignAccount(token: String, serverUrl: String): Boolean = false

  /**
   * Whether this Home Assistant's integration holds a linked card design account the design server
   * still accepts (`terrazzo/design_account`), so its private designs can be read through
   * `/api/terrazzo/account-designs` with this session's token. False without the integration.
   */
  suspend fun designAccountLinked(): Boolean = false

  /** The current user's shared card selections, or null when the integration is too old. */
  suspend fun sharedDesignSelections(): Map<String, String>? = null

  /** Select a design for the signed-in user across their devices, or (null) none. */
  suspend fun setSharedDesignSelection(card: String, designId: String?): Unit =
    throw UnsupportedOperationException("Shared card selections are unavailable")

  /**
   * This home's design of [card], a custom card no converter draws, if it has one
   * ([ee.schimke.ha.client.HaClient.terrazzoCustomCard]).
   */
  suspend fun customCard(
    card: CardConfig,
    dark: Boolean,
    held: CustomCardDesign?,
  ): CustomCardAnswer = CustomCardAnswer(null)

  /** Has the home's AI work out how to draw [card], where [customCard] says it can. */
  suspend fun writeCustomCard(card: CardConfig): CustomCardWriting =
    throw UnsupportedOperationException("Custom cards can't be drawn here")

  /** How [writeCustomCard] goes for a card of [cardType]. */
  suspend fun customCardWriting(cardType: String): CustomCardWriting = CustomCardWriting.Possible

  /**
   * A one-time link that opens the design server's page [path] in a browser, signed in through this
   * Home Assistant ([privateDesignServer]); null where there is none or the user isn't an admin.
   */
  suspend fun privateDesignLink(path: String): String? = null
}

/**
 * This session's Terrazzo integration commands, or null when it has no Home Assistant behind it
 * that could have the integration (demo, offline).
 */
val HaSession.terrazzo: TerrazzoSession?
  get() = this as? TerrazzoSession

/** The dashboard behind the home chat, as the person sees it: "these" are [entityIds]. */
data class OpenDashboard(
  val urlPath: String?,
  val view: String? = null,
  val entityIds: List<String> = emptyList(),
)
