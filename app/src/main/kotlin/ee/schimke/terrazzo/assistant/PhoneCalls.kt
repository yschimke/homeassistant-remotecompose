package ee.schimke.terrazzo.assistant

import android.content.Context
import android.os.Build
import androidx.appfunctions.AppFunctionDeniedException
import androidx.appfunctions.AppFunctionException
import androidx.appfunctions.AppFunctionManager
import androidx.appfunctions.AppFunctionSearchSpec
import androidx.appfunctions.ExecuteAppFunctionRequest
import androidx.appfunctions.ExecuteAppFunctionResponse
import ee.schimke.ha.client.PhoneAnswer
import ee.schimke.ha.client.PhoneCall
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException

/**
 * Runs what a Home Assistant agent asks of this phone (`PhoneCall`), by this phone's own rules
 * whatever the integration sent: only a function Android shows this app, and only one that reads. A
 * function that changes something is refused until the person can allow it here.
 */
internal object PhoneCalls {

  // Apps whose functions Android listed but then refused to run, since the app started: the next
  // report says so instead of offering them again.
  private val denied = ConcurrentHashMap.newKeySet<String>()

  fun wasDenied(packageName: String): Boolean = packageName in denied

  suspend fun run(context: Context, call: PhoneCall): PhoneAnswer =
    try {
      when (call) {
        is PhoneCall.Function -> function(context, call)
        is PhoneCall.Search ->
          if (PhoneAbilities.holds(context, "READ_ASSISTANT_APP_SEARCH_DATA")) {
            PhoneAnswer.Result(PhoneAbilities.search(context, call.query))
          } else {
            PhoneAnswer.Refused("Terrazzo is not this phone's default assistant")
          }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: PhoneFunctionData.Mismatch) {
      PhoneAnswer.Refused(e.message ?: "The arguments don't fit the function")
    } catch (e: Exception) {
      PhoneAnswer.Refused("The phone couldn't run it: ${e.message ?: e::class.simpleName}")
    }

  private suspend fun function(context: Context, call: PhoneCall.Function): PhoneAnswer {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return NONE
    val manager = AppFunctionManager.getInstance(context) ?: return NONE
    if (call.packageName == context.packageName) {
      return PhoneAnswer.Refused("Use Home Assistant's own tools for Home Assistant")
    }
    val function =
      manager
        .searchAppFunctions(AppFunctionSearchSpec(packageNames = setOf(call.packageName)))
        .firstOrNull { it.packageName == call.packageName && it.id == call.function }
        ?: return PhoneAnswer.Refused(
          "Android shows no function ${call.function} in ${call.packageName}",
        )
    if (!PhoneFunctionShapes.reads(function.id)) {
      return PhoneAnswer.Refused(
        "${function.id} looks like it changes something. Terrazzo only runs functions that read, " +
          "until the person can approve a change on the phone.",
      )
    }
    val request =
      ExecuteAppFunctionRequest(
        call.packageName,
        call.function,
        PhoneFunctionData.arguments(function, call.arguments),
      )
    return try {
      when (val response = manager.executeAppFunction(request)) {
        is ExecuteAppFunctionResponse.Success ->
          PhoneAnswer.Result(PhoneFunctionData.result(function, response))
        is ExecuteAppFunctionResponse.Error -> refusal(call.packageName, response.error)
        else -> PhoneAnswer.Refused("The function answered in a way Terrazzo doesn't know")
      }
    } catch (e: AppFunctionException) {
      refusal(call.packageName, e)
    } catch (e: SecurityException) {
      denied += call.packageName
      PhoneAnswer.Refused(PhoneAbilities.DENIED)
    }
  }

  private fun refusal(packageName: String, error: AppFunctionException): PhoneAnswer =
    if (error is AppFunctionDeniedException) {
      denied += packageName
      PhoneAnswer.Refused(PhoneAbilities.DENIED)
    } else {
      PhoneAnswer.Refused(
        "${error::class.simpleName}: ${error.errorMessage ?: "the function failed"}".take(400),
      )
    }

  private val NONE = PhoneAnswer.Refused("This phone has no App Functions")
}
