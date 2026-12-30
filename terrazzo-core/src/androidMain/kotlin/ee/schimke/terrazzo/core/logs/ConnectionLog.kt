package ee.schimke.terrazzo.core.logs

import ee.schimke.ha.client.HaAuthInvalidException
import ee.schimke.ha.client.HaCommandTimeoutException
import ee.schimke.ha.client.NoAnswerException
import ee.schimke.terrazzo.core.network.LanConnectionBlockedException
import ee.schimke.terrazzo.core.session.ConnectionEvent
import ee.schimke.terrazzo.core.session.HaReauthRequiredException
import java.io.EOFException
import java.io.InterruptedIOException
import java.net.SocketException
import java.net.UnknownHostException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.net.ssl.SSLException
import kotlin.time.Duration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException

/**
 * Where the steps of connecting to Home Assistant are kept ([LogStore]), for `adb bugreport` to
 * carry: in logcat as they happen, and from [LogStore] in `MainActivity.dump`.
 *
 * Reports get passed around, so a message is only ever words of ours and numbers: never an address,
 * a token or an exception's own message, which often names the host.
 */
fun interface ConnectionLog {
  fun note(status: LogConnectionStatus, message: String?)

  companion object {
    /** For hosts that keep no log. */
    val None = ConnectionLog { _, _ -> }
  }
}

/** Notes [event]; [who] names the connection when it isn't the app's own. */
fun ConnectionLog.note(event: ConnectionEvent, who: String? = null) {
  val (status, message) =
    when (event) {
      ConnectionEvent.Connecting -> LogConnectionStatus.Connecting to null
      is ConnectionEvent.TokenRenewed ->
        LogConnectionStatus.Note to "access token renewed in ${event.took.brief()}"
      is ConnectionEvent.Connected -> LogConnectionStatus.Connected to "in ${event.took.brief()}"
      is ConnectionEvent.Failed ->
        LogConnectionStatus.Error to
          "couldn't connect after ${event.took.brief()}: ${connectionFailure(event.cause)}"
      is ConnectionEvent.Dropped ->
        LogConnectionStatus.Error to
          "connection lost" +
            event.after?.let { " after ${it.brief()}" }.orEmpty() +
            ": " +
            (event.cause?.let(::connectionFailure) ?: "closed") +
            event.closeCode?.let { " (code $it)" }.orEmpty()
      is ConnectionEvent.StatesFailed ->
        LogConnectionStatus.Error to "couldn't read states: ${connectionFailure(event.cause)}"
      ConnectionEvent.Parked -> LogConnectionStatus.Disconnected to "closed by the app"
    }
  note(status, listOfNotNull(who, message).joinToString(": ").ifEmpty { null })
}

/** What went wrong, in words that name no address. */
internal fun connectionFailure(failure: Throwable): String {
  val causes = generateSequence(failure) { it.cause }.take(MAX_CAUSES).toList()
  causes.forEach { cause ->
    when (cause) {
      is LanConnectionBlockedException -> return "home address not allowed on this network"
      is HaReauthRequiredException -> return "sign-in refused"
      is HaAuthInvalidException -> return "access token refused"
      is HaCommandTimeoutException,
      is TimeoutCancellationException,
      is InterruptedIOException -> return "timed out"
      is CancellationException -> return "stopped by the app"
      is UnknownHostException -> return "address not found"
      is NoAnswerException -> return "no answer to a ping"
      is SSLException -> return "secure connection failed"
      is EOFException -> return "cut off"
      is SocketException -> return "network unreachable, refused or reset"
    }
    HTTP_STATUS.find(cause.message.orEmpty())?.let {
      return "HTTP ${it.groupValues[1]}"
    }
  }
  return failure::class.java.simpleName.ifEmpty { "unknown error" }
}

/** The status in OkHttp's, Ktor's and `HaAuthService`'s words for an answer that wasn't one. */
private val HTTP_STATUS = Regex("(?:but was '?|token refresh failed: )(\\d{3})")
private const val MAX_CAUSES = 8

private fun Duration.brief(): String =
  if (inWholeSeconds < 10) "${inWholeMilliseconds / 100 / 10.0} s"
  else if (inWholeMinutes < 2) "$inWholeSeconds s" else "$inWholeMinutes min"

/** The newest [limit] connection entries, oldest first, in the phone's time; null for none. */
fun connectionReport(entries: List<LogEntry>, limit: Int = 200): String? {
  val clock = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
  return entries
    .filterIsInstance<LogEntry.Connection>()
    .takeLast(limit)
    .joinToString("\n") { "${clock.format(Date(it.timestamp))} ${it.words()}" }
    .ifEmpty { null }
}

internal fun LogEntry.Connection.words(): String =
  listOfNotNull(status.name.lowercase(), message).joinToString(" ")
