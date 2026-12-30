package ee.schimke.terrazzo.devices

import android.app.Application
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.design.DeviceInfo
import ee.schimke.ha.embed.AppTemplate
import ee.schimke.ha.embed.planHome
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.samples.PrintWatch
import ee.schimke.terrazzo.core.prefs.DeviceAppOffers
import ee.schimke.terrazzo.core.prefs.PreferencesStore
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.hours
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private val home =
  HaSnapshot(
    states =
      listOf(
          EntityState("light.strip", "on", JsonObject(emptyMap())),
          EntityState("light.lamp", "on", JsonObject(emptyMap())),
          EntityState("media_player.den", "playing", JsonObject(emptyMap())),
          EntityState(
            "sensor.door_battery",
            "9",
            JsonObject(mapOf("device_class" to JsonPrimitive("battery"))),
          ),
        )
        .associateBy { it.entityId },
    devices = mapOf("light.strip" to DeviceInfo("wled"), "light.lamp" to DeviceInfo("hue")),
  )

private fun offered(
  entityId: String,
  launchers: Set<String> = emptySet(),
  offers: DeviceAppOffers = DeviceAppOffers(emptySet(), 0L),
  nowMs: Long = 100.hours.inWholeMilliseconds,
) = DeviceApps.toOffer(entityId, home, launchers, offers, nowMs)?.id

val DeviceAppsTest by testSuite {
  for ((entity, app) in
    mapOf(
      "light.strip" to "wled",
      "light.lamp" to null,
      "media_player.den" to "now-playing",
      "sensor.door_battery" to "battery-check",
      "light.gone" to null,
    )) {
    test("using $entity offers $app") { assertEquals(app, offered(entity)) }
  }

  test("an app with an icon isn't offered") {
    assertEquals(null, offered("light.strip", launchers = setOf("wled")))
  }

  test("an answered offer isn't made again") {
    assertEquals(null, offered("light.strip", offers = DeviceAppOffers(setOf("wled"), 0L)))
  }

  test("a second app waits a day") {
    val answered = DeviceAppOffers(setOf("wled"), 90.hours.inWholeMilliseconds)
    assertEquals(null, offered("media_player.den", offers = answered))
    assertEquals(
      "now-playing",
      offered("media_player.den", offers = answered, nowMs = 115.hours.inWholeMilliseconds),
    )
  }

  for ((name, camera, live) in
    listOf(
      Triple("plays the camera of a printer", "idle", setOf("camera.p1s_camera")),
      Triple("has no camera while it is unavailable", "unavailable", emptySet()),
      Triple("needs no camera", null, emptySet()),
    )) {
    test("Print Watch $name") {
      val home = PrintWatch.preview().state.value
      val states = home.snapshot.states
      val now =
        if (camera == null) states - "camera.p1s_camera"
        else
          states +
            ("camera.p1s_camera" to states.getValue("camera.p1s_camera").copy(state = camera))
      val plan =
        planHome(
          AppTemplate.parse(PrintWatch.app.template, PrintWatch.app.id),
          home.snapshot.copy(states = now),
          home.deviceNames,
        )
      assertEquals(live, plan.liveCameras())
      // The print itself shows either way.
      assertContains(
        plan.groups.first().items.single().cards.map { it.type },
        "custom:ha-bambulab-print_status-card",
      )
    }
  }

  robolectricTestSuite<DeviceAppLaunchersTestContent>(
    "API 35",
    testConfig =
      TestConfig.robolectric {
        sdk = 35
        application = Application::class
      },
  )
}

internal class DeviceAppLaunchersTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val context: Application = ApplicationProvider.getApplicationContext()
        val preferences = PreferencesStore(context)

        /** The device apps a launcher would list. */
        fun icons(): Set<String> =
          context.packageManager
            .queryIntentActivities(
              Intent(Intent.ACTION_MAIN)
                .addCategory(Intent.CATEGORY_LAUNCHER)
                .setPackage(context.packageName),
              0,
            )
            .map { it.activityInfo.name.substringAfterLast('.') }
            .toSet()
            .intersect(DeviceApps.all.map { it.alias }.toSet())
      }
    } asContextForEach
      {
        test("no icon shows until it is asked for, and it goes again") {
          runTest {
            DeviceApps.syncLaunchers(context, preferences)
            assertEquals(emptySet(), icons())
            val wled = DeviceApps.all.first { it.id == "wled" }
            DeviceApps.setLauncher(context, preferences, wled, on = true)
            assertEquals(setOf("Wled"), icons())
            assertEquals(setOf("wled"), preferences.deviceAppOffers.first().offered)
            DeviceApps.setLauncher(context, preferences, wled, on = false)
            assertEquals(emptySet(), icons())
          }
        }

        test("every app has its own icon, name and task in the manifest") {
          runTest {
            DeviceApps.all.forEach { app ->
              DeviceApps.setLauncher(context, preferences, app, on = true)
            }
            assertEquals(DeviceApps.all.map { it.alias }.toSet(), icons())
            val pm = context.packageManager
            val tasks =
              DeviceApps.all.map { app ->
                val alias = pm.getActivityInfo(DeviceApps.launcher(context, app), 0)
                assertEquals(app.activity.java.name, alias.targetActivity)
                assertEquals(app.name, alias.loadLabel(pm).toString())
                assertNotNull(alias.taskAffinity)
              }
            assertEquals(DeviceApps.all.size, tasks.toSet().size)
          }
        }
      }
  })
