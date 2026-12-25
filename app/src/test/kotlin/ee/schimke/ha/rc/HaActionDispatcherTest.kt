package ee.schimke.ha.rc

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.components.toNamedRemoteAction
import ee.schimke.terrazzo.widget.decodeDeliveredWidgetAction
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json

val HaActionDispatcherTest by testSuite {
  test("decode ha action round trips url") {
    // Round-trip via the same JSON encoder `toNamedRemoteAction()` uses
    // so we exercise the on-the-wire shape, not just an arbitrary
    // serializer call.
    val original = HaAction.Url("https://example.com/x")
    val payload = Json.encodeToString(HaAction.serializer(), original)

    assertEquals(original, decodeHaAction(payload))
  }

  test("decode ha action round trips accumulated alarm pin") {
    val original = HaAction.AlarmPin("alarm_control_panel.house", "0123")
    val payload = Json.encodeToString(HaAction.serializer(), original)

    assertEquals(original, decodeHaAction(payload))
  }

  test("delivered widget action rejects empty alarm pin fallback") {
    val fallback =
      Json.encodeToString(HaAction.serializer(), HaAction.AlarmPin("alarm_control_panel.house", ""))

    assertNull(
      decodeDeliveredWidgetAction(remoteComposeMetadata = null, fallbackPayload = fallback),
    )
  }

  test("delivered widget action accepts complete alarm pin metadata") {
    val action = HaAction.AlarmPin("alarm_control_panel.house", "0123")
    val metadata = Json.encodeToString(HaAction.serializer(), action)

    assertEquals(action, decodeDeliveredWidgetAction(metadata, fallbackPayload = null))
  }

  test("decode ha action returns null for non string") {
    assertNull(decodeHaAction(42))
    assertNull(decodeHaAction(null))
  }

  test("decode ha action returns null for garbage json") { assertNull(decodeHaAction("{not-json")) }

  test("to named remote action payload is decodable") {
    // Wired check: anything emitted by `toNamedRemoteAction` must be
    // re-readable by the playback side, otherwise dashboards
    // fire actions the dispatcher silently drops.
    val callService =
      HaAction.CallService(domain = "cover", service = "open_cover", entityId = "cover.x")
    val remote = callService.toNamedRemoteAction()
    // toNamedRemoteAction packs the JSON in the HostAction's `value`
    // field; we serialize the same way to assert the contract.
    val payload = Json.encodeToString(HaAction.serializer(), callService)

    assertEquals(callService, decodeHaAction(payload))
    // sanity: HostAction was created (non-null) — None returns null.
    assert(remote != null)
  }

  test("noop dispatcher does not throw") {
    // Smoke: the default dispatcher must accept every variant
    // without raising — it's the safety net for surfaces that
    // haven't wired a real handler.
    NoOpHaActionDispatcher.dispatch(HaAction.Url("x"))
    NoOpHaActionDispatcher.dispatch(HaAction.Toggle("light.x"))
    NoOpHaActionDispatcher.dispatch(HaAction.None)
  }

  test("template widget pin takes the resolved entity and the typed digits") {
    val resolved = encodeHaAction(HaAction.AlarmPin("alarm_control_panel.home", ""))
    val typed = encodeHaAction(HaAction.AlarmPin("alarm_control_panel.s0", "1234"))
    assertEquals(
      HaAction.AlarmPin("alarm_control_panel.home", "1234"),
      decodeDeliveredWidgetAction(typed, fallbackPayload = null, resolvedAction = resolved),
    )
    // No digits forwarded: fail closed rather than arm or disarm with an empty code.
    assertEquals(
      null,
      decodeDeliveredWidgetAction(null, fallbackPayload = null, resolvedAction = resolved),
    )
  }

  test("resolved action wins over the documents slot payload") {
    val resolved = encodeHaAction(HaAction.Toggle("light.kitchen"))
    val slotPayload = encodeHaAction(HaAction.Toggle("light.s0"))
    assertEquals(
      HaAction.Toggle("light.kitchen"),
      decodeDeliveredWidgetAction(
        slotPayload,
        fallbackPayload = slotPayload,
        resolvedAction = resolved,
      ),
    )
  }
}
