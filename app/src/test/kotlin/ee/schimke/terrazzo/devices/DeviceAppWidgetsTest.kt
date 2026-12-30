@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.devices

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.widget.FrameLayout
import androidx.work.Configuration
import androidx.work.testing.WorkManagerTestInitHelper
import com.sun.net.httpserver.HttpServer
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.design.CardDesignOverrides
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.EntityState
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.terrazzo.core.widget.WidgetStore
import ee.schimke.terrazzo.wearsync.wearDeviceApps
import ee.schimke.terrazzo.widget.TerrazzoWidgetProvider
import ee.schimke.terrazzo.widget.TestApp
import ee.schimke.terrazzo.widget.WidgetSizeDp
import ee.schimke.terrazzo.widget.WidgetSync
import java.io.File
import java.net.InetAddress
import java.net.InetSocketAddress
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf

private fun app(id: String) = DeviceApps.all.first { it.id == id }

/** The home each app makes up to be looked at first. */
private fun madeUp(id: String): HaSnapshot = app(id).sample.preview().state.value.snapshot

/** [madeUp], with a strip that is on as the first one. */
private fun pictured(id: String): HaSnapshot =
  madeUp(id).let { home -> home.copy(states = home.states - "light.balcony") }

private fun CardConfig.text(key: String) = (raw[key] as? JsonPrimitive)?.contentOrNull

private fun HaSnapshot.with(vararg changed: EntityState) =
  copy(states = states + changed.associateBy { it.entityId })

private fun home(vararg entities: EntityState) = HaSnapshot().with(*entities)

private fun entity(id: String, state: String, vararg attributes: Pair<String, String>) =
  EntityState(id, state, JsonObject(attributes.associate { (k, v) -> k to JsonPrimitive(v) }))

val DeviceAppWidgetsTest by testSuite {
  test("a widget follows what it leaves out too") {
    val home = madeUp("battery-check")
    val entry =
      WidgetStore.Entry(
        1,
        HOME,
        DeviceAppWidgets.pick(app("battery-check"), home),
        deviceApp = WidgetStore.DeviceAppWidget("battery-check"),
      )
    assertEquals(
      home.states.keys.filter { it.endsWith("_battery") }.toSet(),
      entry.entities(home),
    )
  }
  for ((id, wanted) in
    mapOf(
      "wled" to "tile",
      "print-watch" to "custom:ha-bambulab-print_status-card",
      "front-door" to "picture-entity",
      "now-playing" to "media-control",
      "battery-check" to "entities",
    )) {
    test("$id finds its card") {
      assertEquals(wanted, DeviceAppWidgets.pick(app(id), madeUp(id)).type)
    }
    test("$id sends the watch that card, while it is turned on") {
      val sent = wearDeviceApps(setOf(id), madeUp(id), CardDesignOverrides()).apps.single()
      assertEquals(id, sent.id)
      assertEquals(wanted, sent.card.type)
      assertEquals(emptyList(), wearDeviceApps(emptySet(), madeUp(id), CardDesignOverrides()).apps)
    }
    test("$id says so when it finds nothing") {
      val card = DeviceAppWidgets.pick(app(id), HaSnapshot())
      assertEquals("markdown", card.type)
      assertEquals(app(id).missing, card.text("content"))
    }
  }

  test("a camera at a door comes before the others, and a lock after them") {
    val door =
      home(
        entity("camera.attic", "idle"),
        entity("camera.front_door", "idle"),
        entity("lock.hall", "locked"),
      )
    assertEquals(
      listOf("camera.front_door", "camera.attic", "lock.hall"),
      DeviceAppWidgets.choices(app("front-door"), door).map { it.text("entity") },
    )
  }

  test("the player that plays comes first, and each is offered once") {
    val players =
      home(
        entity("media_player.attic", "idle"),
        entity("media_player.kitchen", "paused"),
        entity("media_player.lounge", "playing"),
      )
    assertEquals(
      listOf("media_player.lounge", "media_player.kitchen", "media_player.attic"),
      DeviceAppWidgets.choices(app("now-playing"), players).map { it.text("entity") },
    )
  }

  test("a widget that picks its card hears of what it could pick") {
    val players =
      home(entity("media_player.attic", "idle"), entity("media_player.lounge", "playing"))
    val card = DeviceAppWidgets.pick(app("now-playing"), players)
    fun widget(automatic: Boolean) =
      WidgetStore.Entry(
        1,
        HOME,
        card,
        deviceApp = WidgetStore.DeviceAppWidget("now-playing", automatic),
      )
    assertEquals(
      setOf("media_player.attic", "media_player.lounge"),
      widget(automatic = true).entities(players),
    )
    assertEquals(setOf("media_player.lounge"), widget(automatic = false).entities(players))
  }

  test("a printer's widget hears of its sensors") {
    val printer = madeUp("print-watch")
    val widget = WidgetStore.Entry(1, HOME, DeviceAppWidgets.pick(app("print-watch"), printer))
    assertTrue(widget.entities(printer).any { it.endsWith("print_progress") })
  }

  robolectricTestSuite<DeviceAppWidgetsTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = TestApp::class
        qualifiers = "w411dp-h891dp-xxhdpi"
      },
  )
}

private const val HOME = "http://home.test"

internal class DeviceAppWidgetsTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val app = RuntimeEnvironment.getApplication() as TestApp
        val store = app.graph.widgetStore
        val preferences = app.graph.preferencesStore
        val manager: AppWidgetManager = AppWidgetManager.getInstance(app)

        init {
          WorkManagerTestInitHelper.initializeTestWorkManager(
            app,
            Configuration.Builder().setExecutor {}.build(),
          )
          // The store's file outlives a test's application.
          runBlocking { store.retainOnly(emptySet()) }
        }

        /** The device apps' widgets a launcher would list. */
        fun listed(): Set<String> =
          app.packageManager
            .getPackageInfo(app.packageName, PackageManager.GET_RECEIVERS)
            .receivers
            .orEmpty()
            .map { it.name }
            .filter { name -> DeviceApps.all.any { it.provider.java.name == name } }
            .toSet()

        /** Places [id]'s widget, as the launcher's widget list does: with no word to the app. */
        fun place(widgetId: Int, id: String) {
          val info = AppWidgetProviderInfo()
          info.provider = DeviceAppWidgets.provider(app, app(id))
          shadowOf(manager).addBoundWidget(widgetId, info)
        }

        var server: String? = null

        fun signIn(home: HaSnapshot) {
          // Not through the token vault, whose keystore Robolectric hasn't got.
          server = HOME
          app.graph.offlineCache.putSnapshot(HOME, null, home)
        }

        suspend fun current(widgetId: Int) =
          DeviceAppWidgets.current(app, widgetId, store.get(widgetId)) { server }
      }
    } asContextForEach
      {
        test("a widget is listed only while its app has its icon") {
          runTest {
            DeviceApps.syncLaunchers(app, preferences)
            assertEquals(emptySet(), listed())
            DeviceApps.setLauncher(app, preferences, app("wled"), on = true)
            assertEquals(setOf(WledWidgetProvider::class.java.name), listed())
            DeviceApps.setLauncher(app, preferences, app("wled"), on = false)
            assertEquals(emptySet(), listed())
          }
        }

        test("a placed widget sets itself up, and follows the home") {
          runTest {
            place(7, "now-playing")
            signIn(
              home(entity("media_player.attic", "idle"), entity("media_player.lounge", "playing")),
            )
            val placed = assertNotNull(current(7))
            assertEquals("media_player.lounge", placed.card.text("entity"))
            assertEquals(WidgetStore.DeviceAppWidget("now-playing"), placed.deviceApp)
            assertEquals(placed, store.get(7))

            app.graph.offlineCache.putSnapshot(
              HOME,
              null,
              home(entity("media_player.attic", "playing"), entity("media_player.lounge", "idle")),
            )
            assertEquals("media_player.attic", current(7)?.card?.text("entity"))
            assertEquals("media_player.attic", store.get(7)?.card?.text("entity"))
          }
        }

        test("a card the person picked stays") {
          runTest {
            place(7, "now-playing")
            signIn(
              home(entity("media_player.attic", "idle"), entity("media_player.lounge", "playing")),
            )
            val attic =
              DeviceAppWidgets.choices(
                  app("now-playing"),
                  assertNotNull(app.graph.offlineCache.latestSnapshot(HOME)),
                )
                .last()
            val role = WidgetStore.DeviceAppWidget("now-playing", automatic = false)
            store.put(7, HOME, attic, deviceApp = role)
            assertEquals(role, store.get(7)?.deviceApp)
            assertEquals("media_player.attic", current(7)?.card?.text("entity"))
          }
        }

        test("signed out, it says to sign in, and nothing is kept") {
          runTest {
            place(7, "wled")
            assertTrue(current(7)?.card?.text("content").orEmpty().startsWith("Sign in"))
            assertEquals(null, store.get(7))
          }
        }

        test("a card pinned from a dashboard waits for its row") {
          runTest { assertEquals(null, current(8)) }
        }

        test("it takes no place of a pinned card, and its row stays while it is placed") {
          runTest {
            place(7, "wled")
            signIn(madeUp("wled"))
            current(7)
            assertEquals(0, store.count())
            assertEquals(0, WidgetSync.reconcile(app))
            assertNotNull(store.get(7))
            store.remap(intArrayOf(7), intArrayOf(9))
            assertEquals("wled", store.get(9)?.deviceApp?.appId)
            assertEquals(1, WidgetSync.reconcile(app))
            assertEquals(emptyList(), store.installed.first())
          }
        }

        // Also what draws the pictures of the launcher's widget list
        // (scripts/device-app-widget-previews.sh).
        for ((id, sizes) in Listed.sizes) {
          for ((name, size) in sizes) {
            for (night in listOf(false, true)) {
              test("$id draws at $name${if (night) " at night" else ""}") {
                RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
                Pictures.use { server ->
                  val home = pictured(id).withPicturesAtRoot()
                  val card = DeviceAppWidgets.pick(app(id), home)
                  val views =
                    assertNotNull(
                      TerrazzoWidgetProvider().renderPreview(app, server, card, home, size),
                    )
                  val view = FrameLayout(app).also { it.addView(views.apply(app, it)) }
                  val bitmap = draw(view, size.widthDp * 3, size.heightDp * 3)
                  val dir = File("build/device-app-widgets").also { it.mkdirs() }
                  File(dir, "$id-$name${if (night) "-night" else ""}.png").outputStream().use {
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
                  }
                  val pixels = IntArray(bitmap.width * bitmap.height)
                  bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                  assertTrue(pixels.toSet().size > 20, "drew nothing")
                }
              }
            }
          }
        }

        test("each has a name, a picture and a size for the launcher's list") {
          for (device in DeviceApps.all) {
            val receiver =
              app.packageManager.getReceiverInfo(
                DeviceAppWidgets.provider(app, device),
                PackageManager.GET_META_DATA or PackageManager.MATCH_DISABLED_COMPONENTS,
              )
            assertEquals(device.name, receiver.loadLabel(app.packageManager).toString())
            val xml =
              app.resources.getXml(
                receiver.metaData.getInt(AppWidgetManager.META_DATA_APPWIDGET_PROVIDER),
              )
            while (xml.eventType != org.xmlpull.v1.XmlPullParser.START_TAG) xml.next()
            val attributes = app.resources.obtainAttributes(xml, Listed.attributes)
            assertTrue(Listed.attributes.indices.all(attributes::hasValue), device.id)
            attributes.recycle()
          }
        }
      }
  })

/** In an object, as Robolectric's sandbox can't read this file's own values. */
private object Listed {
  val attributes =
    intArrayOf(
        android.R.attr.previewImage,
        android.R.attr.description,
        android.R.attr.targetCellWidth,
        android.R.attr.targetCellHeight,
      )
      .sortedArray()

  /** The slot of so many cells on a phone, the first being where each widget starts. */
  private fun cells(columns: Int, rows: Int) =
    "${columns}x$rows" to WidgetSizeDp(90 * columns - 16, 118 * rows - 16)

  val sizes =
    mapOf(
      "wled" to listOf(cells(2, 1), cells(4, 1), cells(2, 2)),
      "print-watch" to listOf(cells(4, 2), cells(3, 2)),
      "front-door" to listOf(cells(4, 2), cells(2, 2)),
      "now-playing" to listOf(cells(4, 1), cells(4, 2)),
      "battery-check" to listOf(cells(4, 2), cells(3, 2), cells(4, 3)),
    )
}

/** The samples' pictures, which their own made-up homes name by file. */
private object Pictures {
  fun use(block: (baseUrl: String) -> Unit) {
    val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
    server.createContext("/") { call ->
      val picture = File("../samples/shared/pictures", File(call.requestURI.path).name)
      if (picture.isFile) {
        call.responseHeaders.add("Content-Type", "image/jpeg")
        call.sendResponseHeaders(200, picture.length())
        call.responseBody.use { out -> picture.inputStream().use { it.copyTo(out) } }
      } else {
        call.sendResponseHeaders(404, -1)
        call.close()
      }
    }
    server.start()
    try {
      block("http://localhost:${server.address.port}")
    } finally {
      server.stop(0)
    }
  }
}

private fun HaSnapshot.withPicturesAtRoot() =
  copy(
    states =
      states.mapValues { (_, state) ->
        val picture = (state.attributes["entity_picture"] as? JsonPrimitive)?.contentOrNull
        if (picture == null) state
        else
          state.copy(
            attributes =
              JsonObject(state.attributes + ("entity_picture" to JsonPrimitive("/$picture"))),
          )
      },
  )

private fun draw(view: View, width: Int, height: Int): Bitmap {
  // In a window, as Android's player learns its density when attached.
  Robolectric.buildActivity(Activity::class.java).setup().get().setContentView(view)
  val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
  // The player measures its text on the first pass and lays it out on the second.
  repeat(2) {
    view.measure(
      View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
    )
    view.layout(0, 0, width, height)
    bitmap.eraseColor(0)
    view.draw(Canvas(bitmap))
  }
  return bitmap
}
