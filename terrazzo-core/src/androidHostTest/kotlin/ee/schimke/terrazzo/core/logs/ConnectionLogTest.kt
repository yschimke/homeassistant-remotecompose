package ee.schimke.terrazzo.core.logs

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.core.network.LanConnectionBlockedException
import ee.schimke.terrazzo.core.session.ConnectionEvent
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Stands in for anything that would tell whose home it is. */
private const val HOST = "my-house.example.org"

val ConnectionLogTest by testSuite {
  listOf(
      UnknownHostException("Unable to resolve host \"$HOST\"") to "address not found",
      ConnectException("Failed to connect to $HOST/192.168.1.5:8123") to
        "network unreachable, refused or reset",
      SocketTimeoutException("failed to connect to $HOST") to "timed out",
      SSLHandshakeException("$HOST not verified") to "secure connection failed",
      LanConnectionBlockedException("This phone is offline.") to
        "home address not allowed on this network",
      IOException("Expected HTTP 101 response but was '503 Service Unavailable'") to "HTTP 503",
      IllegalStateException("HA token refresh failed: 502 Bad Gateway <html>$HOST") to "HTTP 502",
      IOException("wrapped", UnknownHostException(HOST)) to "address not found",
      IllegalStateException("http://$HOST said secret-token") to "IllegalStateException",
    )
    .forEach { (failure, words) ->
      test("${failure::class.simpleName} is logged as $words") {
        val logged = mutableListOf<String?>()
        ConnectionLog { _, message -> logged += message }
          .note(ConnectionEvent.Failed(failure, 1_500.milliseconds))
        assertEquals(listOf<String?>("couldn't connect after 1.5 s: $words"), logged)
      }
    }

  test("a dropped connection says how long it lasted and how it closed") {
    val logged = mutableListOf<String?>()
    ConnectionLog { _, message -> logged += message }
      .note(ConnectionEvent.Dropped(null, 1001, 5.minutes), who = "in the background")
    assertEquals(
      listOf<String?>("in the background: connection lost after 5 min: closed (code 1001)"),
      logged,
    )
  }

  test("a report holds the last hour's connection entries and nothing else") {
    val now = 10_000_000_000L
    val report =
      connectionReport(
        listOf(
          LogEntry.Connection(now - 2 * 60 * 60_000, LogConnectionStatus.Error, "long ago"),
          LogEntry.DataUpdate(now, "lock.front_door", "locked", "unlocked"),
          LogEntry.Connection(now - 2_000, LogConnectionStatus.Connecting),
          LogEntry.Connection(now - 1_000, LogConnectionStatus.Connected, "in 1.0 s"),
        ),
        now,
      )
    assertEquals(
      listOf("connecting", "connected in 1.0 s"),
      report?.lines()?.map { it.substringAfter(' ') },
    )
    assertNull(connectionReport(emptyList(), now))
  }

  test("a flood of data updates doesn't push out connection entries") {
    val connections = List(4) { LogEntry.Connection(it.toLong(), LogConnectionStatus.Connected) }
    val updates = List(20) { LogEntry.DataUpdate(10L + it, "sensor.power", "$it", "${it + 1}") }
    val log = (connections + updates).toMutableList<LogEntry>()
    log.trimLog(max = 10, dataUpdateReserve = 3)
    assertEquals(connections + updates.takeLast(6), log)
  }

  test("a log full of connection entries still takes new data updates") {
    val connections = List(10) { LogEntry.Connection(it.toLong(), LogConnectionStatus.Connected) }
    val update = LogEntry.DataUpdate(20, "sensor.power", "1", "2")
    val log = (connections + update).toMutableList<LogEntry>()
    log.trimLog(max = 10, dataUpdateReserve = 3)
    assertEquals(connections.drop(1) + update, log)
  }

  test("an address stored by an earlier version is dropped on reading") {
    val old = LogEntry.Connection(1_000, LogConnectionStatus.Connected, "http://$HOST:8123")
    assertEquals(old.copy(message = null), old.toPersisted().toModel())
    assertFalse(HOST in connectionReport(listOf(old.toPersisted().toModel()!!), 2_000).orEmpty())
  }
}
