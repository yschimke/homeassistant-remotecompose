package ee.schimke.ha.client

import ee.schimke.ha.client.tls.ForbiddenCertificatesHostnameVerifier
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.engine.okhttp.OkHttp
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.OkHttpClient

/**
 * The app's one [OkHttpClient]. Every OkHttp caller starts from [client]: anything needing
 * interceptors or other settings derives a variant with [OkHttpClient.newBuilder], which shares its
 * connection pool and dispatcher rather than opening its own, and Ktor engines take it as
 * `preconfigured`.
 *
 * Carries [ForbiddenCertificatesHostnameVerifier], so every variant refuses the CVE-2026-111943
 * certificates.
 */
object SharedOkHttpClient {
  /**
   * How [client] resolves names: the system's, unless the platform replaces it (a watch asks its
   * phone for the home network's names, `WearPhoneDns`). Read on each lookup, so it may be set
   * after [client] is built.
   */
  @Volatile var dns: Dns = Dns.SYSTEM

  val client: OkHttpClient by lazy {
    OkHttpClient.Builder()
      .dns(
        object : Dns {
          override fun lookup(hostname: String) = dns.lookup(hostname)
        },
      )
      .hostnameVerifier(ForbiddenCertificatesHostnameVerifier())
      .pingInterval(30, TimeUnit.SECONDS)
      .build()
  }

  /**
   * The Ktor engine over [client]. Never closed: closing an OkHttp engine shuts down its client's
   * dispatcher and evicts its connection pool, which here are [client]'s. An `HttpClient` built on
   * an engine instance doesn't own it, so closing that client is safe.
   */
  val ktorEngine: HttpClientEngine by lazy { OkHttp.create { preconfigured = client } }
}
