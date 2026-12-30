package ee.schimke.terrazzo.widget

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.CardConfig
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.core.widget.WidgetStore.DesignProblem.Kind
import ee.schimke.terrazzo.dashboard.NamedDesigns
import ee.schimke.terrazzo.terrazzoGraph
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** One line for a widget's row in Manage widgets. */
internal fun widgetDesignSummary(kind: Kind): String =
  when (kind) {
    Kind.DesignsOff -> "Design not showing: card designs are off"
    Kind.Missing -> "Design not showing: it isn't on this phone"
    Kind.NoMatch -> "Design not showing: it doesn't fit this card or style"
    Kind.NotDrawable -> "Design not showing: the home screen can't draw it"
  }

/** What is wrong, and what the person can do about it. */
internal fun widgetDesignAdvice(kind: Kind): String =
  when (kind) {
    Kind.DesignsOff ->
      "Card designs are off. Set a card design server in Settings, under Developer, to draw it."
    Kind.Missing ->
      "The design isn't on this phone. If it is private, sign in to card designs in Settings, " +
        "then try again."
    Kind.NoMatch ->
      "The design wasn't made for this card in your card style. Choose another card style in " +
        "Settings, or publish the design again."
    Kind.NotDrawable ->
      "The home screen can't draw this design, though the dashboard can. The widget works, with " +
        "its plain look."
  }

/**
 * Says that a widget shows its plain card because the design it names can't be drawn, why, and what
 * to do. [onRetry] fetches a design the phone lacks.
 */
@Composable
internal fun WidgetDesignNotice(
  problem: WidgetStore.DesignProblem,
  onRetry: (suspend () -> Unit)? = null,
) {
  val scope = rememberCoroutineScope()
  var trying by remember { mutableStateOf(false) }
  Card(
    colors =
      CardDefaults.cardColors(
        containerColor = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
      ),
    modifier = Modifier.fillMaxWidth().testTag("widget-design-notice"),
  ) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
      Text("This widget isn't showing its design", style = MaterialTheme.typography.titleMedium)
      Text(widgetDesignAdvice(problem.kind), style = MaterialTheme.typography.bodyMedium)
      // A mismatch's detail is the design's key, which only the logs view's readers know.
      if (problem.detail.isNotBlank() && problem.kind != Kind.NoMatch) {
        Text("Details: ${problem.detail}", style = MaterialTheme.typography.bodySmall)
      }
      if (onRetry != null && problem.kind == Kind.Missing) {
        TextButton(
          onClick = {
            trying = true
            scope.launch {
              try {
                onRetry()
              } finally {
                trying = false
              }
            }
          },
          enabled = !trying,
        ) {
          Text(if (trying) "Fetching the design…" else "Try again")
        }
      }
    }
  }
}

/**
 * Fetches the designs widgets name that the phone lacks. A dashboard installs the ones its cards
 * name when it is opened; a widget is drawn without one.
 */
internal object WidgetDesignInstall {
  private const val PREFS = "terrazzo.widgetDesigns"
  private const val LAST_TRY = "lastTry"

  /** The design server's list is several megabytes, and a widget may name a design that is gone. */
  private val RETRY_MS = TimeUnit.HOURS.toMillis(6)

  /** Fetches the designs [cards] name now. The caller redraws. */
  suspend fun now(context: Context, prefs: PreferencesStore, cards: List<CardConfig>) {
    val overrides = context.terrazzoGraph().cardDesignOverrideStore.overrides.value
    val named =
      cards.mapNotNullTo(NamedDesigns.namedIn(cards).toMutableSet()) {
        overrides.forCard(it)?.designId
      }
    if (named.isNotEmpty()) NamedDesigns.installAgain(context, prefs, named)
  }

  /**
   * Fetches the designs that widgets were last drawn without ([Kind.Missing]), at most every six
   * hours. A failure waits for the next time.
   */
  suspend fun whenDue(context: Context, store: WidgetStore) {
    val cards =
      store.installed.first().filter { it.designProblem?.kind == Kind.Missing }.map { it.card }
    if (cards.isEmpty()) return
    val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    val now = System.currentTimeMillis()
    if (now - prefs.getLong(LAST_TRY, 0) in 0 until RETRY_MS) return
    prefs.edit().putLong(LAST_TRY, now).apply()
    try {
      now(context, context.terrazzoGraph().preferencesStore, cards)
    } catch (cancelled: CancellationException) {
      throw cancelled
    } catch (failure: Exception) {
      android.util.Log.w("WidgetDesignInstall", "Couldn't fetch the widgets' designs", failure)
    }
  }
}
