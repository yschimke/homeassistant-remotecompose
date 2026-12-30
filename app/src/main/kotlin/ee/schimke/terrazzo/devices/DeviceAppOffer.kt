package ee.schimke.terrazzo.devices

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.LocalTerrazzoGraph
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun rememberDeviceAppOffer(): DeviceAppOffer {
  val context = LocalContext.current
  val preferences = LocalTerrazzoGraph.current.preferencesStore
  val scope = rememberCoroutineScope()
  return remember(context, preferences, scope) { DeviceAppOffer(context, preferences, scope) }
}

/**
 * Offers a device app where its device is looked at or used on a dashboard ([used]). Each is
 * offered until it is answered, and never again after: Settings lists them all.
 */
@Stable
internal class DeviceAppOffer(
  private val context: Context,
  private val preferences: PreferencesStore,
  private val scope: CoroutineScope,
) {
  var offered: DeviceApp? by mutableStateOf(null)
    private set

  fun used(entityId: String, snapshot: HaSnapshot?) {
    if (offered != null || snapshot == null) return
    scope.launch {
      offered =
        DeviceApps.toOffer(
          entityId,
          snapshot,
          preferences.deviceAppLaunchers.first(),
          preferences.deviceAppOffers.first(),
          System.currentTimeMillis(),
        )
    }
  }

  private fun answer(app: DeviceApp, add: Boolean) {
    offered = null
    scope.launch {
      preferences.markDeviceAppOffered(app.id, System.currentTimeMillis())
      if (!add) return@launch
      DeviceApps.setLauncher(context.applicationContext, preferences, app, on = true)
      DeviceApps.open(context, app)
    }
  }

  @Composable
  fun Card(modifier: Modifier) {
    val app = offered ?: return
    DeviceAppOfferCard(
      app,
      onAdd = { answer(app, add = true) },
      onNotNow = { answer(app, add = false) },
      modifier,
    )
  }
}

@Composable
internal fun DeviceAppOfferCard(
  app: DeviceApp,
  onAdd: () -> Unit,
  onNotNow: () -> Unit,
  modifier: Modifier = Modifier,
) {
  ElevatedCard(
    modifier.widthIn(max = 480.dp).fillMaxWidth(),
    colors =
      CardDefaults.elevatedCardColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
      ),
    elevation = CardDefaults.elevatedCardElevation(defaultElevation = 6.dp),
  ) {
    Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp)) {
      Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
          painterResource(app.icon),
          contentDescription = null,
          // The launcher icon's own safe zone is around the mark.
          Modifier.size(56.dp),
          tint = app.sample.accent,
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
          Text("${app.name} can be its own app", style = MaterialTheme.typography.titleMedium)
          Text(
            "${app.summary} One page, with an icon beside Terrazzo's and widgets of its own.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodyMedium,
          )
        }
      }
      Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
      ) {
        TextButton(onClick = onNotNow) { Text("Not now") }
        Button(onClick = onAdd) { Text("Add app") }
      }
    }
  }
}
