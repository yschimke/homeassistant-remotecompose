package ee.schimke.terrazzo.core.network

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * Whether a local-network address answers from the network the phone is on, so that a request can
 * go to the home's public address when it doesn't: Wi-Fi at work or in a café allows the request
 * but can't deliver it.
 *
 * Opens a TCP connection and closes it, before the request is sent, so a request is never sent
 * twice. The answer is kept for [maxAge], or until [networkVersion] changes. Blocks, so call it on
 * a network thread; requests to the same address wait for one check.
 */
class LanReachability(
  private val networkVersion: () -> Int,
  private val maxAge: Duration = 1.minutes,
  private val clock: TimeSource = TimeSource.Monotonic,
  private val connects: (host: String, port: Int) -> Boolean = ::opensConnection,
) {
  private class Answer(val reachable: Boolean, val network: Int, val at: TimeMark)

  private class Slot(@Volatile var answer: Answer? = null)

  private val slots = ConcurrentHashMap<String, Slot>()

  fun isReachable(host: String, port: Int): Boolean {
    val slot = slots.getOrPut("$host:$port") { Slot() }
    synchronized(slot) {
      val network = networkVersion()
      slot.answer
        ?.takeIf { it.network == network && it.at.elapsedNow() < maxAge }
        ?.let {
          return it.reachable
        }
      val reachable = connects(host, port)
      slot.answer = Answer(reachable, network, clock.markNow())
      return reachable
    }
  }
}

/** Long enough for a sleepy home network, short enough to wait for when away. */
private val CONNECT_TIMEOUT = 1500.milliseconds

/** A name can have several addresses (IPv4 and IPv6); trying more than this takes too long. */
private const val MAX_ADDRESSES = 3

private fun opensConnection(host: String, port: Int): Boolean {
  val addresses =
    try {
      InetAddress.getAllByName(host.removeSurrounding("[", "]"))
    } catch (_: IOException) {
      return false
    }
  return addresses.take(MAX_ADDRESSES).any { address ->
    try {
      Socket().use {
        it.connect(InetSocketAddress(address, port), CONNECT_TIMEOUT.inWholeMilliseconds.toInt())
      }
      true
    } catch (_: IOException) {
      false
    }
  }
}
