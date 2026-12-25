package ee.schimke.terrazzo.notify

import de.infix.testBalloon.framework.core.testSuite
import ee.schimke.ha.client.HaPushNotification
import ee.schimke.ha.model.EntityState
import ee.schimke.terrazzo.wearsync.proto.WearNotificationAction
import ee.schimke.terrazzo.wearsync.proto.WearSyncPaths
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

val WearNotificationsTest by testSuite {
  test("a toggleable entity gives the watch its name state and a toggle") {
    val light =
      EntityState(
        "light.kitchen",
        "on",
        buildJsonObject { put("friendly_name", JsonPrimitive("Kitchen light")) },
      )
    val payload = WearNotifications.payload(7, BASE_URL, message, light, nowMs = 1_000)
    assertEquals("Kitchen", payload.title)
    assertEquals("Left on", payload.message)
    assertEquals("kitchen", payload.tag)
    assertEquals("Kitchen light", payload.entityName)
    assertEquals("light.kitchen", payload.toggleEntityId)
    assertEquals(listOf(WearNotificationAction("ACK", "OK")), payload.actions)
    assertEquals(false, payload.update)
  }

  test("a sensor has no toggle and a message without an entity no subject") {
    val sensor = EntityState("sensor.washer", "12")
    assertEquals("", WearNotifications.payload(1, BASE_URL, message, sensor).toggleEntityId)
    val plain = WearNotifications.payload(1, BASE_URL, message, null)
    assertEquals("", plain.entityName)
    assertEquals("", plain.entityState)
    assertEquals("", plain.toggleEntityId)
  }

  test("a button that opens a uri stays on the phone") {
    val withLink =
      message.copy(
        actions = message.actions + HaPushNotification.Action("URI", "Open", uri = "/lovelace/0"),
      )
    assertEquals(
      listOf(WearNotificationAction("ACK", "OK")),
      WearNotifications.payload(1, BASE_URL, withLink, null).actions,
    )
  }

  test("notification paths round trip every id") {
    for (id in listOf(0, 1, -1, Int.MIN_VALUE, Int.MAX_VALUE, "tag:washer".hashCode())) {
      assertEquals(id, WearSyncPaths.notificationId(WearSyncPaths.notificationPath(id)))
    }
    assertNull(WearSyncPaths.notificationId("/wear/pinned"))
    assertNull(WearSyncPaths.notificationId(WearSyncPaths.NOTIFICATION_PREFIX + "zz"))
  }
}

private const val BASE_URL = "http://homeassistant.test:8123"

private val message =
  HaPushNotification(
    message = "Left on",
    title = "Kitchen",
    tag = "kitchen",
    entityId = "light.kitchen",
    actions = listOf(HaPushNotification.Action("ACK", "OK")),
  )
