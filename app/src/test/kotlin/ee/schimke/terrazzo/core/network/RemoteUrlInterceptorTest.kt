package ee.schimke.terrazzo.core.network

import ee.schimke.terrazzo.testing.FakeChain
import kotlin.test.Test
import kotlin.test.assertEquals
import okhttp3.Request

class RemoteUrlInterceptorTest {

  @Test
  fun allow_passes_request_through_unchanged() {
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Allow },
        externalFor = { HOME },
        reachable = { host, port -> host == "homeassistant.local" && port == 8123 },
      )
    val original = Request.Builder().url("http://homeassistant.local:8123/api").build()
    val chain = FakeChain(original)

    interceptor.intercept(chain)

    assertEquals("http://homeassistant.local:8123/api", chain.lastUrl)
  }

  @Test
  fun deny_with_external_target_rewrites_scheme_host_and_port() {
    val target =
      RemoteUrlStore.ExternalTarget(scheme = "https", host = "abc.ui.nabu.casa", port = 443)
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Deny("cellular") },
        externalFor = { host ->
          assertEquals("homeassistant.local", host)
          target
        },
        reachable = { _, _ -> error("not asked when the policy denies the LAN") },
      )
    val original = Request.Builder().url("http://homeassistant.local:8123/api/x").build()
    val chain = FakeChain(original)

    interceptor.intercept(chain)

    assertEquals("https://abc.ui.nabu.casa/api/x", chain.lastUrl)
  }

  @Test
  fun deny_without_external_target_passes_through_for_lan_gate_to_reject() {
    // No public URL on file → leave the request as-is. The downstream
    // [LanConnectionPolicyInterceptor] is responsible for failing
    // closed; this interceptor only rewrites when it has a target.
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Deny("cellular") },
        externalFor = { null },
        reachable = { _, _ -> error("not asked when the policy denies the LAN") },
      )
    val original = Request.Builder().url("http://homeassistant.local:8123/api/x").build()
    val chain = FakeChain(original)

    interceptor.intercept(chain)

    assertEquals("http://homeassistant.local:8123/api/x", chain.lastUrl)
  }

  @Test
  fun rewrite_preserves_path_and_query() {
    val target =
      RemoteUrlStore.ExternalTarget(scheme = "https", host = "remote.example", port = 8443)
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Deny("cellular") },
        externalFor = { target },
        reachable = { _, _ -> error("not asked when the policy denies the LAN") },
      )
    val original = Request.Builder().url("http://192.168.1.5:8123/api/states?domain=light").build()
    val chain = FakeChain(original)

    interceptor.intercept(chain)

    assertEquals("https://remote.example:8443/api/states?domain=light", chain.lastUrl)
  }

  @Test
  fun a_lan_that_does_not_answer_on_other_wifi_goes_to_the_public_url() {
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Allow },
        externalFor = { HOME },
        reachable = { _, _ -> false },
      )
    val chain = FakeChain(Request.Builder().url("http://homeassistant:8123/api/websocket").build())

    interceptor.intercept(chain)

    assertEquals("https://home.example.org/api/websocket", chain.lastUrl)
  }

  @Test
  fun public_and_loopback_hosts_are_never_checked() {
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Allow },
        externalFor = { HOME },
        reachable = { _, _ -> error("should not be checked") },
      )
    for (url in listOf("https://other.example.org/api", "http://127.0.0.1:8123/api")) {
      val chain = FakeChain(Request.Builder().url(url).build())
      interceptor.intercept(chain)
      assertEquals(url, chain.lastUrl)
    }
  }

  @Test
  fun without_a_public_url_the_lan_is_not_checked() {
    val interceptor =
      RemoteUrlInterceptor(
        check = { LanConnectionPolicy.Verdict.Allow },
        externalFor = { null },
        reachable = { _, _ -> error("should not be checked") },
      )
    val chain = FakeChain(Request.Builder().url("http://homeassistant:8123/api").build())
    interceptor.intercept(chain)
    assertEquals("http://homeassistant:8123/api", chain.lastUrl)
  }

  private companion object {
    val HOME =
      RemoteUrlStore.ExternalTarget(scheme = "https", host = "home.example.org", port = 443)
  }
}
