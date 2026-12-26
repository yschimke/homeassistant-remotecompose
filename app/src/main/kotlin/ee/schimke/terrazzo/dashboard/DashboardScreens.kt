package ee.schimke.terrazzo.dashboard

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.navigation3.runtime.NavKey
import ee.schimke.ha.client.dashboard.EditScope
import ee.schimke.ha.client.dashboard.StarterDashboard
import ee.schimke.ha.design.cardFingerprint
import ee.schimke.ha.model.CardConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The screens that open over the dashboard, sharing its session, chat and drafts. They hold only
 * what is needed to open them again after the Activity is recreated: a card's config but not its
 * states, which are read again.
 */
@Serializable
internal sealed interface DashboardScreen : NavKey {
  /** Names this screen's saved state; two screens of one kind differ in it. */
  val contentKey: String
    get() = toString()

  @Serializable data object Dashboard : DashboardScreen

  @Serializable
  data class CardHistory(val card: CardConfig) : DashboardScreen {
    override val contentKey: String
      get() = "CardHistory(${cardFingerprint(card)})"
  }

  @Serializable
  data class CardStudio(val card: CardConfig) : DashboardScreen {
    override val contentKey: String
      get() = "CardStudio(${cardFingerprint(card)})"
  }

  @Serializable data object Editor : DashboardScreen

  /** A dashboard's agent sessions: the list, or straight into one. */
  @Serializable
  data class AgentSessions(
    /** The section to start a session about (null: the whole dashboard). */
    val scope: EditScope? = null,
    /** With [sessionId], the dashboard that session is about (a new one's path). */
    val urlPath: String? = null,
    /** A session to open at once, such as a new dashboard just started. */
    val sessionId: String? = null,
  ) : DashboardScreen

  /** Every dashboard's waiting drafts. A draft opened from it goes back to it. */
  @Serializable data object Drafts : DashboardScreen

  /** The ready-made dashboards this home has the devices for. */
  @Serializable data object Starters : DashboardScreen

  /** One of them, drawn with the home's values, to add to Home Assistant. */
  @Serializable data class Starter(val kind: StarterDashboard.Kind) : DashboardScreen

  /** An agent's link to a draft, while its session is looked up. */
  @Serializable data class DraftLink(val sessionId: String) : DashboardScreen
}

/** The dashboard and what is open over it, the screen showing last. */
internal class DashboardBackStack(over: List<DashboardScreen> = emptyList()) {
  private val stack =
    mutableStateListOf<DashboardScreen>(DashboardScreen.Dashboard).apply { addAll(over) }

  val screens: List<DashboardScreen>
    get() = stack

  fun open(screen: DashboardScreen) {
    if (stack.last() != screen) stack.add(screen)
  }

  /**
   * Leaves [screen], for [next] if given. Does nothing unless it is the one showing: a screen is
   * still composed while it animates away, so a second Back tap must not close what is under it.
   */
  fun close(screen: DashboardScreen, next: DashboardScreen? = null) {
    if (stack.size == 1 || stack.last() != screen) return
    stack.removeAt(stack.lastIndex)
    next?.let(::open)
  }

  fun back() {
    if (stack.size > 1) stack.removeAt(stack.lastIndex)
  }

  /** Back to the dashboard, with only [screen] over it if given. */
  fun backToDashboard(screen: DashboardScreen? = null) {
    while (stack.size > 1 && stack.getOrNull(1) != screen) stack.removeAt(stack.lastIndex)
    while (stack.size > 2) stack.removeAt(stack.lastIndex)
    screen?.let(::open)
  }

  companion object {
    private val json = Json { ignoreUnknownKeys = true }

    /** As JSON: a card's config can be read and written only as that. */
    val Saver: Saver<DashboardBackStack, Any> =
      listSaver(
        save = { saved ->
          saved.stack.drop(1).map { json.encodeToString(DashboardScreen.serializer(), it) }
        },
        restore = { saved ->
          // One that can't be read (an update changed it) takes those opened from it with it.
          DashboardBackStack(
            saved
              .map { runCatching { json.decodeFromString(DashboardScreen.serializer(), it) } }
              .takeWhile { it.isSuccess }
              .map { it.getOrThrow() },
          )
        },
      )
  }
}

@Composable
internal fun rememberDashboardBackStack(): DashboardBackStack =
  rememberSaveable(saver = DashboardBackStack.Saver) { DashboardBackStack() }
