package ee.schimke.terrazzo.core.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import ee.schimke.terrazzo.core.di.AppScope
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Decides whether a base URL should be attempted from the device's current network.
 *
 * Used in two places:
 * * Connect-time: before launching AppAuth so a bad URL surfaces immediately.
 * * Per-request: via [LanConnectionPolicyInterceptor] on the OkHttp engine, so any code path that
 *   later builds a request can't slip past the gate.
 *
 * Rules:
 * * `https://…` is always allowed (TLS doesn't care about transport).
 * * `http://…` to a LAN destination (loopback, RFC1918, link-local, `*.local`, `*.home.arpa`,
 *   `*.lan`, `*.home`, `*.internal`, the emulator host `10.0.2.2`, or a single-label hostname like
 *   `homeassistant`) is allowed only over Wi-Fi or Ethernet — never cellular.
 * * `http://…` to a public destination is rejected.
 *
 * Caching: the active-network transport is read once via
 * [ConnectivityManager.registerDefaultNetworkCallback] and refreshed when Android announces a
 * change (network gained/lost, capabilities changed). Per-request lookups never hit
 * ConnectivityManager themselves — they read the cached [AtomicReference]. The host classification
 * is pure and stateless.
 */
@SingleIn(AppScope::class)
@Inject
class LanConnectionPolicy(context: Context) {

  private val connectivity =
    context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
  private val transport = AtomicReference(Transport.None)
  private val _networkChanges = MutableStateFlow(0)

  /**
   * Counts the default network coming up or changing transport (Wi-Fi to cellular, say), so a
   * reconnect waiting out its backoff can try at once: the moment the network returns is when a
   * retry is most likely to work.
   */
  val networkChanges: StateFlow<Int> = _networkChanges.asStateFlow()

  /** Whether an address this policy allows also answers from the current network. */
  val reachability = LanReachability(networkVersion = { _networkChanges.value })

  /** Whether the device has a default network at all; false in airplane mode, say. */
  val isOnline: Boolean
    get() = transport.get() != Transport.None

  /** The kind of network the phone is on, for the connection log. */
  val networkName: String
    get() =
      when (transport.get()) {
        Transport.WifiOrEthernet -> "Wi-Fi"
        Transport.Cellular -> "mobile data"
        Transport.None -> "no network"
      }

  private fun setTransport(value: Transport, available: Boolean = false) {
    val previous = transport.getAndSet(value)
    if (available || previous != value) _networkChanges.update { it + 1 }
  }

  init {
    // Seed before the first callback fires, so requests issued in the
    // first few milliseconds after construction see a real value rather
    // than `None`.
    transport.set(readTransport(connectivity.activeNetwork))
    connectivity.registerDefaultNetworkCallback(
      object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
          setTransport(readTransport(network), available = true)
        }

        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
          setTransport(transportFromCaps(caps))
        }

        override fun onLost(network: Network) {
          transport.set(Transport.None)
        }
      },
    )
  }

  sealed class Verdict {
    object Allow : Verdict()

    data class Deny(val reason: String) : Verdict()
  }

  fun check(baseUrl: String): Verdict {
    val uri = runCatching { URI(baseUrl.trim()) }.getOrNull() ?: return Verdict.Deny(NOT_AN_ADDRESS)
    val scheme = uri.scheme?.lowercase()
    val host = uri.host ?: return Verdict.Deny(NOT_AN_ADDRESS)

    if (scheme == "https") return Verdict.Allow
    if (scheme != "http") return Verdict.Deny(NOT_AN_ADDRESS)

    if (!isLanHost(host)) {
      return Verdict.Deny(
        "Outside your home network the address has to start with https://, so nobody on the " +
          "way can read what is sent.",
      )
    }

    // Loopback never leaves the device (the benchmark build's demo server, a Home Assistant
    // running on the phone itself): no network, cellular or Wi-Fi, makes it any less local.
    if (isLoopbackHost(host)) return Verdict.Allow

    return when (transport.get()) {
      Transport.WifiOrEthernet -> Verdict.Allow
      Transport.Cellular ->
        Verdict.Deny(
          "This address only works at home. Connect to your home Wi-Fi and try again.",
        )
      Transport.None -> Verdict.Deny("This phone is offline.")
    }
  }

  private fun readTransport(network: Network?): Transport {
    val n = network ?: return Transport.None
    val caps = connectivity.getNetworkCapabilities(n) ?: return Transport.None
    return transportFromCaps(caps)
  }

  private enum class Transport {
    WifiOrEthernet,
    Cellular,
    None,
  }

  companion object {
    private const val NOT_AN_ADDRESS =
      "That isn\'t an address. It looks like homeassistant.local:8123."

    // Suffixes commonly used for LAN-scoped names. `.local` is mDNS
    // (RFC6762); `.home.arpa` is RFC8375; the others are de-facto
    // defaults shipped by consumer routers (Fritz!Box, UniFi, OpenWrt,
    // pfSense).
    private val LAN_SUFFIXES = listOf(".local", ".home.arpa", ".lan", ".home", ".internal")

    fun isLanHost(host: String): Boolean {
      val h = host.trim().trimEnd('.').lowercase()
      if (h.isEmpty()) return false
      if (h == "localhost") return true
      // Single-label hostnames (no dot) are LAN-only — DNS won't
      // resolve them on the public internet.
      if ('.' !in h && '[' !in h) return true
      if (LAN_SUFFIXES.any { h.endsWith(it) }) return true
      return parseLiteral(h)?.let(::isPrivateAddress) ?: false
    }

    /** `localhost` or a loopback literal (`127.0.0.0/8`, `::1`), which never leaves the device. */
    fun isLoopbackHost(host: String): Boolean {
      val h = host.trim().trimEnd('.').lowercase()
      if (h == "localhost") return true
      return parseLiteral(h)?.isLoopbackAddress ?: false
    }

    private fun transportFromCaps(caps: NetworkCapabilities): Transport =
      when {
        caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> Transport.WifiOrEthernet
        caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> Transport.WifiOrEthernet
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> Transport.Cellular
        else -> Transport.None
      }

    private fun parseLiteral(host: String): InetAddress? {
      val stripped =
        if (host.startsWith("[") && host.endsWith("]")) host.substring(1, host.length - 1) else host
      if (
        !stripped.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' }
      ) {
        return null
      }
      return runCatching { InetAddress.getByName(stripped) }.getOrNull()
    }

    private fun isPrivateAddress(addr: InetAddress): Boolean =
      when (addr) {
        is Inet4Address ->
          addr.isLoopbackAddress ||
            addr.isLinkLocalAddress ||
            addr.isSiteLocalAddress // RFC1918: 10/8, 172.16/12, 192.168/16
        is Inet6Address ->
          addr.isLoopbackAddress ||
            addr.isLinkLocalAddress || // fe80::/10
            addr.isSiteLocalAddress ||
            isUniqueLocal(addr) // fc00::/7
        else -> false
      }

    private fun isUniqueLocal(addr: Inet6Address): Boolean {
      val first = addr.address[0].toInt() and 0xFE
      return first == 0xFC
    }
  }
}
