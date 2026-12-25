package ee.schimke.terrazzo.core.network

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.terrazzo.testing.FakeChain
import kotlin.test.assertEquals
import okhttp3.Request

val RemoteUrlInterceptorTest by testSuite {
  test("allow passes request through unchanged") {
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

  test("deny with external target rewrites scheme host and port") {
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

  test("deny without external target passes through for lan gate to reject") {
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

  test("rewrite preserves path and query") {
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

  test("a lan that does not answer on other wifi goes to the public url") {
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

  for (url in listOf("https://other.example.org/api", "http://127.0.0.1:8123/api")) {
    test("public and loopback hosts are never checked: $url") {
      val interceptor =
        RemoteUrlInterceptor(
          check = { LanConnectionPolicy.Verdict.Allow },
          externalFor = { HOME },
          reachable = { _, _ -> error("should not be checked") },
        )
      val chain = FakeChain(Request.Builder().url(url).build())
      interceptor.intercept(chain)
      assertEquals(url, chain.lastUrl)
    }
  }

  test("without a public url the lan is not checked") {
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
}

private val HOME =
  RemoteUrlStore.ExternalTarget(scheme = "https", host = "home.example.org", port = 443)
