package ee.schimke.ha.embed

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.browser.customtabs.CustomTabsIntent
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.withStateAtLeast
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select

/** A tab of the person's own browser, over the app. */
internal class SystemBrowser(
  private val context: Context,
  private val beforeOpening: suspend () -> Unit,
) : SignInBrowser {
  override suspend fun authorize(url: String, redirectUri: String): String? = coroutineScope {
    beforeOpening()
    Answers.latest.value = null
    try {
      CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
    } catch (_: ActivityNotFoundException) {
      throw SignInException("This device has no browser to sign in with.")
    }
    val answered = async { Answers.latest.filterNotNull().first() }
    val turnedBack = async { cameBack() }
    select {
      answered.onAwait { it }
      turnedBack.onAwait { null }
    }
      .also {
        coroutineContext.cancelChildren()
        Answers.latest.value = null
      }
  }

  /** Once the app is in front again, having been behind the browser, with time for an answer. */
  private suspend fun cameBack() {
    val owner = context as? LifecycleOwner ?: return kotlinx.coroutines.awaitCancellation()
    while (owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) delay(POLL)
    owner.lifecycle.withStateAtLeast(Lifecycle.State.RESUMED) {}
    delay(GRACE)
  }

  override suspend fun returned(): String? =
    Answers.latest.value.also { Answers.latest.value = null }

  private companion object {
    val POLL = 100.milliseconds
    val GRACE = 1_000.milliseconds
  }
}

/** What Home Assistant sent back, from [SignInRedirectActivity] to whoever waits for it. */
internal object Answers {
  val latest = MutableStateFlow<String?>(null)
}

/**
 * Takes Home Assistant's answer from the browser and brings the app back to the front. An app names
 * it in its own manifest, with the scheme of its [AppIdentity.redirectUri]:
 * ```xml
 * <activity
 *   android:name="ee.schimke.ha.embed.SignInRedirectActivity"
 *   android:exported="true"
 *   android:theme="@android:style/Theme.Translucent.NoTitleBar">
 *   <intent-filter>
 *     <action android:name="android.intent.action.VIEW" />
 *     <category android:name="android.intent.category.DEFAULT" />
 *     <category android:name="android.intent.category.BROWSABLE" />
 *     <data android:scheme="myapp" android:host="home-assistant" />
 *   </intent-filter>
 * </activity>
 * ```
 *
 * Any app can send it an address. One the app didn't ask for has the wrong `state`, and is refused.
 */
class SignInRedirectActivity : Activity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    intent.dataString?.let { Answers.latest.value = it }
    // The app's own screen, from under the browser's tab: which closes with everything above it.
    packageManager.getLaunchIntentForPackage(packageName)?.let {
      it.setPackage(null)
      startActivity(it.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    finish()
  }
}
