package ee.schimke.ha.client

import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

/** When the phone hands its design sign-in to Home Assistant (`terrazzo/design_account/link`). */
@OptIn(ExperimentalEncodingApi::class)
class DesignAccountLinkTest {
  private fun token(login: String, signature: String = "sig") =
    Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT)
      .encode("device|$login|1893456000000".encodeToByteArray()) + "." + signature

  private val mine = token("yschimke")
  private val hosted = "https://ha.coo.ee/designs/v1"
  private val unlinked = DesignAccountStatus(linked = false, canLink = true)

  @Test
  fun theLoginIsReadFromADeviceToken() {
    assertEquals("yschimke", designTokenLoginOf(mine))
    assertNull(designTokenLoginOf("pasted-from-elsewhere"))
    assertNull(designTokenLoginOf(""))
  }

  @Test
  fun anAdministratorLinksAnUnlinkedHomeAssistant() {
    assertTrue(shouldLinkDesignAccount(unlinked, mine, hosted))
    assertTrue(shouldLinkDesignAccount(unlinked, mine, "https://ha.coo.ee"))
    assertTrue(shouldLinkDesignAccount(unlinked, mine, ""))
    assertFalse(shouldLinkDesignAccount(unlinked.copy(canLink = false), mine, hosted), "not admin")
    assertFalse(shouldLinkDesignAccount(unlinked, "", hosted), "signed out")
  }

  @Test
  fun aTokenForAnotherDesignServerIsNeverSentToHomeAssistant() {
    for (server in
      listOf("https://designs.example/designs/v1", "http://ha.coo.ee", "https://ha.coo.ee.evil")) {
      assertFalse(shouldLinkDesignAccount(unlinked, mine, server), server)
      assertFalse(isDesignAccountServer(server), server)
    }
  }

  @Test
  fun theSameTokenIsNotSentAgainButAFreshOneOfTheSameAccountIs() {
    val held =
      DesignAccountStatus(
        linked = true,
        login = "yschimke",
        fingerprint = designTokenFingerprint(mine),
        canLink = true,
      )
    assertFalse(shouldLinkDesignAccount(held, mine, hosted))
    assertTrue(shouldLinkDesignAccount(held, token("yschimke", "newer"), hosted))
    assertTrue(shouldLinkDesignAccount(held.copy(rejected = true), mine, hosted), "refused")
  }

  @Test
  fun anotherAccountsWorkingLinkIsLeftAlone() {
    val theirs =
      DesignAccountStatus(
        linked = true,
        login = "someone",
        fingerprint = "0".repeat(16),
        canLink = true,
      )
    assertFalse(shouldLinkDesignAccount(theirs, mine, hosted))
    // A link the design server refuses is dead anyway: replaced.
    assertTrue(shouldLinkDesignAccount(theirs.copy(rejected = true), mine, hosted))
  }

  @Test
  fun theIntegrationsAnswerIsRead() {
    val status =
      DesignAccountStatus.of(
        Json.parseToJsonElement(
            """{"linked": true, "server": "https://ha.coo.ee", "login": "yschimke",
               "fingerprint": "0123456789abcdef", "rejected": false, "can_link": true}""",
          )
          .jsonObject,
      )
    assertEquals(
      DesignAccountStatus(true, "yschimke", "0123456789abcdef", rejected = false, canLink = true),
      status,
    )
    // As design_account_route.fingerprint computes it (design_account_route_test.py).
    assertEquals("ba7816bf8f01cfea", designTokenFingerprint("abc"))
  }
}
