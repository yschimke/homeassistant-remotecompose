package ee.schimke.terrazzo.core.prefs

import android.content.Context
import androidx.datastore.core.DataMigration
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.ha.client.design.UsageSharing
import ee.schimke.terrazzo.core.di.AppScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * User-selectable night-mode preference, layered above the system setting so users can force dark
 * or light regardless of the system value. `Follow` is the default on mobile; Wear and TV ignore it
 * (they are dark-only / light-only respectively).
 */
enum class DarkModePref {
  Follow,
  Light,
  Dark,
}

/**
 * The palette the app (and Classic cards) draw in: Material 3's dynamic colours, or one of the
 * curated Terrazzo palettes. Not chosen on its own any more: it follows the [ThemeChoice] (the
 * Terrazzo palettes are Classic's variants). The string values here match `ThemeStyle.name` in the
 * rc-components module so the two tables stay in sync without an explicit mapper.
 */
enum class ThemePref {
  Material3,
  TerrazzoHome,
  TerrazzoMushroom,
  TerrazzoMinimalist,
  TerrazzoKiosk,
}

/**
 * How dashboard cards are drawn: [Classic] keeps the cards' own look in the [ThemePref] palette;
 * the others are uber themes (`HaUberTheme` in rc-components, matched by [id]) that bring their own
 * palette, shapes, typeface and instrument designs. Chosen through [ThemeChoice], whose designs
 * these are (with Material 3 beside them).
 */
enum class CardStylePref(val id: String) {
  Classic("classic"),
  HomeAssistant("home-assistant"),
  Expressive("expressive"),
  Trinitron("trinitron"),
  Lcd("lcd"),
  Braun("braun"),
  Nixie("nixie"),
  Console("console"),
  Ikea("ikea"),
  Mushroom("mushroom"),
  Bubble("bubble"),
  Minimalist("minimalist"),
  Cupertino("cupertino"),
  Catppuccin("catppuccin"),
  Obsidian("obsidian"),
  Noctis("noctis"),
  Lcars("lcars"),
  Arctic("arctic"),
  Aeon("aeon"),
  // Theme kits: tokens over a bespoke style (docs/architecture/theme-kits.md).
  EvDash("ev-dash"),
  Aurora("aurora"),
  Engineered("engineered"),
  Cockpit("cockpit"),
  RuggedDigital("rugged"),
}

/**
 * The colours launcher widgets draw their cards in. [System] (the default) keeps the launcher's own
 * colours, with the card style's instruments, type, shapes and ink on them; [App] draws the card
 * style with its palette, as on the dashboard.
 */
enum class LauncherColoursPref {
  System,
  App,
}

/**
 * Where widgets' card fonts (Rugged Digital's Digital-7 and G-SPOT, which no widget host can load)
 * are drawn as bitmap fonts. [Server] (the default) asks the design server, and sends it only
 * value-free design templates, never a card's own contents; [OnDevice] draws them on the phone, for
 * every widget and offline, from the card fonts the app has cached; [Off] leaves widgets in their
 * theme's own face.
 */
enum class WidgetCardFontsPref {
  Server,
  OnDevice,
  Off,
}

/** Which device apps were offered to the person, each once, and when the last was answered. */
data class DeviceAppOffers(val offered: Set<String>, val lastAtMs: Long)

/**
 * Small app-level preferences. Demo-mode flag plus the theme choice (a design and its variant,
 * [ThemeChoice]) and dark-mode preference. Reads are `Flow`s so the UI recomposes when the user
 * flips a switch in Settings; widget refresh takes a one-shot read at update time.
 */
@SingleIn(AppScope::class)
@Inject
class PreferencesStore(private val context: Context) {

  /**
   * Whether the app shows the made-up home. Only test builds can turn it on; earlier versions
   * offered it to everyone, and [LeaveDemo] turned it off for whoever was using it.
   */
  val demoMode: Flow<Boolean>
    get() = context.store.data.map { it[DEMO_KEY] ?: false }

  suspend fun demoModeNow(): Boolean = demoMode.first()

  suspend fun setDemoMode(enabled: Boolean) {
    context.store.edit { it[DEMO_KEY] = enabled }
  }

  /**
   * True once, after [LeaveDemo] found the demo in use: what it left elsewhere is to be cleared.
   */
  suspend fun takeLeftDemo(): Boolean {
    var left = false
    context.store.edit {
      left = it[LEFT_DEMO_KEY] == true
      it[LEFT_DEMO_KEY] = false
    }
    return left
  }

  /**
   * The one theme choice ([ThemeChoice]): a design and, where it has them, its variant. An install
   * from before the design list has none stored yet and reads its old palette and card style
   * settings as one ([ThemeChoice.fromLegacy]); those keys are left in place, never written again.
   */
  val themeChoice: Flow<ThemeChoice>
    get() = context.store.data.map(::themeChoiceOf)

  suspend fun themeChoiceNow(): ThemeChoice = themeChoice.first()

  suspend fun setThemeChoice(choice: ThemeChoice) {
    val normalized = choice.normalized()
    context.store.edit {
      it[THEME_DESIGN_KEY] = normalized.design
      if (normalized.variant == null) it.remove(THEME_VARIANT_KEY)
      else it[THEME_VARIANT_KEY] = normalized.variant
    }
  }

  /** The palette the app (and Classic cards) draw in: [ThemeChoice.palette] of [themeChoice]. */
  val themeStyle: Flow<ThemePref>
    get() = themeChoice.map { it.palette }

  suspend fun themeStyleNow(): ThemePref = themeStyle.first()

  /** How dashboard cards are drawn: [ThemeChoice.cardStyle] of [themeChoice]. */
  val cardStyle: Flow<CardStylePref>
    get() = themeChoice.map { it.cardStyle }

  /** Chooses the design that draws cards in [style] ([ThemeChoice.of]). */
  suspend fun setCardStyle(style: CardStylePref) {
    setThemeChoice(ThemeChoice.of(style))
  }

  val launcherColours: Flow<LauncherColoursPref>
    get() =
      context.store.data.map { prefs ->
        prefs[LAUNCHER_COLOURS_KEY]?.let {
          runCatching { LauncherColoursPref.valueOf(it) }.getOrNull()
        } ?: LauncherColoursPref.System
      }

  suspend fun setLauncherColours(colours: LauncherColoursPref) {
    context.store.edit { it[LAUNCHER_COLOURS_KEY] = colours.name }
  }

  val widgetCardFonts: Flow<WidgetCardFontsPref>
    get() =
      context.store.data.map { prefs ->
        prefs[WIDGET_CARD_FONTS_KEY]?.let {
          runCatching { WidgetCardFontsPref.valueOf(it) }.getOrNull()
        } ?: WidgetCardFontsPref.Server
      }

  suspend fun setWidgetCardFonts(fonts: WidgetCardFontsPref) {
    context.store.edit { it[WIDGET_CARD_FONTS_KEY] = fonts.name }
  }

  val darkMode: Flow<DarkModePref>
    get() =
      context.store.data.map { prefs ->
        prefs[DARK_KEY]?.let { runCatching { DarkModePref.valueOf(it) }.getOrNull() }
          ?: DarkModePref.Follow
      }

  suspend fun darkModeNow(): DarkModePref = darkMode.first()

  suspend fun setDarkMode(mode: DarkModePref) {
    context.store.edit { it[DARK_KEY] = mode.name }
  }

  /**
   * Opt-in to the experimental Compose 1.11 `Grid` API for the dashboard's side-by-side sections
   * grid. Off by default so the shared HA sections-grid layout keeps shipping; flip from Settings
   * to evaluate the `Grid`'s own auto-placement (fed the same column count and spans) against it.
   * Only views whose sections sit side by side differ; one-column views render the same either way.
   */
  val experimentalGridLayout: Flow<Boolean>
    get() = context.store.data.map { it[GRID_LAYOUT_KEY] ?: false }

  suspend fun setExperimentalGridLayout(enabled: Boolean) {
    context.store.edit { it[GRID_LAYOUT_KEY] = enabled }
  }

  /**
   * Collapsed-section mode for long single-column dashboards. When on, a view opens with only its
   * first section expanded and the rest collapsed to their headings. Defaults to off: every section
   * starts open, and the dashboard's section tabs are the way around a long one. Wide /
   * side-by-side layouts ignore this — the whole point there is to show every section at once.
   */
  val collapsedMode: Flow<Boolean>
    get() = context.store.data.map { it[COLLAPSED_MODE_KEY] ?: false }

  suspend fun setCollapsedMode(enabled: Boolean) {
    context.store.edit { it[COLLAPSED_MODE_KEY] = enabled }
  }

  /**
   * Hidden debug surface that exposes the in-memory [ee.schimke.terrazzo.core.logs.LogStore] buffer
   * (WebSocket data updates touching dashboard entities, connect / disconnect events,
   * locally-dispatched service calls). Off by default; the toggle lives in Settings and the
   * corresponding overflow-menu entry only appears while it's on.
   */
  /**
   * The room the user picked on the room controls (a Home Assistant area id), or null to follow
   * [roomTracker] and presence sensors.
   */
  val roomPicked: Flow<String?>
    get() = context.store.data.map { it[ROOM_PICKED_KEY] }

  suspend fun setRoomPicked(areaId: String?) {
    context.store.edit {
      if (areaId == null) it.remove(ROOM_PICKED_KEY) else it[ROOM_PICKED_KEY] = areaId
    }
  }

  /**
   * The entity whose state says which room the user is in (Bermuda's `sensor.<phone>_area`, an
   * ESPresense sensor), or null for none.
   */
  val roomTracker: Flow<String?>
    get() = context.store.data.map { it[ROOM_TRACKER_KEY] }

  suspend fun setRoomTracker(entityId: String?) {
    context.store.edit {
      if (entityId == null) it.remove(ROOM_TRACKER_KEY) else it[ROOM_TRACKER_KEY] = entityId
    }
  }

  /**
   * Controls pinned to places in the room on an XR headset, as the room controls encode them (a
   * JSON list of anchor id, Home Assistant instance and entity); null before the first pin.
   */
  val roomPins: Flow<String?>
    get() = context.store.data.map { it[ROOM_PINS_KEY] }

  /**
   * Replaces the stored pins with [update] of what is stored now, in one edit: two pins made in
   * quick succession each see the other, never a list read before it landed.
   */
  suspend fun updateRoomPins(update: (encoded: String?) -> String) {
    context.store.edit { it[ROOM_PINS_KEY] = update(it[ROOM_PINS_KEY]) }
  }

  /**
   * Developer mode, unlocked by tapping the version in Settings seven times: Settings then shows
   * its Developer section (debug aids, the design server, early updates) and card settings offer
   * their Lovelace JSON. Off by default; turned back off from that section.
   */
  val developerMode: Flow<Boolean>
    get() = context.store.data.map { it[DEVELOPER_MODE_KEY] ?: false }

  suspend fun setDeveloperMode(enabled: Boolean) {
    context.store.edit { it[DEVELOPER_MODE_KEY] = enabled }
  }

  /**
   * Whether a card's actions offer Card Studio even with no AI agent connected (Settings →
   * Designers). Off by default: without it the studio is offered as "Ask your agent", only while an
   * agent is connected.
   */
  val cardStudioEntry: Flow<Boolean>
    get() = context.store.data.map { it[CARD_STUDIO_ENTRY_KEY] ?: false }

  suspend fun setCardStudioEntry(enabled: Boolean) {
    context.store.edit { it[CARD_STUDIO_ENTRY_KEY] = enabled }
  }

  val logsViewEnabled: Flow<Boolean>
    get() = context.store.data.map { it[LOGS_VIEW_KEY] ?: false }

  suspend fun setLogsViewEnabled(enabled: Boolean) {
    context.store.edit { it[LOGS_VIEW_KEY] = enabled }
  }

  /**
   * Haptic feedback when a card action is sent: a toggle-on / toggle-off tick for switches, a key
   * tap for keypads, a reject buzz when an action is dropped or fails. On by default; the system's
   * own "touch feedback" setting still applies on top.
   */
  val haptics: Flow<Boolean>
    get() = context.store.data.map { it[HAPTICS_KEY] ?: true }

  suspend fun setHaptics(enabled: Boolean) {
    context.store.edit { it[HAPTICS_KEY] = enabled }
  }

  /**
   * Quiet interface sounds for the same moments as [haptics], voiced to the card style (a
   * mechanical switch for the Console desk, a digital beep for LCD and Trinitron, a soft tick
   * otherwise). Off by default, and silent whenever the ringer is not in normal mode.
   */
  val interfaceSounds: Flow<Boolean>
    get() = context.store.data.map { it[SOUNDS_KEY] ?: false }

  suspend fun setInterfaceSounds(enabled: Boolean) {
    context.store.edit { it[SOUNDS_KEY] = enabled }
  }

  /**
   * Debug aid: flash each dashboard card whenever the entity state it renders changes. The host
   * watches the polled snapshot for every entity a card references (see
   * [ee.schimke.terrazzo.core.logs.referencedEntities]) and, on a value change, paints a brief
   * fading highlight over that card's slot. Off by default; pairs well with demo mode (which
   * animates values every ~1s) to see which cards are live. In-memory only — it changes nothing
   * about the rendered document.
   */
  val flashOnDataChange: Flow<Boolean>
    get() = context.store.data.map { it[FLASH_ON_CHANGE_KEY] ?: false }

  suspend fun setFlashOnDataChange(enabled: Boolean) {
    context.store.edit { it[FLASH_ON_CHANGE_KEY] = enabled }
  }

  /**
   * Debug aid: a card that names a design the app couldn't install says why, on the card, instead
   * of drawing its plain look silently. Off by default.
   */
  val showDesignMisses: Flow<Boolean>
    get() = context.store.data.map { it[SHOW_DESIGN_MISSES_KEY] ?: false }

  suspend fun setShowDesignMisses(enabled: Boolean) {
    context.store.edit { it[SHOW_DESIGN_MISSES_KEY] = enabled }
  }

  /**
   * Debug aid: overlay a translucent grid of the live data the current dashboard's cards consume —
   * one row per referenced entity, showing the entity id (key), its current state (value), and how
   * long ago that value last changed. Off by default; the grid floats above the dashboard and
   * updates in place as snapshots arrive. In-memory only.
   */
  val dataGridOverlay: Flow<Boolean>
    get() = context.store.data.map { it[DATA_GRID_OVERLAY_KEY] ?: false }

  suspend fun setDataGridOverlay(enabled: Boolean) {
    context.store.edit { it[DATA_GRID_OVERLAY_KEY] = enabled }
  }

  /**
   * Permanent write mode. When off (the default), every cold start seeds the dashboard write/read
   * chip with Read, so a relaunch never silently leaves the app capable of firing service calls.
   * When on, cold start seeds with Write — opt-in for users who trust their device + workflow.
   * Independent of the in-session chip toggle: flipping the chip overrides the seed for the current
   * process.
   */
  val permanentWriteMode: Flow<Boolean>
    get() = context.store.data.map { it[PERMANENT_WRITE_KEY] ?: false }

  suspend fun setPermanentWriteMode(enabled: Boolean) {
    context.store.edit { it[PERMANENT_WRITE_KEY] = enabled }
  }

  /**
   * The dashboard the user last opened. Drives auto-launch: on cold start,
   * [ee.schimke.terrazzo.MainActivity] reads this once and seeds the dashboard nav-state, so a
   * single-dashboard or 2-3 favourites user lands directly on their content rather than the picker.
   *
   * Encoding:
   * - **`null`** (key absent) — never opened a dashboard. Show the picker.
   * - **[DEFAULT_DASHBOARD_SENTINEL]** — last dashboard was HA's unnamed default (whose `urlPath`
   *   is `null` over the wire). We can't distinguish "user hasn't picked" from "user picked the
   *   default" if both encoded as `null`, so the default gets a sentinel string.
   * - any other string — the named dashboard's `urlPath`.
   */
  val lastViewedDashboard: Flow<String?>
    get() = context.store.data.map { it[LAST_VIEWED_KEY] }

  suspend fun lastViewedDashboardNow(): String? = lastViewedDashboard.first()

  /**
   * Persist the dashboard the user just opened. Pass `null` for HA's default dashboard (which has
   * no `urlPath`); the store encodes it as [DEFAULT_DASHBOARD_SENTINEL] so a subsequent
   * [lastViewedDashboardNow] read can tell "default dashboard" apart from "never opened anything".
   */
  suspend fun setLastViewedDashboard(urlPath: String?) {
    context.store.edit { it[LAST_VIEWED_KEY] = urlPath ?: DEFAULT_DASHBOARD_SENTINEL }
  }

  /**
   * Forget the last dashboard. Called on sign-out / demo toggle so a fresh session doesn't
   * auto-jump into a dashboard from the previous instance — that dashboard might not exist on the
   * new one. The next session starts from its default dashboard.
   */
  suspend fun clearLastViewedDashboard() {
    context.store.edit { it.remove(LAST_VIEWED_KEY) }
  }

  /**
   * The set of dashboards the user has chosen to surface in the picker and the top-bar switcher. A
   * `null` value means no filter has been saved: offer every supported dashboard. Management is
   * optional and available from the dashboard's overflow menu.
   *
   * Encoding mirrors [lastViewedDashboard]: HA's default dashboard (`urlPath = null` over the wire)
   * is stored as [DEFAULT_DASHBOARD_SENTINEL] so it round-trips through a `Set<String>` cleanly.
   */
  val selectedDashboardUrls: Flow<Set<String>?>
    get() =
      context.store.data.map { prefs ->
        if (SELECTED_DASHBOARDS_KEY !in prefs) null
        else prefs[SELECTED_DASHBOARDS_KEY]!!.split('\n').filter { it.isNotEmpty() }.toSet()
      }

  suspend fun selectedDashboardUrlsNow(): Set<String>? = selectedDashboardUrls.first()

  /**
   * Persist the user's dashboard choices. Each `urlPath` is encoded as itself; the built-in
   * (default) dashboard uses [DEFAULT_DASHBOARD_SENTINEL]. The stored string is a `\n`-joined list;
   * HA url_paths are `[a-z0-9_-]+` so newline can't appear inside an entry.
   */
  suspend fun setSelectedDashboardUrls(urls: Set<String>) {
    context.store.edit { it[SELECTED_DASHBOARDS_KEY] = urls.joinToString("\n") }
  }

  /**
   * Forget the dashboard selection. Called on sign-out / demo toggle so the next session re-runs
   * selection against whatever dashboards the new instance exposes.
   */
  suspend fun clearSelectedDashboardUrls() {
    context.store.edit { it.remove(SELECTED_DASHBOARDS_KEY) }
  }

  /**
   * The cross-device prompts (install the watch app on a watch, set up a Wear widget) the user has
   * already been shown, by key — each is offered once, then stays reachable from the overflow menu
   * and the Wear widgets screen.
   */
  val wearPromptsShown: Flow<Set<String>>
    get() = context.store.data.map { it[WEAR_PROMPTS_SHOWN_KEY].orEmpty() }

  suspend fun markWearPromptShown(key: String) {
    context.store.edit { it[WEAR_PROMPTS_SHOWN_KEY] = it[WEAR_PROMPTS_SHOWN_KEY].orEmpty() + key }
  }

  /** The device apps (WLED, Now Playing…) with a launcher icon of their own, by id. */
  val deviceAppLaunchers: Flow<Set<String>>
    get() = context.store.data.map { it[DEVICE_APP_LAUNCHERS_KEY].orEmpty() }

  suspend fun setDeviceAppLauncher(id: String, on: Boolean) {
    context.store.edit {
      val now = it[DEVICE_APP_LAUNCHERS_KEY].orEmpty()
      it[DEVICE_APP_LAUNCHERS_KEY] = if (on) now + id else now - id
      // Chosen either way, so there is nothing left to offer.
      it[DEVICE_APPS_OFFERED_KEY] = it[DEVICE_APPS_OFFERED_KEY].orEmpty() + id
    }
  }

  /** The device apps already offered and answered, and when the last answer was. */
  val deviceAppOffers: Flow<DeviceAppOffers>
    get() =
      context.store.data.map {
        DeviceAppOffers(
          it[DEVICE_APPS_OFFERED_KEY].orEmpty(),
          it[DEVICE_APP_OFFERED_AT_KEY] ?: 0L,
        )
      }

  suspend fun markDeviceAppOffered(id: String, nowMs: Long) {
    context.store.edit {
      it[DEVICE_APPS_OFFERED_KEY] = it[DEVICE_APPS_OFFERED_KEY].orEmpty() + id
      it[DEVICE_APP_OFFERED_AT_KEY] = nowMs
    }
  }

  /**
   * Card design server (`docs/architecture/card-design-server.md`): the base URL that serves
   * `manifest.json` and `blobs/`. [DEFAULT_DESIGN_SERVER_URL] until the user sets one; an empty
   * value they saved switches the server off, and every card draws through the app's converters.
   */
  val designServerUrl: Flow<String>
    get() = context.store.data.map { it[DESIGN_SERVER_URL_KEY] ?: DEFAULT_DESIGN_SERVER_URL }

  suspend fun setDesignServerUrl(url: String) {
    context.store.edit { it[DESIGN_SERVER_URL_KEY] = url.trim() }
  }

  /**
   * The Home Assistant (its base URL) that runs its own card design server, the Card Designs
   * add-on, found when the app last connected to it; blank for none. While set it is the design
   * server, reached through that Home Assistant with its access token, in place of
   * [designServerUrl] (which still turns designs off when blank).
   */
  val privateDesignServer: Flow<String>
    get() = context.store.data.map { it[PRIVATE_DESIGN_SERVER_KEY] ?: "" }

  suspend fun setPrivateDesignServer(haBaseUrl: String) {
    context.store.edit { it[PRIVATE_DESIGN_SERVER_KEY] = haBaseUrl.trim() }
  }

  /**
   * The Home Assistant (its base URL) whose Terrazzo integration held a linked card design account
   * when the app last connected to it; blank for none. A phone signed out of card designs reads
   * that account's private designs through it (`/api/terrazzo/account-designs`).
   */
  val accountDesignHome: Flow<String>
    get() = context.store.data.map { it[ACCOUNT_DESIGN_HOME_KEY] ?: "" }

  suspend fun setAccountDesignHome(haBaseUrl: String) {
    context.store.edit { it[ACCOUNT_DESIGN_HOME_KEY] = haBaseUrl.trim() }
  }

  /**
   * A design library channel on ha.coo.ee to draw from in place of the usual design server, a pull
   * request's preview (`pr-123`) opened from a link the person agreed to; blank for none. While set
   * it wins over both [designServerUrl] and [privateDesignServer]; only the channel name is kept,
   * so a link can never point the app at another host.
   */
  val designPreviewChannel: Flow<String>
    get() = context.store.data.map { it[DESIGN_PREVIEW_CHANNEL_KEY] ?: "" }

  suspend fun setDesignPreviewChannel(channel: String) {
    context.store.edit { it[DESIGN_PREVIEW_CHANNEL_KEY] = channel.trim() }
  }

  /** The card design variant to prefer (`DesignKey.variant`); cards without one use `default`. */
  val designVariant: Flow<String>
    get() = context.store.data.map { it[DESIGN_VARIANT_KEY] ?: DEFAULT_DESIGN_VARIANT }

  suspend fun setDesignVariant(variant: String) {
    context.store.edit {
      it[DESIGN_VARIANT_KEY] = variant.trim().ifEmpty { DEFAULT_DESIGN_VARIANT }
    }
  }

  /**
   * The card design author to prefer (`DesignEntry.author`), or empty for any: the app's own
   * designs win then.
   */
  val designAuthor: Flow<String>
    get() = context.store.data.map { it[DESIGN_AUTHOR_KEY] ?: "" }

  suspend fun setDesignAuthor(author: String) {
    context.store.edit { it[DESIGN_AUTHOR_KEY] = author.trim() }
  }

  /**
   * The design server's device token (signed in from Settings, or pasted from its `/my` page): the
   * manifest then also lists the person's own private designs. Blank for none.
   */
  val designToken: Flow<String>
    get() = context.store.data.map { it[DESIGN_TOKEN_KEY] ?: "" }

  suspend fun setDesignToken(token: String) {
    context.store.edit { it[DESIGN_TOKEN_KEY] = token.trim() }
  }

  /**
   * The card studio's remembered choices (how to design, the agent's provider, model and endpoint),
   * as the studio encodes them; never an API key. Blank until first chosen.
   */
  val cardStudioDefaults: Flow<String>
    get() = context.store.data.map { it[CARD_STUDIO_DEFAULTS_KEY] ?: "" }

  suspend fun setCardStudioDefaults(encoded: String) {
    context.store.edit { it[CARD_STUDIO_DEFAULTS_KEY] = encoded }
  }

  /**
   * Whether anonymous card usage is shared with the design server
   * (docs/followups/template-usage-tracking.md). Stored as the [UsageSharing] tri-state, starting
   * at [UsageSharing.Default], which follows [UsageSharing.DEFAULT_SHARES] (off: opt-in). Settings
   * writes only [UsageSharing.Enabled] or [UsageSharing.Disabled].
   */
  val usageSharing: Flow<UsageSharing>
    get() = context.store.data.map { UsageSharing.parse(it[USAGE_SHARING_KEY]) }

  suspend fun setUsageSharing(sharing: UsageSharing) {
    context.store.edit { it[USAGE_SHARING_KEY] = sharing.name }
  }

  /**
   * Whether card design diagnostics go to the app's analytics backend (`DesignDiagnostics`): what
   * design server the app reads, and why a design a dashboard names isn't drawn. Null until the
   * person chooses; the app then follows its build (on in debug builds, off in release).
   */
  val designDiagnostics: Flow<Boolean?>
    get() = context.store.data.map { it[DESIGN_DIAGNOSTICS_KEY] }

  suspend fun setDesignDiagnostics(enabled: Boolean) {
    context.store.edit { it[DESIGN_DIAGNOSTICS_KEY] = enabled }
  }

  companion object {
    private val Context.store by
      preferencesDataStore(
        name = "terrazzo_prefs",
        produceMigrations = { listOf(LeaveDemo) },
      )

    /**
     * Turns the demo off, once, with the dashboard choices made in it: the app no longer offers it.
     * [LEFT_DEMO_KEY] marks it done, so a test build can still turn the demo on afterwards.
     */
    internal object LeaveDemo : DataMigration<Preferences> {
      override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        LEFT_DEMO_KEY !in currentData

      override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply {
          val demo = this[DEMO_KEY] == true
          this[LEFT_DEMO_KEY] = demo
          if (demo) {
            remove(DEMO_KEY)
            remove(LAST_VIEWED_KEY)
            remove(SELECTED_DASHBOARDS_KEY)
          }
        }

      override suspend fun cleanUp() = Unit
    }

    /** The theme choice in [prefs]: the stored design, else the legacy settings' look. */
    internal fun themeChoiceOf(prefs: Preferences): ThemeChoice =
      prefs[THEME_DESIGN_KEY]?.let { ThemeChoice(it, prefs[THEME_VARIANT_KEY]).normalized() }
        ?: ThemeChoice.fromLegacy(prefs[THEME_KEY], prefs[CARD_STYLE_KEY])

    private val THEME_DESIGN_KEY = stringPreferencesKey("theme_design")
    private val THEME_VARIANT_KEY = stringPreferencesKey("theme_variant")
    private val DEVELOPER_MODE_KEY = booleanPreferencesKey("developer_mode")
    private val CARD_STUDIO_ENTRY_KEY = booleanPreferencesKey("card_studio_entry")
    private val USAGE_SHARING_KEY = stringPreferencesKey("usage_sharing")
    private val DESIGN_DIAGNOSTICS_KEY = booleanPreferencesKey("design_diagnostics")
    internal val DEMO_KEY = booleanPreferencesKey("demo_mode")
    internal val LEFT_DEMO_KEY = booleanPreferencesKey("left_demo")
    /** Legacy (read-only): the palette before [THEME_DESIGN_KEY]. */
    private val THEME_KEY = stringPreferencesKey("theme_style")
    private val DARK_KEY = stringPreferencesKey("dark_mode")
    /** Legacy (read-only): the card style before [THEME_DESIGN_KEY]. */
    private val CARD_STYLE_KEY = stringPreferencesKey("card_style")
    private val LAUNCHER_COLOURS_KEY = stringPreferencesKey("launcher_widget_colours")
    private val WIDGET_CARD_FONTS_KEY = stringPreferencesKey("widget_card_fonts")
    private val HAPTICS_KEY = booleanPreferencesKey("haptics")
    private val SOUNDS_KEY = booleanPreferencesKey("interface_sounds")
    private val LAST_VIEWED_KEY = stringPreferencesKey("last_viewed_dashboard")
    private val GRID_LAYOUT_KEY = booleanPreferencesKey("experimental_grid_layout")
    private val COLLAPSED_MODE_KEY = booleanPreferencesKey("collapsed_mode")
    private val LOGS_VIEW_KEY = booleanPreferencesKey("logs_view_enabled")
    private val ROOM_PICKED_KEY = stringPreferencesKey("room_picked")
    private val ROOM_TRACKER_KEY = stringPreferencesKey("room_tracker")
    private val ROOM_PINS_KEY = stringPreferencesKey("room_pins")
    private val FLASH_ON_CHANGE_KEY = booleanPreferencesKey("flash_on_data_change")
    private val SHOW_DESIGN_MISSES_KEY = booleanPreferencesKey("show_design_misses")
    private val DATA_GRID_OVERLAY_KEY = booleanPreferencesKey("data_grid_overlay")
    private val PERMANENT_WRITE_KEY = booleanPreferencesKey("permanent_write_mode")
    private val SELECTED_DASHBOARDS_KEY = stringPreferencesKey("selected_dashboards")
    private val DESIGN_SERVER_URL_KEY = stringPreferencesKey("design_server_url")
    private val DESIGN_VARIANT_KEY = stringPreferencesKey("design_variant")
    private val DESIGN_AUTHOR_KEY = stringPreferencesKey("design_author")
    private val DESIGN_TOKEN_KEY = stringPreferencesKey("design_token")
    private val PRIVATE_DESIGN_SERVER_KEY = stringPreferencesKey("private_design_server")
    private val ACCOUNT_DESIGN_HOME_KEY = stringPreferencesKey("account_design_home")
    private val DESIGN_PREVIEW_CHANNEL_KEY = stringPreferencesKey("design_preview_channel")
    private val CARD_STUDIO_DEFAULTS_KEY = stringPreferencesKey("card_studio_defaults")
    private val DEVICE_APP_LAUNCHERS_KEY = stringSetPreferencesKey("device_app_launchers")
    private val DEVICE_APPS_OFFERED_KEY = stringSetPreferencesKey("device_apps_offered")
    private val DEVICE_APP_OFFERED_AT_KEY = longPreferencesKey("device_app_offered_at")
    private val WEAR_PROMPTS_SHOWN_KEY = stringSetPreferencesKey("wear_prompts_shown")

    /** The public card design server, on by default. */
    const val DEFAULT_DESIGN_SERVER_URL: String = "https://ha.coo.ee/designs/v1"

    const val DEFAULT_DESIGN_VARIANT: String = "default"

    /** Stored value for HA's default (unnamed) dashboard. */
    const val DEFAULT_DASHBOARD_SENTINEL: String = "__default__"
  }
}
