package ee.schimke.ha.client.dashboard

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * An edit session held by the Terrazzo integration (`custom_components/terrazzo/edit_sessions.py`):
 * the handoff between a person and their agent changing one dashboard
 * (docs/architecture/dashboard-editing.md). The agent submits drafts over the integration's MCP
 * server; a person previews them and an administrator applies one. [baseline] and each draft's
 * config are present when the session was read through [AgentEdits], which always asks for them.
 */
@Serializable
data class AgentEditSession(
  @SerialName("session_id") val id: String,
  @SerialName("url_path") val urlPath: String? = null,
  val request: String = "",
  val status: String = OPEN,
  val notes: List<Note> = emptyList(),
  val drafts: List<Draft> = emptyList(),
  val applied: Applied? = null,
  val baseline: JsonObject? = null,
  @SerialName("expires_at") val expiresAt: Double = 0.0,
  /** What the agent said to the person, in the same sequence as [notes]. */
  val messages: List<Message> = emptyList(),
  /**
   * The steps the integration's dashboard agent took (each tool it called, in words), in the same
   * sequence as [notes] and [messages]: what the chat shows between the person's message and the
   * agent's reply.
   */
  val steps: List<Step> = emptyList(),
  /** The agent's last activity, when it has joined: for the live status line. */
  val agent: Activity? = null,
  /** Home Assistant's clock when this was read ([Activity.seenAt] is in it); 0 when unknown. */
  @SerialName("server_time") val serverTime: Double = 0.0,
  /**
   * An agent signed in to Home Assistant is listening for requests (`await_request`): it picks this
   * session up by itself, so there's no prompt to hand over.
   */
  @SerialName("agent_listening") val agentListening: Boolean = false,
  /**
   * The design server request a cloud agent works on, linked by whoever started the session: only
   * their own clients read it, and with it any of them picks the request back up.
   */
  val cloud: CloudLink? = null,
  /** What the session is about: the whole dashboard (null) or one section of it. */
  val scope: EditScope? = null,
  /**
   * Why the integration's dashboard agent couldn't answer the last note (its service refused or out
   * of reach), until its next turn; null when it answered or isn't on.
   */
  @SerialName("assistant_error") val assistantError: String? = null,
  /** When the session was started, in Home Assistant's epoch seconds; 0 from an old integration. */
  @SerialName("created_at") val createdAt: Double = 0.0,
  /**
   * When Home Assistant last changed the session, in its epoch seconds: an agent's status or tool
   * call, a discard or close too; 0 from an old integration.
   */
  @SerialName("updated_at") val updatedAt: Double = 0.0,
  /**
   * Where the session is about, named as a person names it: in the list only (`terrazzo/edit/list`,
   * edit capability 2), null otherwise.
   */
  val where: Where? = null,
  /**
   * The latest draft's changed section (or view) as cards, to draw small in the list: in the list
   * only, null before there's a draft or from an older integration.
   */
  val preview: Preview? = null,
  /**
   * The agent's requests to see the person's screen and the screens they shared
   * (docs/architecture/screen-share.md), oldest first; never the images. Empty from an integration
   * without `screen_share`.
   */
  @SerialName("screen_shares") val screenShares: List<ScreenShare> = emptyList(),
) {
  /**
   * The agent's request to see the screen that waits for the person's tap, if any: still pending
   * and not past its expiry by Home Assistant's clock. That clock is [serverTime] when this was
   * read, plus [elapsedSeconds] since: a session nobody changes sends no update when its request
   * expires, so the caller ages it by its own clock.
   */
  fun pendingScreenRequest(elapsedSeconds: Double = 0.0): ScreenShare? = screenShares.lastOrNull {
    it.requested &&
      it.status == ScreenShare.PENDING &&
      (serverTime <= 0 || it.expiresAt <= 0 || serverTime + elapsedSeconds < it.expiresAt)
  }

  /**
   * An agent asking to see the screen ([requested]) with its [reason], or a screen the person
   * shared unasked; [status] is [PENDING] until the person answers, then [SHARED] or [DECLINED], or
   * [EXPIRED] when nobody did.
   */
  @Serializable
  data class ScreenShare(
    val id: String,
    val reason: String = "",
    val at: Double = 0.0,
    val status: String = PENDING,
    val requested: Boolean = false,
    @SerialName("expires_at") val expiresAt: Double = 0.0,
  ) {
    companion object {
      const val PENDING = "pending"
      const val SHARED = "shared"
      const val DECLINED = "declined"
      const val EXPIRED = "expired"
    }
  }

  /**
   * Whether an outside agent (a harness over MCP) works on the session: the one kind of agent that
   * can see a shared screen. Home Assistant's own agents read tool results as text only.
   */
  val agentSeesScreens: Boolean
    get() = agent?.client?.kind == Client.HARNESS

  /**
   * When anything last happened in the session, in Home Assistant's epoch seconds: Home Assistant's
   * own [updatedAt], else its newest draft, note, message or step, else when it was started; 0 when
   * unknown.
   */
  val lastActivityAt: Double
    get() =
      maxOf(
        updatedAt,
        createdAt,
        drafts.maxOfOrNull { it.at } ?: 0.0,
        notes.maxOfOrNull { it.at } ?: 0.0,
        messages.maxOfOrNull { it.at } ?: 0.0,
        applied?.at ?: 0.0,
      )

  /**
   * Where in the dashboard a session is: [whole] for a whole-dashboard session, else one section.
   * [sections] names the section (a section session) or those a whole-dashboard draft changed
   * ([changed] of them in all), by heading; [view] names their view when the dashboard has several.
   */
  @Serializable
  data class Where(
    val whole: Boolean = true,
    val view: String? = null,
    val sections: List<String> = emptyList(),
    val changed: Int? = null,
  )

  /**
   * Part of the latest draft: section [section] of view [view] (or the view's own cards, when
   * [section] is null), with up to eight of its [cards].
   */
  @Serializable
  data class Preview(
    val view: Int = 0,
    val section: Int? = null,
    val title: String? = null,
    val cards: List<JsonObject> = emptyList(),
  )

  /** Seconds since the agent was last active, by Home Assistant's clock; null before it joined. */
  val agentIdleSeconds: Double?
    get() = agent?.let { if (serverTime > 0) (serverTime - it.seenAt).coerceAtLeast(0.0) else null }

  /** The person's notes and the agent's messages, in the order they were said. */
  val conversation: List<Said>
    get() =
      (notes.map { Said(it.seq, fromAgent = false, it.text, it.target) } +
          messages.map { Said(it.seq, fromAgent = true, it.text, null) })
        .sortedBy { it.seq }

  data class Said(val seq: Long, val fromAgent: Boolean, val text: String, val target: String?)

  val isOpen: Boolean
    get() = status == OPEN

  val isApplied: Boolean
    get() = status == APPLIED

  /** The draft a person would review next: the newest. */
  val latestDraft: Draft?
    get() = drafts.lastOrNull()

  @Serializable
  data class Draft(
    val id: String,
    val summary: String = "",
    val at: Double = 0.0,
    val config: JsonObject? = null,
    /** For a draft relayed from a cloud agent, `cloud:<relay revision>`. */
    @kotlinx.serialization.SerialName("relay_id") val relayId: String? = null,
  )

  @Serializable
  data class Note(
    val text: String,
    val at: Double = 0.0,
    /** The card the note is about, when the person pinned it to one. */
    val target: String? = null,
    val seq: Long = 0,
  )

  @Serializable data class Message(val text: String, val at: Double = 0.0, val seq: Long = 0)

  /** A tool the agent called: [arguments] and [output] are short descriptions, not raw JSON. */
  @Serializable
  data class Step(
    val tool: String,
    val arguments: String = "",
    val output: String = "",
    val ok: Boolean = true,
    val at: Double = 0.0,
    val seq: Long = 0,
  )

  @Serializable
  data class Activity(
    val status: String = "",
    @SerialName("seen_at") val seenAt: Double = 0.0,
    /** Which agent it is; null from an older integration, or before it said. */
    val client: Client? = null,
  )

  /**
   * Which agent works on the session: [kind] [HARNESS] for an outside agent over MCP (Claude Code,
   * Codex, …) or [HOME_ASSISTANT] for one of Home Assistant's conversation agents; [name] and
   * [version] as it introduced itself, [model] only when known.
   */
  @Serializable
  data class Client(
    val kind: String = HARNESS,
    val name: String? = null,
    val version: String? = null,
    val model: String? = null,
  ) {
    companion object {
      const val HARNESS = "harness"
      const val HOME_ASSISTANT = "home_assistant"
    }
  }

  /** A design server ([server]) and the owner capability of a request on it. */
  @Serializable data class CloudLink(val server: String, val owner: String)

  @Serializable
  data class Applied(@SerialName("draft_id") val draftId: String, val at: Double = 0.0)

  companion object {
    const val OPEN = "open"
    const val APPLIED = "applied"
    const val DISCARDED = "discarded"
  }
}

/**
 * What an edit session is about: the whole dashboard, or one of its sections ([view] and [section]
 * index its config's `views[].sections[]`). Home Assistant refuses a section session's drafts that
 * change anything else. [label] is how the person and the agent name it ("Garage").
 */
@Serializable
data class EditScope(
  val kind: String = DASHBOARD,
  val view: Int? = null,
  val section: Int? = null,
  val label: String? = null,
  /** A new dashboard's title ([NEW_DASHBOARD]): what Home Assistant names it when applied. */
  val title: String? = null,
  /** A new dashboard's `mdi:` icon, when one was asked for. */
  val icon: String? = null,
) {
  val isSection: Boolean
    get() = kind == SECTION && view != null && section != null

  /**
   * A dashboard that doesn't exist yet: the session starts from an empty one, and applying its
   * draft creates it at the session's `url_path`.
   */
  val isNewDashboard: Boolean
    get() = kind == NEW_DASHBOARD

  companion object {
    const val DASHBOARD = "dashboard"
    const val SECTION = "section"
    const val NEW_DASHBOARD = "new_dashboard"

    fun section(view: Int, section: Int, label: String?) = EditScope(SECTION, view, section, label)

    fun newDashboard(title: String, icon: String? = null) =
      EditScope(NEW_DASHBOARD, label = title, title = title, icon = icon)
  }
}

/** How a session is named in a list or a title: its section's label, or the dashboard's. */
fun AgentEditSession.scopeLabel(dashboardTitle: String?): String =
  scope?.takeIf { it.isNewDashboard }?.let { it.title ?: it.label ?: "New dashboard" }
    ?: scope?.takeIf { it.isSection }?.let { it.label ?: "Section ${(it.section ?: 0) + 1}" }
    ?: dashboardTitle
    ?: "Dashboard"

/**
 * What a session opened without typing asks of the agent: the person says the rest in the
 * conversation and on the preview.
 */
fun EditScope?.openingRequest(dashboardTitle: String?): String {
  if (this?.isNewDashboard == true)
    return "Build a new dashboard called ${title ?: label ?: "New dashboard"} with me, from this " +
      "home's entities. Start with any comments I've left; if there are none yet, propose a " +
      "first layout."
  val what =
    this?.takeIf { it.isSection }?.let { "the ${it.label ?: "section"} section of " }.orEmpty() +
      (dashboardTitle?.let { "the $it dashboard" } ?: "this dashboard")
  return "Work on $what with me. Start with any comments I've left on the preview; if there are " +
    "none yet, say hello and follow my comments as they come."
}

/**
 * The conversation agent that answers the Terrazzo integration's edit sessions
 * (`terrazzo/agent/info`): one of Home Assistant's own (OpenAI, Gemini, Anthropic, Ollama, …),
 * chosen in the integration's options, with "Terrazzo dashboards" on among its APIs. When
 * [enabled], Home Assistant answers every edit session with it, so the apps open a chat with it as
 * the way to edit a dashboard. Its provider and key stay in its own integration. [name] is what
 * Home Assistant calls it ("Ollama", "Google Generative AI").
 */
@Serializable
data class DashboardAgent(
  val enabled: Boolean = false,
  @SerialName("agent_id") val agentId: String? = null,
  val name: String? = null,
  /**
   * What setting the agent up still needs, told to an administrator only: "agent" while none is
   * chosen, "tools" while the chosen one doesn't have "Terrazzo dashboards" on; else null.
   */
  val setup: String? = null,
  /** Where on Home Assistant an administrator does [setup], a path such as `/config/…`. */
  @SerialName("setup_path") val setupPath: String? = null,
  /** Whether the integration has the dashboard chat (`terrazzo/assist`, agent capability 3). */
  val chat: Boolean = false,
  /**
   * Whether the agent has Assist's tools on too, so the dashboard chat can switch devices; null
   * when Home Assistant can't tell.
   */
  val assist: Boolean? = null,
  /** Whether the chat can be about the home, with no dashboard open (agent capability 4). */
  @SerialName("home_chat") val homeChat: Boolean = false,
  /** What an administrator could put right before it gets in the agent's way; null for the rest. */
  val advice: AgentAdvice? = null,
) {
  /** Whether the apps offer the dashboard chat on an open dashboard. */
  val chatAvailable: Boolean
    get() = enabled && chat

  /** The menu entry that opens [setupPath], or null while there's nothing to set up. */
  val setupLabel: String?
    get() =
      when {
        setupPath == null -> null
        setup == "agent" -> "Set up a chat agent"
        setup == "tools" -> "Finish setting up $displayName"
        else -> null
      }

  /** [setupPath] on the Home Assistant at [baseUrl], or null. */
  fun setupUrl(baseUrl: String): String? =
    setupPath?.takeIf { it.startsWith("/") }?.let { baseUrl.trimEnd('/') + it }

  /** How the conversation names it: its name, else "Agent". */
  val shortName: String
    get() = name?.takeIf { it.isNotBlank() } ?: "Agent"

  /** How the apps name it: its name, else "Your agent". */
  val displayName: String
    get() = name?.takeIf { it.isNotBlank() } ?: "Your agent"

  companion object {
    val Off = DashboardAgent()
  }
}

/**
 * One of the AI integrations' conversation agents an administrator can have Terrazzo's chats use
 * (`terrazzo/agent/options`).
 */
@Serializable
data class AgentOption(
  @SerialName("agent_id") val agentId: String,
  val name: String,
  /** Its integration's domain, such as `anthropic`. */
  val integration: String = "",
  /** The model it is set to; null when its integration chooses. */
  val model: String? = null,
  /** Whether Terrazzo's chats use it now. */
  val chosen: Boolean = false,
  /** Whether it can already switch devices. */
  val control: Boolean = false,
  /** Whether its replies are kept so short that a dashboard draft can be cut off. */
  @SerialName("short_answers") val shortAnswers: Boolean = false,
  /**
   * The bigger model its harder requests could go to, by name; null when it already uses one or
   * Terrazzo knows none for its service.
   */
  val stronger: String? = null,
  /** Whether its harder requests go to one. */
  @SerialName("uses_stronger") val usesStronger: Boolean = false,
)

/** An [AgentOption] as the person picked it: [agentId], and what to turn on for it. */
data class AgentChoice(
  val agentId: String,
  /** Let it switch devices, for one without [AgentOption.control]. */
  val control: Boolean = false,
  /** Let it write longer replies, for one with [AgentOption.shortAnswers]. */
  val longerAnswers: Boolean = false,
  /** Whether harder requests go to [AgentOption.stronger]; null leaves that as it is. */
  val stronger: Boolean? = null,
)

/** What would get the agent past what stopped it, in words and as something to tap. */
@Serializable
data class AgentAdvice(
  val text: String,
  /** What the button says; null when this person can't do it, or there is nothing to tap. */
  val label: String? = null,
  /** A change Terrazzo makes itself ([ee.schimke.ha.client.HaClient.terrazzoFixAgent]). */
  val fix: String? = null,
  /** Else where on Home Assistant it is done, a path such as `/config/…`. */
  val path: String? = null,
)

@Serializable internal data class AgentOptions(val agents: List<AgentOption> = emptyList())

/**
 * A session just started, and the prompt to hand an agent: the MCP endpoint and session id only.
 */
data class StartedAgentEdit(val session: AgentEditSession, val prompt: String)

/**
 * The Terrazzo integration's edit sessions, as the signed-in user of one Home Assistant connection.
 * Every call is Home Assistant's to refuse: anyone who can see a dashboard may start a session,
 * read it and leave notes; only an administrator may [apply] or [undo]. [apply] and [undo] throw
 * [DashboardConflictException] when the dashboard changed meanwhile, and write nothing.
 */
interface AgentEdits {
  /**
   * A session on [urlPath] about [scope] (the whole dashboard when null); [request] may be empty.
   */
  suspend fun start(urlPath: String?, request: String, scope: EditScope? = null): StartedAgentEdit

  /** The open sessions on [urlPath], newest first. */
  suspend fun open(urlPath: String?): List<AgentEditSession>

  /** The open sessions on [urlPath] and the recently applied or discarded ones, newest first. */
  suspend fun recent(urlPath: String?): List<AgentEditSession> = open(urlPath)

  /**
   * The open sessions building dashboards that don't exist yet ([EditScope.isNewDashboard]): this
   * person's, or everyone's for an administrator. Start one with [start] and
   * [EditScope.newDashboard]; Home Assistant picks its url_path.
   */
  suspend fun newDashboards(): List<AgentEditSession> = emptyList()

  /**
   * What to hand one or more agents so they join [sessionId]: the same text for each, so several
   * can work on it.
   */
  suspend fun prompt(sessionId: String): String = resume(sessionId).prompt

  suspend fun get(sessionId: String): AgentEditSession

  /** [get], with the prompt to hand an agent again: picking a session back up. */
  suspend fun resume(sessionId: String): StartedAgentEdit

  /** The session now and after every change, while collected. */
  fun watch(sessionId: String): Flow<AgentEditSession>

  /**
   * "Request changes": a note for the agent, optionally about one card ([target]). An agent waiting
   * in `await_feedback` gets it at once; others on their next call.
   */
  suspend fun note(sessionId: String, text: String, target: String? = null): AgentEditSession

  suspend fun discard(sessionId: String): AgentEditSession

  suspend fun apply(sessionId: String, draftId: String): AgentEditSession

  suspend fun undo(sessionId: String): AgentEditSession

  /**
   * Take a finished (applied or discarded) session off [recent]'s list. An applied draft stays
   * applied and can still be undone; an open session is ended with [discard] instead. An
   * integration older than edit capability 2 refuses with `unknown_command`.
   */
  suspend fun close(sessionId: String): AgentEditSession =
    throw ee.schimke.ha.client.HaCommandException(
      "terrazzo/edit/close",
      "unknown_command",
      "This Home Assistant can't close sessions.",
    )

  /**
   * Share [draftId] as this app drew it ([png]), so the agent sees exactly what the person sees.
   * Best effort: an older integration or server just doesn't keep it.
   */
  suspend fun shareRender(sessionId: String, draftId: String, png: ByteArray) {}

  /**
   * The person shares the app's screen ([png], at most 1800px on its long side) with the agent:
   * answering the agent's request [requestId], or unasked (Show the agent) when null. Returns the
   * screenshot's id. Only ever called from the person's tap (docs/architecture/screen-share.md). An
   * integration without `screen_share` refuses with `unknown_command`.
   */
  suspend fun shareScreen(sessionId: String, png: ByteArray, requestId: String? = null): String =
    throw ee.schimke.ha.client.HaCommandException(
      "terrazzo/edit/screenshot",
      "unknown_command",
      "This Home Assistant can't share screens yet: update the Terrazzo integration.",
    )

  /** The person said no to the agent's request [requestId] to see the screen. */
  suspend fun declineScreen(sessionId: String, requestId: String) {}

  /**
   * This app has shown the person [draftId]'s preview, so their agent may apply that draft when
   * they ask it to (`apply_draft` refuses one they were never shown). Best effort: an older
   * integration answers `unknown_command`.
   */
  suspend fun seen(sessionId: String, draftId: String) {}

  /**
   * Keep a cloud agent's design server request ([server], [owner]) with the session, so this
   * person's other clients can pick it up and Home Assistant relays its drafts with no app open. An
   * integration too old for it refuses with `unknown_command`.
   */
  suspend fun linkCloud(sessionId: String, server: String, owner: String) {}
}
