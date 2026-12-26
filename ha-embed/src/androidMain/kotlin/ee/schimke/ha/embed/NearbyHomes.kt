package ee.schimke.ha.embed

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import kotlin.coroutines.resume
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Home Assistants announcing themselves on this network, for as long as it is collected. */
internal fun nearbyHomes(context: Context): Flow<List<NearbyHome>> = channelFlow {
  val nsd = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return@channelFlow
  val found = linkedMapOf<String, NearbyHome>()
  // One at a time: before Android 14 a second is refused while the first is looked up.
  val lookups = Mutex()
  val listener =
    object : NsdManager.DiscoveryListener {
      override fun onDiscoveryStarted(serviceType: String) = Unit

      override fun onDiscoveryStopped(serviceType: String) = Unit

      override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

      override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit

      override fun onServiceFound(service: NsdServiceInfo) {
        launch {
          lookups.withLock {
            nsd.lookUp(service)?.let {
              found[service.serviceName] = it
              send(found.values.toList())
            }
          }
        }
      }

      override fun onServiceLost(service: NsdServiceInfo) {
        launch {
          lookups.withLock {
            if (found.remove(service.serviceName) != null) send(found.values.toList())
          }
        }
      }
    }
  nsd.discoverServices(SERVICE, NsdManager.PROTOCOL_DNS_SD, listener)
  awaitClose { runCatching { nsd.stopServiceDiscovery(listener) } }
}

@Suppress("DEPRECATION") // Its replacement follows a service for as long as it lives.
private suspend fun NsdManager.lookUp(service: NsdServiceInfo): NearbyHome? =
  suspendCancellableCoroutine { waiting ->
    resolveService(
      service,
      object : NsdManager.ResolveListener {
        override fun onResolveFailed(service: NsdServiceInfo, errorCode: Int) {
          if (waiting.isActive) waiting.resume(null)
        }

        override fun onServiceResolved(service: NsdServiceInfo) {
          if (waiting.isActive) waiting.resume(service.asHome())
        }
      },
    )
  }

private fun NsdServiceInfo.asHome(): NearbyHome? {
  // Home Assistant sends an empty address for one it wasn't given.
  fun text(name: String) = attributes[name]?.decodeToString()?.trim()?.takeIf { it.isNotEmpty() }
  val host =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) hostAddresses.firstOrNull()
    else @Suppress("DEPRECATION") host
  val address =
    text("internal_url")
      ?: text("base_url")
      ?: host?.hostAddress?.let { "http://${if (':' in it) "[$it]" else it}:$port" }
  return address?.let(HomeAddress::parse)?.let {
    NearbyHome(text("location_name") ?: serviceName, it)
  }
}

private const val SERVICE = "_home-assistant._tcp."
