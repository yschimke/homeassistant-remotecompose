package ee.schimke.terrazzo.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ActivityKey
import ee.schimke.ha.design.CardDesignScope
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.DarkModePref
import ee.schimke.terrazzo.core.prefs.ThemeChoice
import ee.schimke.terrazzo.core.session.DemoData
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.devices.DeviceApp
import ee.schimke.terrazzo.devices.DeviceAppWidgets
import ee.schimke.terrazzo.ui.TerrazzoTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * Changes a placed launcher widget: what the launcher opens from the widget's long-press
 * ("Reconfigure", or the widget's settings), as the provider metadata's `configure` activity, and
 * what a row of the app's Widgets screen opens.
 *
 * The preview draws the widget at the size the launcher reports for it ([WidgetSizing]), not at a
 * size picked here: a placed widget's size is the launcher's. Saving rewrites the widget's row in
 * [WidgetStore] and re-renders it.
 *
 * Placing a widget needs no configuration (`configuration_optional`): the app pins it with its card
 * already chosen. Exported because the launcher starts it; a widget id that isn't one of this app's
 * placed widgets closes it.
 */
@ContributesIntoMap(
  AppScope::class,
  binding<Activity>(),
)
@ActivityKey
class WidgetConfigureActivity(
  private val widgetStore: WidgetStore,
  private val offlineCache: ee.schimke.terrazzo.core.cache.OfflineCache,
  private val preferencesStore: ee.schimke.terrazzo.core.prefs.PreferencesStore,
  private val cardDesignOverrideStore: ee.schimke.terrazzo.dashboard.CardDesignOverrideStore,
) : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val widgetId =
      intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
    // Backing out leaves the widget as it was.
    setResult(Activity.RESULT_CANCELED, resultIntent(widgetId))
    val manager = AppWidgetManager.getInstance(this)
    val app = DeviceAppWidgets.appOf(this, widgetId)
    val ours =
      app != null ||
        manager.getAppWidgetInfo(widgetId)?.provider == LauncherWidgetSpec.componentName(this)
    if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID || !ours) {
      finish()
      return
    }
    enableEdgeToEdge()
    lifecycleScope.launch {
      // A device app's widget may be opened here before the launcher first asked it to draw.
      val entry =
        if (app == null) widgetStore.get(widgetId)
        else
          withContext(Dispatchers.IO) {
            val stored = widgetStore.get(widgetId)
            DeviceAppWidgets.current(this@WidgetConfigureActivity, widgetId, stored)?.takeIf {
              it.baseUrl.isNotEmpty()
            }
          }
      val snapshot =
        entry?.let {
          if (DemoData.isDemo(it.baseUrl)) DemoData.snapshot()
          else offlineCache.latestSnapshot(it.baseUrl)
        } ?: HaSnapshot()
      val size = WidgetSizing.forWidgetCapture(manager, widgetId)
      setContent {
        val themeChoice by
          preferencesStore.themeChoice.collectAsStateWithLifecycle(
            initialValue = ThemeChoice.Default,
          )
        val darkPref by
          preferencesStore.darkMode.collectAsStateWithLifecycle(
            initialValue = DarkModePref.Follow,
          )
        TerrazzoTheme(themeChoice, darkPref) {
          // Previews an edit in the widget's own style: a card's style override is keyed by its
          // whole config, so a renamed card would otherwise lose it until saved.
          val capture: WidgetPreviewCapture = { ctx, url, card, state, previewSize ->
            TerrazzoWidgetProvider()
              .renderPreview(
                ctx,
                url,
                card,
                state,
                previewSize,
                styleCard = entry?.card ?: card,
                onDesign = ::onDesign,
              )
          }
          CompositionLocalProvider(LocalWidgetPreviewCapture provides capture) {
            WidgetConfigureScreen(
              entry = entry,
              snapshot = snapshot,
              size = size,
              onClose = ::finish,
              onSave = { card, live, automatic -> save(widgetId, entry!!, card, live, automatic) },
              app = app,
              onRetryDesign = {
                entry?.let {
                  WidgetDesignInstall.now(applicationContext, preferencesStore, listOf(it.card))
                }
                refresh(applicationContext, widgetId)
              },
            )
          }
        }
      }
    }
  }

  private fun save(
    widgetId: Int,
    entry: WidgetStore.Entry,
    card: CardConfig,
    live: Boolean,
    automatic: Boolean,
  ) {
    lifecycleScope.launch {
      // The renamed card keeps the style the user picked for it.
      cardDesignOverrideStore.overrides.value.at(CardDesignScope.Card, entry.card)?.let {
        cardDesignOverrideStore.set(CardDesignScope.Card, card, it)
      }
      widgetStore.put(
        widgetId,
        entry.baseUrl,
        card,
        live,
        entry.origin,
        entry.deviceApp?.copy(automatic = automatic),
      )
      refresh(applicationContext, widgetId)
      setResult(Activity.RESULT_OK, resultIntent(widgetId))
      finish()
    }
  }

  companion object {
    /** Opens the editor for [widgetId], from the app's own Widgets screen. */
    fun intent(context: Context, widgetId: Int): Intent =
      Intent(context, WidgetConfigureActivity::class.java)
        .setAction(AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

    private fun resultIntent(widgetId: Int) =
      Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)

    /** Asks the provider to re-render [widgetId] from its saved row. */
    private fun refresh(context: Context, widgetId: Int) {
      context.sendBroadcast(
        Intent(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
          .setComponent(LauncherWidgetSpec.componentName(context))
          .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId)),
      )
    }
  }
}

/**
 * The editor's content: the widget at its home screen [size], its label, and whether it keeps up
 * with Home Assistant while the app is closed (live updates, off by default). With no [entry] (a
 * widget added from the system picker, which no card was chosen for) it says how to add one. A
 * device [app]'s widget has the cards the app can show in place of a label.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetConfigureScreen(
  entry: WidgetStore.Entry?,
  snapshot: HaSnapshot,
  size: WidgetSizeDp,
  onClose: () -> Unit,
  onSave: (card: CardConfig, liveUpdates: Boolean, automatic: Boolean) -> Unit,
  onRetryDesign: (suspend () -> Unit)? = null,
  app: DeviceApp? = null,
) {
  Scaffold(
    topBar = {
      TopAppBar(
        title = { Text(if (app == null) "Edit widget" else "${app.name} widget") },
        navigationIcon = {
          IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Close") }
        },
      )
    },
  ) { padding ->
    Column(
      Modifier.fillMaxSize()
        .padding(padding)
        .consumeWindowInsets(padding)
        .imePadding()
        .verticalScroll(rememberScrollState())
        .padding(24.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      if (entry == null) {
        Text(
          if (app != null) "Sign in to Home Assistant in Terrazzo to set this widget up."
          else
            "This widget isn't showing a card yet. Long-press a card on a dashboard in the app " +
              "and choose Add to home screen.",
          style = MaterialTheme.typography.bodyLarge,
        )
        return@Column
      }
      val savedName = remember(entry) { entry.card.raw.string("name").orEmpty() }
      // Kept across rotation: the activity reloads the saved entry, not the draft.
      val nameState =
        androidx.compose.runtime.key(entry) {
          androidx.compose.foundation.text.input.rememberTextFieldState(initialText = savedName)
        }
      val name = nameState.text.toString()
      val choices = remember(app, snapshot) { app?.let { DeviceAppWidgets.choices(it, snapshot) } }
      // The card the person picked, by its place in [choices]; null leaves it to the app.
      var chosen by
        rememberSaveable(entry) {
          mutableStateOf(
            choices?.indexOf(entry.card)?.takeIf { it >= 0 && entry.deviceApp?.automatic == false },
          )
        }
      // One whose device is gone from the home: it stays until another is picked.
      var kept by
        rememberSaveable(entry) {
          mutableStateOf(entry.deviceApp?.automatic == false && chosen == null)
        }
      val automatic = app != null && chosen == null && !kept
      val edited =
        remember(entry, name, chosen, kept) {
          when {
            app == null -> entry.card.withLabel(name)
            kept -> entry.card
            else -> chosen?.let { choices?.getOrNull(it) } ?: DeviceAppWidgets.pick(app, snapshot)
          }
        }
      WidgetPreparationPreview(
        entry.baseUrl,
        edited,
        snapshot,
        fixedSize = size,
        onRetryDesign = onRetryDesign,
      ) {}
      if (app == null)
        OutlinedTextField(
          state = nameState,
          label = { Text("Label (optional)") },
          placeholder = { Text("The entity's own name") },
          supportingText = { Text("Only this widget. Your dashboard stays as it is.") },
          lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
          keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
          modifier = Modifier.fillMaxWidth(),
        )
      else if (choices.orEmpty().size > 1 || !automatic)
        DeviceAppCardChoice(
          titles = choices.orEmpty().map { DeviceAppWidgets.title(it, snapshot) },
          chosen = chosen,
          automatic = automatic,
          onChoose = {
            chosen = it
            kept = false
          },
        )
      var live by rememberSaveable(entry) { mutableStateOf(entry.liveUpdates) }
      LiveUpdatesRow(checked = live, onCheckedChange = { live = it })
      Button(
        onClick = { onSave(edited, live, automatic) },
        enabled =
          edited != entry.card ||
            live != entry.liveUpdates ||
            (app != null && automatic != entry.deviceApp?.automatic),
        modifier = Modifier.fillMaxWidth(),
      ) {
        Text("Save")
      }
    }
  }
}

/** Which of a device app's cards its widget shows: the app's own pick, or always the same one. */
@Composable
private fun DeviceAppCardChoice(
  titles: List<String>,
  chosen: Int?,
  automatic: Boolean,
  onChoose: (Int?) -> Unit,
) {
  @Composable
  fun Choice(title: String, summary: String?, selected: Boolean, index: Int?) =
    ListItem(
      headlineContent = { Text(title) },
      supportingContent = summary?.let { { Text(it) } },
      leadingContent = { RadioButton(selected = selected, onClick = null) },
      modifier =
        Modifier.selectable(selected, role = Role.RadioButton, onClick = { onChoose(index) }),
    )
  Column(Modifier.selectableGroup()) {
    Choice("Automatic", "The app picks what to show.", automatic, null)
    titles.forEachIndexed { index, title -> Choice(title, null, chosen == index, index) }
  }
}

/**
 * A widget's live updates switch: off, it updates while the app is running and from the routine
 * refresh ([WidgetRoutineRefreshWorker]); on, a visible change in Home Assistant also wakes the app
 * to redraw it (`docs/architecture/live-widget-updates.md`).
 */
@Composable
internal fun LiveUpdatesRow(checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
  ListItem(
    headlineContent = { Text("Live updates") },
    supportingContent = {
      Text(
        "Off, it updates while the app is running and about every 30 minutes. On, Home " +
          "Assistant wakes the app as soon as it visibly changes, which uses some battery.",
      )
    },
    trailingContent = { Switch(checked = checked, onCheckedChange = null) },
    modifier =
      Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
  )
}

/**
 * [this] card with its `name` set to [label], or with no `name` of its own when [label] is blank.
 */
internal fun CardConfig.withLabel(label: String): CardConfig {
  val trimmed = label.trim()
  if (trimmed == raw.string("name").orEmpty()) return this
  val rest = raw - "name"
  return copy(
    raw = JsonObject(if (trimmed.isEmpty()) rest else rest + ("name" to JsonPrimitive(trimmed))),
  )
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
