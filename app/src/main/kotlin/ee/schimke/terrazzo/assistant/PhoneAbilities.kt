package ee.schimke.terrazzo.assistant

import android.app.appsearch.AppSearchManager
import android.app.appsearch.GenericDocument
import android.app.appsearch.GlobalSearchSession
import android.app.appsearch.SearchResult
import android.app.appsearch.SearchSpec
import android.app.role.RoleManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.OutcomeReceiver
import android.util.Log
import androidx.annotation.RequiresApi
import androidx.appfunctions.AppFunctionManager
import androidx.appfunctions.AppFunctionSearchSpec
import androidx.appfunctions.metadata.AppFunctionMetadata
import java.util.concurrent.Executor
import kotlin.coroutines.cancellation.CancellationException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What Android lets this app reach on this phone right now, found by asking rather than assumed
 * (docs/architecture/phone-tools.md): whether it is the default assistant, which of the permissions
 * that matter it holds, which other apps' functions it can see and whether Android answers for
 * each, and what apps have shared with the assistant in AppSearch. The answer differs by Android
 * version, by phone maker and as Android opens up, so nothing here is keyed to a version beyond
 * what the APIs themselves need.
 */
internal object PhoneAbilities {

  /** The report the Terrazzo integration reads (`phone_tools.clean_report`). */
  suspend fun report(context: Context): JsonObject {
    val index = scan(context)
    val functions = functions(context, index.functions)
    val kinds = index.kinds
    return buildJsonObject {
      put("platform", "android")
      put("sdk", Build.VERSION.SDK_INT)
      put("assistant_role", holdsAssistantRole(context))
      put("assistant_eligible", couldBeAssistant(context))
      put(
        "permissions",
        buildJsonObject { for (name in PERMISSIONS) put(name, holds(context, name)) },
      )
      put(
        "app_functions",
        buildJsonObject {
          put("supported", AssistantAccess.isSupported(context))
          put("allowed_here", true)
          put("functions", functions)
        },
      )
      put(
        "app_search",
        buildJsonObject {
          put("supported", true)
          put("kinds", kinds)
        },
      )
    }
  }

  fun holds(context: Context, permission: String): Boolean =
    context.checkSelfPermission("android.permission.$permission") ==
      PackageManager.PERMISSION_GRANTED

  private fun holdsAssistantRole(context: Context): Boolean = runCatching {
    context.getSystemService(RoleManager::class.java).isRoleHeld(RoleManager.ROLE_ASSISTANT)
  }
    .getOrDefault(false)

  /** Android offers an app as the default assistant when it has a screen that answers ASSIST. */
  private fun couldBeAssistant(context: Context): Boolean =
    context.packageManager
      .queryIntentActivities(Intent(Intent.ACTION_ASSIST).setPackage(context.packageName), 0)
      .isNotEmpty()

  /**
   * Every other app's function Android shows this app, each with whether Android answered when
   * asked about it. Empty where there are no AppFunctions, or Android shows none.
   */
  private suspend fun functions(context: Context, indexed: List<Pair<String, String>>): JsonArray {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.BAKLAVA) return JsonArray(emptyList())
    val manager = AppFunctionManager.getInstance(context) ?: return JsonArray(emptyList())
    val found =
      try {
        manager.searchAppFunctions(AppFunctionSearchSpec())
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.i(TAG, "Android shows no app functions: $e")
        emptyList()
      }
    val described = found.filter { it.packageName != context.packageName }.take(MAX_FUNCTIONS)
    val known = described.mapTo(mutableSetOf()) { it.packageName to it.id }
    return buildJsonArray {
      for (function in described) add(describe(context, function))
      // What only Android's index shows: a name, with no parameters to call it by.
      for ((packageName, id) in
        indexed.filter { it !in known }.take(MAX_FUNCTIONS - described.size)) {
        add(
          buildJsonObject {
            put("package", packageName)
            put("id", id)
            put("reads", PhoneFunctionShapes.reads(id))
            put("access", "listed")
            put("refused", "Android lists this function but keeps its details from Terrazzo")
          },
        )
      }
    }
  }

  @RequiresApi(Build.VERSION_CODES.BAKLAVA)
  private suspend fun describe(context: Context, function: AppFunctionMetadata) = buildJsonObject {
    put("package", function.packageName)
    put("id", function.id)
    function.description.takeIf { it.isNotBlank() }?.let { put("description", it.take(500)) }
    put("reads", PhoneFunctionShapes.reads(function.id))
    runCatching { PhoneFunctionShapes.parameters(function.parameters, function.components) }
      .getOrNull()
      ?.takeIf { it.isNotEmpty() && it.toString().length <= MAX_PARAMETERS }
      ?.let { put("parameters", it) }
    // Seeing a function is not being let to run it: ask Android about this one.
    val refused =
      if (PhoneCalls.wasDenied(function.packageName)) DENIED
      else
        try {
          if (isEnabled(context, function.packageName, function.id)) null
          else "${function.packageName} has this function switched off"
        } catch (e: CancellationException) {
          throw e
        } catch (e: Exception) {
          "Android refused: ${e.message ?: e::class.simpleName}".take(300)
        }
    put("access", if (refused == null) "callable" else "listed")
    refused?.let { put("refused", it) }
  }

  /** What one pass over AppSearch shows this app. */
  private class Index(val kinds: JsonArray, val functions: List<Pair<String, String>>)

  /**
   * Everything AppSearch returns to this app, in one pass: other apps' own data, counted by app and
   * type (what they share with the assistant, when this app holds that role, and whatever else
   * Android shows it), and the functions named in Android's own index.
   */
  private suspend fun scan(context: Context): Index {
    val counts = sortedMapOf<Pair<String, String>, Int>(compareBy({ it.first }, { it.second }))
    val functions = mutableListOf<Pair<String, String>>()
    try {
      globalSearch(context, query = "", pages = 20) { result ->
        val owner = result.packageName
        val document = result.genericDocument
        if (owner == "android") {
          // Android's own index: the installed apps, and each app's functions.
          if (document.schemaType.startsWith("AppFunctionStaticMetadata")) {
            val packageName = document.getPropertyString("packageName")
            val id = document.getPropertyString("functionId")
            if (packageName != null && id != null && packageName != context.packageName) {
              functions += packageName to id
            }
          }
        } else if (owner != context.packageName) {
          counts.merge(owner to document.schemaType, 1, Int::plus)
        }
      }
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.i(TAG, "AppSearch shows nothing: $e")
    }
    val kinds = buildJsonArray {
      for ((kind, count) in counts.entries.take(MAX_KINDS)) {
        add(
          buildJsonObject {
            put("package", kind.first)
            put("type", kind.second)
            put("count", count)
          },
        )
      }
    }
    return Index(kinds, functions)
  }

  /** `search_phone`: the documents matching [query], from other apps only. */
  suspend fun search(context: Context, query: String): JsonObject {
    val documents = mutableListOf<JsonObject>()
    // What the integration takes in one answer is bounded (`phone_tools.MAX_RESULT`): stop short
    // of it, so a search with long texts answers with the first few rather than with nothing.
    var size = 0
    var full = false
    // Android's own index and Terrazzo's are left out after the search, so read on past a first
    // page that holds nothing else.
    globalSearch(context, query, pages = SEARCH_PAGES) { result ->
      val wanted = result.packageName != "android" && result.packageName != context.packageName
      if (wanted && !full) {
        val one = document(result)
        val length = one.toString().length + 1
        if (documents.size >= MAX_DOCUMENTS || size + length > MAX_ANSWER) {
          full = true
        } else {
          documents += one
          size += length
        }
      }
    }
    return buildJsonObject {
      put("documents", JsonArray(documents))
      if (full) put("more", true)
    }
  }

  /**
   * Whether Android lets this app run [id] of [packageName], asked of the platform: the library's
   * own question for another app's function is not public. Throws what Android answers when it
   * refuses.
   */
  @RequiresApi(Build.VERSION_CODES.BAKLAVA)
  private suspend fun isEnabled(context: Context, packageName: String, id: String): Boolean {
    val platform =
      context.getSystemService(android.app.appfunctions.AppFunctionManager::class.java)
        ?: error("No app functions on this device")
    return suspendCancellableCoroutine { continuation ->
      platform.isAppFunctionEnabled(
        id,
        packageName,
        { it.run() },
        object : OutcomeReceiver<Boolean, Exception> {
          override fun onResult(result: Boolean) = continuation.resume(result)

          override fun onError(error: Exception) = continuation.resumeWithException(error)
        },
      )
    }
  }

  private fun document(result: SearchResult): JsonObject {
    val document = result.genericDocument
    return buildJsonObject {
      put("package", result.packageName)
      put("type", document.schemaType)
      put("id", document.id)
      put("properties", properties(document, depth = 2))
    }
  }

  private fun properties(document: GenericDocument, depth: Int): JsonObject = buildJsonObject {
    for (name in document.propertyNames.sorted()) {
      val values: List<JsonElement> =
        when (val property = document.getProperty(name)) {
          is Array<*> ->
            property.take(MAX_VALUES).mapNotNull { value ->
              when (value) {
                is String -> JsonPrimitive(value.take(MAX_TEXT))
                is GenericDocument -> if (depth > 0) properties(value, depth - 1) else null
                else -> null
              }
            }
          is LongArray -> property.take(MAX_VALUES).map { JsonPrimitive(it) }
          is DoubleArray -> property.take(MAX_VALUES).map { JsonPrimitive(it) }
          is BooleanArray -> property.take(MAX_VALUES).map { JsonPrimitive(it) }
          else -> emptyList() // bytes, embeddings
        }
      when (values.size) {
        0 -> {}
        1 -> put(name, values.single())
        else -> put(name, JsonArray(values))
      }
    }
  }

  private suspend fun globalSearch(
    context: Context,
    query: String,
    pages: Int,
    each: (SearchResult) -> Unit,
  ) {
    val manager = context.getSystemService(AppSearchManager::class.java) ?: return
    val executor = Executor { it.run() }
    val session: GlobalSearchSession =
      suspendCancellableCoroutine { continuation ->
        manager.createGlobalSearchSession(executor) { opened ->
          continuation.resume(opened.takeIf { it.isSuccess }?.resultValue)
        }
      } ?: return
    try {
      val spec =
        SearchSpec.Builder()
          .setTermMatch(SearchSpec.TERM_MATCH_PREFIX)
          .setResultCountPerPage(PAGE)
          .build()
      val results = session.search(query, spec)
      try {
        repeat(pages) {
          val page: List<SearchResult> = suspendCancellableCoroutine { continuation ->
            results.getNextPage(executor) { next ->
              continuation.resume(next.takeIf { it.isSuccess }?.resultValue.orEmpty())
            }
          }
          if (page.isEmpty()) return
          page.forEach(each)
        }
      } finally {
        results.close()
      }
    } finally {
      session.close()
    }
  }

  /** The permissions that decide what is open, as `phone_tools.PERMISSIONS` names them. */
  private val PERMISSIONS =
    listOf(
      "EXECUTE_APP_FUNCTIONS",
      "EXECUTE_APP_FUNCTIONS_SYSTEM",
      "DISCOVER_APP_FUNCTIONS",
      "READ_ASSISTANT_APP_SEARCH_DATA",
      "READ_GLOBAL_APP_SEARCH_DATA",
      "EXECUTE_APP_ACTION",
    )

  const val DENIED =
    "Android refused to run this app's functions for Terrazzo (it is not on the phone's allowlist of agents)"
  private const val MAX_FUNCTIONS = 500
  private const val MAX_PARAMETERS = 4000
  private const val MAX_KINDS = 200
  private const val MAX_DOCUMENTS = 20
  private const val SEARCH_PAGES = 10
  private const val MAX_ANSWER = 16_000
  private const val MAX_VALUES = 10
  private const val MAX_TEXT = 500
  private const val PAGE = 50
  private const val TAG = "PhoneAbilities"
}
