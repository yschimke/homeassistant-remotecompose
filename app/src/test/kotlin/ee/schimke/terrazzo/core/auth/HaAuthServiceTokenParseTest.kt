package ee.schimke.terrazzo.core.auth

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

/**
 * Unit coverage for [HaAuthService.parseTokenResponse]. The refresh call itself talks to the live
 * OkHttp engine and gets covered end-to-end via instrumented tests; this verifies the JSON shape we
 * expect from HA's `/auth/token` endpoint.
 */
val HaAuthServiceTokenParseTest by testSuite {
  test("parses access refresh and expires") {
    val body =
      """
      {
        "access_token": "abc",
        "refresh_token": "xyz",
        "expires_in": 1800,
        "token_type": "Bearer"
      }
      """
        .trimIndent()

    val tokens = HaAuthService.parseTokenResponse(body)

    assertEquals("abc", tokens.accessToken)
    assertEquals("xyz", tokens.refreshToken)
    assertEquals(1800L, tokens.expiresInSeconds)
    assertEquals("Bearer", tokens.tokenType)
  }

  test("missing refresh token is null") {
    // HA usually doesn't rotate the refresh token on the
    // `grant_type=refresh_token` exchange, so the field is often absent.
    val body =
      """
      { "access_token": "abc", "expires_in": 1800, "token_type": "Bearer" }
      """
        .trimIndent()

    val tokens = HaAuthService.parseTokenResponse(body)

    assertEquals("abc", tokens.accessToken)
    assertNull(tokens.refreshToken)
  }

  test("unknown fields are ignored") {
    val body =
      """
      { "access_token": "abc", "ha_auth_provider": { "id": "homeassistant" } }
      """
        .trimIndent()

    val tokens = HaAuthService.parseTokenResponse(body)

    assertEquals("abc", tokens.accessToken)
  }

  test("garbage body throws") {
    assertFailsWith<Exception> { HaAuthService.parseTokenResponse("not json") }
  }
}
