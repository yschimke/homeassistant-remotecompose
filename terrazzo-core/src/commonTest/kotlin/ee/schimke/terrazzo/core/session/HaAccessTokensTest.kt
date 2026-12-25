package ee.schimke.terrazzo.core.session

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

val HaAccessTokensTest by testSuite {
  testFixture {
    object {
      val clock = TestTimeSource()

      fun tokens(vararg minted: MintedAccessToken, onMint: () -> Unit = {}): HaAccessTokens {
        val queue = ArrayDeque(minted.toList())
        return HaAccessTokens(
          initialToken = "initial",
          initialLifetime = 30.minutes,
          mint = {
            onMint()
            queue.removeFirst()
          },
          timeSource = clock,
        )
      }
    }
  } asContextForEach
    {
      test("keeps the token while fresh and mints one as it nears expiry") { execution ->
        execution.testScope.run {
          var mints = 0
          val tokens = tokens(MintedAccessToken("second", 30.minutes)) { mints++ }

          clock += 28.minutes
          assertEquals("initial", tokens.get())
          assertEquals(0, mints)

          // Within the refresh margin of the 30 minute lifetime.
          clock += 1.minutes + 1.seconds
          assertEquals("second", tokens.get())
          assertEquals("second", tokens.current)
          assertEquals("second", tokens.get())
          assertEquals(1, mints)
        }
      }

      test("a token ha rejected is replaced on the next get") { execution ->
        execution.testScope.run {
          val tokens = tokens(MintedAccessToken("fresh"))
          assertEquals("initial", tokens.get())

          tokens.invalidate("initial")

          assertEquals("fresh", tokens.get())
          assertEquals("fresh", tokens.get())
        }
      }

      test("invalidating an older token keeps the current one") { execution ->
        execution.testScope.run {
          val tokens = tokens(MintedAccessToken("fresh"), MintedAccessToken("unexpected"))
          tokens.invalidate("initial")
          assertEquals("fresh", tokens.get())

          tokens.invalidate("initial")

          assertEquals("fresh", tokens.get())
        }
      }

      test("a refused refresh token sticks without another round trip") { execution ->
        execution.testScope.run {
          var mints = 0
          val tokens =
            HaAccessTokens(
              initialToken = "initial",
              mint = {
                mints++
                throw HaReauthRequiredException("invalid_grant")
              },
              timeSource = clock,
            )
          tokens.invalidate("initial")
          assertFalse(tokens.needsReauth.value)

          assertFailsWith<HaReauthRequiredException> { tokens.get() }
          assertTrue(tokens.needsReauth.value)
          assertFailsWith<HaReauthRequiredException> { tokens.get() }
          assertEquals(1, mints)
        }
      }

      test("a transient refresh failure is retried") { execution ->
        execution.testScope.run {
          var attempts = 0
          val tokens =
            HaAccessTokens(
              initialToken = null,
              mint = {
                if (++attempts == 1) error("offline")
                MintedAccessToken("fresh")
              },
              timeSource = clock,
            )

          assertFailsWith<IllegalStateException> { tokens.get() }
          assertFalse(tokens.needsReauth.value)
          assertEquals("fresh", tokens.get())
        }
      }

      test("a pinned token is returned even once rejected") { execution ->
        execution.testScope.run {
          val tokens = HaAccessTokens("pinned", timeSource = clock)
          tokens.invalidate("pinned")
          clock += 2.minutes * 60

          assertFalse(tokens.canRefresh)
          assertEquals("pinned", tokens.get())
        }
      }

      test("refused refresh responses are told apart from transient ones") {
        assertTrue(isRefreshTokenRejected(400, """{"error":"invalid_grant"}"""))
        assertTrue(isRefreshTokenRejected(400, """{"error":"invalid_request"}"""))
        assertTrue(isRefreshTokenRejected(401, """{"error":"invalid_grant"}"""))
        // A proxy's or captive portal's own 401 / 403 is not Home Assistant refusing the token.
        assertFalse(isRefreshTokenRejected(401, ""))
        assertFalse(isRefreshTokenRejected(403, "<html>Access denied by gateway</html>"))
        assertTrue(isRefreshTokenRejected(403, """{"error":"access_denied"}"""))
        assertFalse(isRefreshTokenRejected(400, "<html>Bad gateway page</html>"))
        assertFalse(isRefreshTokenRejected(500, """{"error":"invalid_grant"}"""))
        assertFalse(isRefreshTokenRejected(502, ""))
        // A local-network-only user away from home: the token still works at home.
        assertFalse(
          isRefreshTokenRejected(
            403,
            """{"error":"access_denied","error_description":"User cannot authenticate remotely"}""",
          ),
        )
      }

      test("reconnect backoff doubles to its cap and resets") {
        val backoff = ReconnectBackoff(initial = 2.seconds, max = 30.seconds)

        assertEquals(
          listOf(2.seconds, 4.seconds, 8.seconds, 16.seconds, 30.seconds, 30.seconds),
          List(6) { backoff.next() },
        )
        backoff.reset()
        assertEquals(2.seconds, backoff.next())
      }
    }
}
