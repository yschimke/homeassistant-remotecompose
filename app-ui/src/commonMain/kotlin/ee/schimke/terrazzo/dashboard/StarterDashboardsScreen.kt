package ee.schimke.terrazzo.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ee.schimke.ha.client.HaCommandException
import ee.schimke.ha.client.dashboard.StarterDashboard
import ee.schimke.ha.client.dashboard.starterDashboards
import ee.schimke.ha.model.Dashboard
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.icons.HaIconMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** What [StarterDashboards] offers: read once from the home, or why it couldn't be. */
sealed interface StarterDashboardsState {
  data object Loading : StarterDashboardsState

  data class Failed(val retry: () -> Unit) : StarterDashboardsState

  data class Ready(val snapshot: HaSnapshot, val starters: List<StarterDashboard>) :
    StarterDashboardsState
}

/**
 * The starters for the home [load] reads. [key] is the session or connection, and whether it is
 * connected: a first read that failed because the socket wasn't up yet runs again once it is.
 */
@Composable
fun rememberStarterDashboards(
  key: Any?,
  load: suspend () -> HaSnapshot,
): StarterDashboardsState {
  var attempt by remember { mutableIntStateOf(0) }
  var state by remember { mutableStateOf<StarterDashboardsState>(StarterDashboardsState.Loading) }
  LaunchedEffect(key, attempt) {
    if (state is StarterDashboardsState.Failed) state = StarterDashboardsState.Loading
    try {
      val snapshot = load()
      state = StarterDashboardsState.Ready(snapshot, starterDashboards(snapshot))
    } catch (e: CancellationException) {
      throw e
    } catch (_: Exception) {
      if (state !is StarterDashboardsState.Ready)
        state = StarterDashboardsState.Failed { attempt++ }
    }
  }
  return state
}

/**
 * The ready-made dashboards this home has the devices for, each opened with [onOpen] to look at
 * before anything is saved. [firstRun] is a home with no dashboard Terrazzo can draw, as every new
 * Home Assistant is: its Overview is put together by Home Assistant's web page, with nothing saved
 * for another app to read. There this is the whole screen, and says so.
 */
@Composable
fun StarterDashboardList(
  state: StarterDashboardsState,
  onOpen: (StarterDashboard.Kind) -> Unit,
  modifier: Modifier = Modifier,
  firstRun: Boolean = false,
  contentPadding: PaddingValues = PaddingValues(0.dp),
) {
  Box(
    modifier
      .fillMaxSize()
      .verticalScroll(rememberScrollState())
      .padding(contentPadding)
      .consumeWindowInsets(contentPadding),
    contentAlignment = Alignment.TopCenter,
  ) {
    Column(
      Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      if (firstRun)
        Text(
          "Pick your first dashboard",
          style = MaterialTheme.typography.headlineSmall,
          modifier = Modifier.semantics { heading() },
        )
      Text(
        "Filled in with the devices in your home. Look first: nothing is saved until you add it.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
      )
      when (state) {
        StarterDashboardsState.Loading -> CircularProgressIndicator()
        is StarterDashboardsState.Failed -> {
          Text("Couldn't read your home's devices.")
          Button(onClick = state.retry) { Text("Try again") }
        }
        is StarterDashboardsState.Ready -> {
          if (state.starters.isEmpty())
            Text(
              "No lights, thermostats, locks or sensors found yet. Add devices in Home Assistant, " +
                "then come back.",
            )
          state.starters.forEach { StarterRow(it) { onOpen(it.kind) } }
        }
      }
      if (firstRun)
        Text(
          "Home Assistant's own Overview is drawn by its web page, so it can't be opened here. " +
            "Dashboards you make in Home Assistant appear here by themselves.",
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
  }
}

@Composable
private fun StarterRow(starter: StarterDashboard, onClick: () -> Unit) {
  OutlinedCard(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
    Row(
      Modifier.padding(16.dp),
      horizontalArrangement = Arrangement.spacedBy(16.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      HaIconMap.mdi(starter.kind.icon)?.let {
        Icon(it, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
      }
      Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(starter.kind.title, style = MaterialTheme.typography.titleMedium)
        Text(starter.kind.about, style = MaterialTheme.typography.bodyMedium)
        Text(
          starter.contents,
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

/**
 * One starter with the home's current values, and **Add to Home Assistant**. [add] saves it there
 * as a dashboard of its own and returns its address, which [onAdded] gets. Home Assistant lets only
 * administrators add dashboards, and its refusal is said here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StarterDashboardPreview(
  starter: StarterDashboard,
  snapshot: HaSnapshot,
  add: suspend (StarterDashboard) -> String,
  onAdded: (urlPath: String) -> Unit,
  onBack: () -> Unit,
  renderDashboard: @Composable (Dashboard, HaSnapshot, PaddingValues) -> Unit,
) {
  val scope = rememberCoroutineScope()
  var adding by remember(starter) { mutableStateOf(false) }
  var problem by remember(starter) { mutableStateOf<String?>(null) }
  val dashboard = remember(starter) { checkNotNull(previewDashboard(starter.config)) }
  Scaffold(
    topBar = {
      TopAppBar(
        title = {
          Text(starter.kind.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
        },
        navigationIcon = {
          IconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
          }
        },
      )
    },
    bottomBar = {
      Surface(tonalElevation = 3.dp) {
        Column(
          Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
          verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
          val said = problem
          Text(
            said ?: "A preview: tapping its cards does nothing yet.",
            style = MaterialTheme.typography.bodySmall,
            color =
              if (said != null) MaterialTheme.colorScheme.error
              else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
          )
          Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
              enabled = !adding,
              onClick = {
                adding = true
                problem = null
                scope.launch {
                  try {
                    onAdded(add(starter))
                  } catch (e: CancellationException) {
                    throw e
                  } catch (e: Exception) {
                    problem = addProblem(e)
                  } finally {
                    adding = false
                  }
                }
              },
            ) {
              Text(if (adding) "Adding…" else "Add to Home Assistant")
            }
            TextButton(onClick = onBack) { Text("Not this one") }
          }
        }
      }
    },
  ) { padding ->
    renderDashboard(dashboard, snapshot, padding)
  }
}

internal fun addProblem(e: Exception): String =
  when {
    (e as? HaCommandException)?.code == "unauthorized" ->
      "Only an administrator can add dashboards. Ask yours to add this one."
    e is HaCommandException -> "Home Assistant didn't add it: ${e.reason}"
    else -> "Couldn't reach Home Assistant. Try again."
  }
