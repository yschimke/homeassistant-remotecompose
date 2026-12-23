package ee.schimke.terrazzo.chat

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ActivityKey
import ee.schimke.terrazzo.BuildConfig
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import ee.schimke.terrazzo.image.HaImageStack
import ee.schimke.terrazzo.injectedTestSession
import ee.schimke.terrazzo.terrazzoGraph
import ee.schimke.terrazzo.ui.LocalIsDarkTheme
import ee.schimke.terrazzo.ui.updateSystemBars

/** The home chat from its own launcher icon: a half-height window ([ChatSheet]). */
@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey(ChatActivity::class)
@Inject
class ChatActivity(
  private val chats: HomeChats,
  private val preferences: PreferencesStore,
  private val imageStack: HaImageStack,
) : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val graph = terrazzoGraph()
    // Debug builds only, as MainActivity's: a session from an injected token.
    if (BuildConfig.TEST_HOOKS && savedInstanceState == null)
      injectedTestSession(graph, intent)?.let(chats::use)
    setContent {
      HomeChatTheme(graph, imageStack, preferences) {
        val dark = LocalIsDarkTheme.current
        SideEffect {
          updateSystemBars(dark)
          // The sheet is under the navigation bar, and the dimmed screen under the status bar.
          WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars =
            false
        }
        ChatSheet(onClosed = ::finish) {
          HomeChatScreen(
            chats,
            onBubble = close,
            modifier = Modifier.fillMaxSize(),
            onTall = resize,
          )
        }
      }
    }
  }

  override fun finish() {
    super.finish()
    // The sheet has already slid away.
    overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
  }
}

/** The home chat in its bubble. Android destroys it whenever the bubble collapses. */
@ContributesIntoMap(AppScope::class, binding<Activity>())
@ActivityKey(ChatBubbleActivity::class)
@Inject
class ChatBubbleActivity(
  private val chats: HomeChats,
  private val preferences: PreferencesStore,
  private val imageStack: HaImageStack,
) : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val graph = terrazzoGraph()
    setContent {
      HomeChatTheme(graph, imageStack, preferences) {
        val dark = LocalIsDarkTheme.current
        SideEffect { updateSystemBars(dark) }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainerLow) {
          HomeChatScreen(
            chats,
            onBubble = null,
            modifier = Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(top = 8.dp),
          )
        }
      }
    }
  }
}
