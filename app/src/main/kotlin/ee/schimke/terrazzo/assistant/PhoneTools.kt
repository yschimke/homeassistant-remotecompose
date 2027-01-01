package ee.schimke.terrazzo.assistant

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import ee.schimke.terrazzo.core.session.HaSession
import ee.schimke.terrazzo.core.session.terrazzo
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest

/**
 * Settings → Assistants → "Offer this phone to Home Assistant's assistants"
 * (docs/architecture/phone-tools.md). Off by default. While it is on and the app is connected, the
 * app tells the Terrazzo integration what Android lets it reach here ([PhoneAbilities]) and answers
 * the calls the integration passes on from a Home Assistant agent ([PhoneCalls]).
 */
internal object PhoneTools {
  private val enabled = MutableStateFlow<Boolean?>(null)

  fun isEnabled(context: Context): Boolean =
    enabled.value ?: prefs(context).getBoolean(KEY_ENABLED, false).also { enabled.value = it }

  fun setEnabled(context: Context, on: Boolean) {
    prefs(context).edit { putBoolean(KEY_ENABLED, on) }
    enabled.value = on
  }

  /** Offers the phone on [session] while the switch is on; runs until cancelled. */
  suspend fun serve(context: Context, session: HaSession) {
    val terrazzo = session.terrazzo ?: return
    isEnabled(context)
    enabled.collectLatest { on ->
      if (on != true) return@collectLatest
      terrazzo.servePhone(
        deviceId = deviceId(context),
        name = Build.MODEL ?: "Phone",
        report = { PhoneAbilities.report(context) },
        run = { call -> PhoneCalls.run(context, call) },
      )
    }
  }

  /** Names this install to the integration; made here, and of no meaning anywhere else. */
  private fun deviceId(context: Context): String =
    prefs(context).getString(KEY_DEVICE, null)
      ?: UUID.randomUUID().toString().also { id ->
        prefs(context).edit { putString(KEY_DEVICE, id) }
      }

  private fun prefs(context: Context) =
    context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

  private const val PREFS = "terrazzo_assistant"
  private const val KEY_ENABLED = "phone_tools_enabled"
  private const val KEY_DEVICE = "phone_tools_device"
}
