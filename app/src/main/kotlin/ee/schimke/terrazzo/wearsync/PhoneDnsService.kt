package ee.schimke.terrazzo.wearsync

import android.util.Log
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.android.gms.wearable.WearableListenerService
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.android.ServiceKey
import ee.schimke.terrazzo.core.di.AppScope
import ee.schimke.terrazzo.wearsync.proto.WearDnsAnswer
import ee.schimke.terrazzo.wearsync.proto.WearDnsLookup
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import ee.schimke.terrazzo.wearsync.proto.decodeProto
import ee.schimke.terrazzo.wearsync.proto.encodeProto
import java.net.InetAddress
import java.net.UnknownHostException
import java.util.concurrent.Executor
import java.util.concurrent.Executors

/**
 * Resolves names for the watch ([WearDnsLookup] at [WearSyncPaths.DNS_LOOKUP_REQUEST]) with the
 * phone's DNS, which knows the home network's names a watch on Bluetooth can't resolve itself
 * (`WearPhoneDns` on the watch). Advertised as [WearSyncPaths.PHONE_DNS_CAPABILITY]; answers even
 * while the app isn't running.
 */
@ContributesIntoMap(
  AppScope::class,
  binding<android.app.Service>(),
)
@ServiceKey
class PhoneDnsService : WearableListenerService() {
  override fun onRequest(nodeId: String, path: String, request: ByteArray): Task<ByteArray>? {
    if (path != WearSyncPaths.DNS_LOOKUP_REQUEST) return null
    // Off the binder thread: a lookup can take seconds.
    return Tasks.call(lookups) { answer(request) }
  }

  companion object {
    private const val TAG = "PhoneDnsService"

    private val lookups: Executor = Executors.newCachedThreadPool()

    /**
     * The [WearDnsAnswer] to a [WearDnsLookup] ([request]): the addresses [resolve] (the phone's
     * DNS) gives its name, none when it can't resolve it or the request can't be read.
     */
    fun answer(
      request: ByteArray,
      resolve: (String) -> List<InetAddress> = { InetAddress.getAllByName(it).toList() },
    ): ByteArray {
      val hostname = decodeProto<WearDnsLookup>(request)?.hostname.orEmpty()
      val addresses =
        if (hostname.isEmpty()) {
          emptyList()
        } else {
          try {
            resolve(hostname).map(InetAddress::getHostAddress)
          } catch (e: UnknownHostException) {
            Log.d(TAG, "The watch asked for $hostname, which doesn't resolve here either", e)
            emptyList()
          }
        }
      return encodeProto(WearDnsAnswer(addresses))
    }
  }
}
