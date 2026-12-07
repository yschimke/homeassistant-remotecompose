package ee.schimke.terrazzo.wear.sync

import android.content.Context
import android.util.Log
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.CapabilityClient
import com.google.android.gms.wearable.Wearable
import ee.schimke.terrazzo.wearsync.proto.WearDnsAnswer
import ee.schimke.terrazzo.wearsync.proto.WearDnsLookup
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import okhttp3.Dns

/**
 * The watch's DNS: its own first, then its phone's. A watch on Bluetooth reaches the internet
 * through its phone, but resolves names with its own DNS, which doesn't know the home network's:
 * `http://homeassistant.local:8123`, a router's `ha.lan`, a VPN's split DNS. The phone, on that
 * network, does, so a name the watch can't resolve is asked of a reachable phone advertising
 * [WearSyncPaths.PHONE_DNS_CAPABILITY] ([WearDnsLookup] at [WearSyncPaths.DNS_LOOKUP_REQUEST]), and
 * the watch connects to the address it answers.
 *
 * The phone's answers, a name it couldn't resolve either included, are kept for [CACHE_MS], so a
 * name that resolves nowhere isn't asked of the phone on every request; no phone in reach, or one
 * that didn't answer in time, is asked again next time. Blocking, as [Dns] is: OkHttp calls it off
 * the main thread.
 */
class WearPhoneDns(
  /** The phone's addresses for a name, none when it couldn't resolve it; throws without a phone. */
  private val askPhone: (hostname: String) -> List<InetAddress>?,
  private val system: Dns = Dns.SYSTEM,
  private val now: () -> Long = System::currentTimeMillis,
) : Dns {
  constructor(context: Context) : this(askPhone = phoneLookup(context.applicationContext))

  private class Cached(val addresses: List<InetAddress>?, val atMs: Long)

  private val cache = ConcurrentHashMap<String, Cached>()

  override fun lookup(hostname: String): List<InetAddress> =
    try {
      system.lookup(hostname)
    } catch (own: UnknownHostException) {
      viaPhone(hostname, own)
    }

  private fun viaPhone(hostname: String, own: UnknownHostException): List<InetAddress> {
    val key = hostname.lowercase()
    val cached = cache[key]?.takeIf { now() - it.atMs < CACHE_MS }
    val addresses =
      if (cached != null) {
        cached.addresses
      } else {
        try {
          askPhone(hostname)?.takeIf { it.isNotEmpty() }.also { cache[key] = Cached(it, now()) }
        } catch (e: Exception) {
          if (e is InterruptedException) Thread.currentThread().interrupt()
          Log.w(TAG, "No phone answered for $hostname", e)
          null
        }
      }
    return addresses ?: throw own
  }

  companion object {
    private const val TAG = "WearPhoneDns"

    /** How long the phone's answer for a name, or its failure, is kept. */
    const val CACHE_MS: Long = 5 * 60_000L

    /** How long the watch waits for a phone, and for its answer. */
    const val TIMEOUT_MS: Long = 5_000L

    /**
     * Asks the first reachable phone advertising [WearSyncPaths.PHONE_DNS_CAPABILITY]: null when it
     * couldn't resolve the name either; throws when no phone is in reach or none answers in time.
     */
    fun phoneLookup(context: Context): (String) -> List<InetAddress>? = { hostname ->
      val capability =
        Tasks.await(
          Wearable.getCapabilityClient(context)
            .getCapability(WearSyncPaths.PHONE_DNS_CAPABILITY, CapabilityClient.FILTER_REACHABLE),
          TIMEOUT_MS,
          TimeUnit.MILLISECONDS,
        )
      val node =
        capability.nodes.firstOrNull { it.isNearby }
          ?: capability.nodes.firstOrNull()
          ?: throw UnknownHostException("No phone in reach to resolve $hostname")
      val response =
        Tasks.await(
          Wearable.getMessageClient(context)
            .sendRequest(
              node.id,
              WearSyncPaths.DNS_LOOKUP_REQUEST,
              encodeProto(WearDnsLookup(hostname)),
            ),
          TIMEOUT_MS,
          TimeUnit.MILLISECONDS,
        )
      decodeAnswer(hostname, response)
    }

    /** The addresses in a phone's [WearDnsAnswer], named [hostname]; null when it has none. */
    fun decodeAnswer(hostname: String, bytes: ByteArray): List<InetAddress>? =
      decodeProto<WearDnsAnswer>(bytes)
        ?.addresses
        ?.mapNotNull { literal -> literalAddress(hostname, literal) }
        ?.takeIf { it.isNotEmpty() }

    /** [literal] as an address named [hostname]; null when it isn't an IP literal. */
    private fun literalAddress(hostname: String, literal: String): InetAddress? {
      if (!IP_LITERAL.matches(literal)) return null
      // A literal is parsed, never looked up.
      return runCatching {
        InetAddress.getByAddress(hostname, InetAddress.getByName(literal).address)
      }
        .getOrNull()
    }

    private val IP_LITERAL = Regex("""[0-9.]+|[0-9a-fA-F:.]*:[0-9a-fA-F:.]*""")
  }
}
