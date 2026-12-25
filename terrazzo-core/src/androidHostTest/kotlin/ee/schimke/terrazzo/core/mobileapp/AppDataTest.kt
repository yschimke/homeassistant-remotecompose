package ee.schimke.terrazzo.core.mobileapp

import de.infix.testBalloon.framework.core.testSuite
import kotlin.test.assertEquals
import kotlinx.serialization.json.Json

val AppDataTest by testSuite {
  test("without a relay only the websocket channel is asked") {
    assertEquals(
      """{"push_websocket_channel":true}""",
      json.encodeToString(AppData.serializer(), AppData.of(null)),
    )
  }

  test("a relay adds the push url and token pair") {
    assertEquals(
      """{"push_websocket_channel":true,"push_url":"https://relay.test/haPush","push_token":"t1"}""",
      json.encodeToString(
        AppData.serializer(),
        AppData.of(PushTarget("https://relay.test/haPush", "t1")),
      ),
    )
  }

  /** The webhook envelope exactly as HA's `WEBHOOK_PAYLOAD_SCHEMA` takes an encrypted call. */
  test("the encrypted webhook always says it is encrypted") {
    assertEquals(
      """{"type":"update_registration","encrypted":true,"encrypted_data":"c2VhbGVk"}""",
      json.encodeToString(
        EncryptedWebhook.serializer(),
        EncryptedWebhook("update_registration", encrypted = true, encryptedData = "c2VhbGVk"),
      ),
    )
  }
}

private val json = Json { ignoreUnknownKeys = true }
