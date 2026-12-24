package ee.schimke.terrazzo.tv.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/**
 * TV-local preferences: the design cards are drawn in, demo mode, and the dashboard shown last.
 * Unlike the Wear app, the TV follows no phone, so they are local to the TV itself.
 *
 * Defaults to [TvDesign.Kiosk] since wall-mounted dashboards are the TV module's brief.
 */
class TvPrefs(private val context: Context) {

  /**
   * The design ([TvDesign]) the kiosk is drawn in. A TV set up before the design list reads its old
   * palette and card style settings as one ([TvDesign.fromLegacy]).
   */
  val design: Flow<TvDesign> =
    context.store.data.map { prefs ->
      prefs[DESIGN_KEY]?.let(TvDesign::byId)
        ?: TvDesign.fromLegacy(prefs[THEME_KEY], prefs[CARD_STYLE_KEY])
    }

  suspend fun setDesign(design: TvDesign) {
    context.store.edit { it[DESIGN_KEY] = design.id }
  }

  /** Whether the TV shows the demo home, which needs no Home Assistant. */
  suspend fun demoModeNow(): Boolean = context.store.data.first()[DEMO_KEY] ?: false

  suspend fun setDemoMode(enabled: Boolean) {
    context.store.edit { it[DEMO_KEY] = enabled }
  }

  /** The `url_path` of the dashboard shown last. */
  suspend fun lastDashboardNow(): String? = context.store.data.first()[DASHBOARD_KEY]

  suspend fun setLastDashboard(urlPath: String?) {
    context.store.edit {
      if (urlPath == null) it.remove(DASHBOARD_KEY) else it[DASHBOARD_KEY] = urlPath
    }
  }

  companion object {
    private val Context.store by preferencesDataStore(name = "terrazzo_tv_prefs")
    private val DESIGN_KEY = stringPreferencesKey("design")
    /** Legacy (read-only): the palette before [DESIGN_KEY]. */
    private val THEME_KEY = stringPreferencesKey("theme_style")
    /** Legacy (read-only): the card style before [DESIGN_KEY]. */
    private val CARD_STYLE_KEY = stringPreferencesKey("card_style")
    private val DEMO_KEY = booleanPreferencesKey("demo_mode")
    private val DASHBOARD_KEY = stringPreferencesKey("last_dashboard")
  }
}
