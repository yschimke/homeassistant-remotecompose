package ee.schimke.ha.embed

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

/**
 * A whole app's worth: asks for a home, then shows [content] for it, which is the template's cards
 * unless the app has a screen of its own to put them in.
 */
@Composable
fun HomeView(
  controller: HomeController,
  modifier: Modifier = Modifier,
  /** What the connection screen says the app is for. */
  introduction: String = "Connect ${controller.app.name} to your Home Assistant.",
  /** A made-up home a person can look around first, or null to not offer one. */
  preview: (() -> PreviewHome)? = null,
  colors: HomeCardColors = HomeCardColors.fromTheme(),
  onDetails: (entityId: String) -> Unit = {},
  onProblem: (String) -> Unit = {},
  content: @Composable (Home) -> Unit = { HomeCards(controller, it) },
) {
  val status by controller.status.collectAsState()
  Box(modifier.fillMaxSize()) {
    when (val now = status) {
      HomeStatus.Starting -> CircularProgressIndicator(Modifier.align(Alignment.Center))
      is HomeStatus.SignedOut ->
        ConnectHome(
          controller,
          introduction,
          now.problem,
          preview,
          Modifier.align(Alignment.Center),
        )
      is HomeStatus.SignedIn ->
        ProvideHome(controller, now.home, colors, onDetails, onProblem) { content(now.home) }
    }
  }
}

/** Every card the app shows for [home], in as many columns as fit. [header] goes above them. */
@Composable
fun HomeCards(
  controller: HomeController,
  home: Home,
  modifier: Modifier = Modifier,
  contentPadding: PaddingValues = PaddingValues(16.dp),
  minCardWidth: Dp = 320.dp,
  header: (@Composable () -> Unit)? = null,
) {
  val state by home.state.collectAsState()
  val plans = remember(controller, home) { controller.plans(home) }
  val planned by plans.collectAsState(null)
  val plan = planned
  if (!state.loaded || plan == null) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
      if (state.connection == HomeConnection.Offline) Quiet("Can't reach your home. Trying again…")
      else CircularProgressIndicator()
    }
    return
  }
  LazyVerticalStaggeredGrid(
    StaggeredGridCells.Adaptive(minCardWidth),
    modifier.fillMaxSize(),
    contentPadding = contentPadding,
    verticalItemSpacing = 12.dp,
    horizontalArrangement = Arrangement.spacedBy(12.dp),
  ) {
    if (state.connection != HomeConnection.Connected) {
      wide("offline") { Quiet("Can't reach your home. These are the last values it gave.") }
    }
    if (header != null) wide("header") { header() }
    if (plan.isEmpty) {
      wide("empty") {
        Quiet(plan.empty ?: "Nothing in your home for ${controller.app.name} yet.")
      }
    }
    plan.groups.forEachIndexed { index, group ->
      group.title?.let { title ->
        wide("title:$index") {
          Text(
            title,
            Modifier.padding(top = 8.dp),
            color = MaterialTheme.colorScheme.onSurface,
            style = MaterialTheme.typography.titleMedium,
          )
        }
      }
      items(group.items, key = { it.key }) { item ->
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          item.cards.forEach { HomeCard(it, style = plan.style) }
        }
      }
    }
  }
}

private fun androidx.compose.foundation.lazy.staggeredgrid.LazyStaggeredGridScope.wide(
  key: String,
  content: @Composable () -> Unit,
) = item(key, span = StaggeredGridItemSpan.FullLine) { content() }

@Composable
private fun Quiet(text: String) =
  Text(
    text,
    Modifier.fillMaxWidth().padding(24.dp),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium,
    textAlign = TextAlign.Center,
  )

@Composable
private fun ConnectHome(
  controller: HomeController,
  introduction: String,
  problem: String?,
  preview: (() -> PreviewHome)?,
  modifier: Modifier,
) {
  var address by rememberSaveable { mutableStateOf("") }
  var busy by remember { mutableStateOf(false) }
  val scope = rememberCoroutineScope()
  val nearby by remember(controller) { controller.platform.nearby }.collectAsState(emptyList())
  fun connect(to: String) {
    if (busy || to.isBlank()) return
    scope.launch {
      busy = true
      try {
        controller.signIn(to)
      } finally {
        busy = false
      }
    }
  }
  Column(
    modifier
      .widthIn(max = 420.dp)
      .fillMaxWidth()
      .verticalScroll(rememberScrollState())
      .padding(24.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      introduction,
      color = MaterialTheme.colorScheme.onSurface,
      style = MaterialTheme.typography.titleLarge,
      textAlign = TextAlign.Center,
    )
    Spacer(Modifier.height(8.dp))
    nearby.forEach { home ->
      OutlinedButton(
        onClick = { connect(home.address.value) },
        Modifier.fillMaxWidth(),
        enabled = !busy,
      ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
          Text(home.name)
          Text(home.address.value, style = MaterialTheme.typography.bodySmall)
        }
      }
    }
    OutlinedTextField(
      address,
      { address = it },
      Modifier.fillMaxWidth(),
      label = { Text("Home Assistant address") },
      placeholder = { Text("homeassistant.local") },
      supportingText = problem?.let { { Text(it) } },
      isError = problem != null,
      singleLine = true,
      keyboardOptions =
        KeyboardOptions(
          autoCorrectEnabled = false,
          keyboardType = KeyboardType.Uri,
          imeAction = ImeAction.Go,
        ),
      keyboardActions = KeyboardActions(onGo = { connect(address) }),
    )
    Button(
      onClick = { connect(address) },
      Modifier.fillMaxWidth(),
      enabled = !busy && address.isNotBlank(),
    ) {
      Text(if (busy) "Waiting for Home Assistant…" else "Sign in with Home Assistant")
    }
    if (preview != null) {
      TextButton(onClick = { controller.preview(preview()) }) { Text("Try it with a made-up home") }
    }
  }
}
