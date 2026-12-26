package ee.schimke.terrazzo.capture

import android.Manifest
import android.app.Application
import android.content.ContentProvider
import android.content.ContentValues
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.net.Uri
import android.os.ParcelFileDescriptor
import de.infix.testBalloon.framework.core.TestConfig
import de.infix.testBalloon.framework.core.testSuite
import de.infix.testBalloon.integration.robolectric.RobolectricTestSuiteContent
import de.infix.testBalloon.integration.robolectric.robolectric
import de.infix.testBalloon.integration.robolectric.robolectricTestSuite
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.terrazzo.core.capture.CaptureArchive
import ee.schimke.terrazzo.core.capture.CaptureEvent
import ee.schimke.terrazzo.core.capture.CaptureManifest
import ee.schimke.terrazzo.core.capture.CaptureSurfaces
import java.io.FileNotFoundException
import kotlin.io.path.createTempFile
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment

/** The way in for an agent: only a caller holding what the adb shell holds gets a capture. */
val SessionCaptureProviderTest by testSuite {
  robolectricTestSuite<SessionCaptureProviderTestContent>(
    "API 36",
    testConfig =
      TestConfig.robolectric {
        sdk = 36
        application = Application::class
      },
  )
}

internal class SessionCaptureProviderTestContent :
  RobolectricTestSuiteContent({
    testFixture {
      object {
        val provider: ContentProvider =
          Robolectric.buildContentProvider(SessionCaptureProvider::class.java)
            .create(
              ProviderInfo().apply {
                authority = base.authority
                exported = true
                grantUriPermissions = true
                readPermission = Manifest.permission.DUMP
                writePermission = Manifest.permission.DUMP
              },
            )
            .get()

        fun stop() {
          SessionCaptures.stop(context)
        }
      }
    } closeWith
      {
        stop()
      } asContextForEach
      {
        test("only the shell is let in") {
          @Suppress("DEPRECATION")
          val installed =
            assertNotNull(
              context.packageManager.resolveContentProvider(
                base.authority!!,
                PackageManager.GET_META_DATA,
              ),
            )
          // DUMP is signature|privileged|development: the shell's, never a user's to grant.
          assertEquals(Manifest.permission.DUMP, installed.readPermission)
          assertEquals(Manifest.permission.DUMP, installed.writePermission)
          assertNull(installed.pathPermissions)
          // The framework checks neither for call(), so it must do nothing.
          assertNull(provider.call("start", null, null))
          assertNull(SessionCaptures.active.value)
        }

        test("a capture started while the last is saved leaves it alone") {
          val first = SessionCaptures.start(context)
          var second: String? = null
          // Hears the end as it happens, which is before the first is saved.
          val watcher =
            CoroutineScope(Dispatchers.Unconfined).launch {
              SessionCaptures.active.collect {
                if (it == null && second == null) second = SessionCaptures.start(context)
              }
            }
          val saved = assertNotNull(SessionCaptures.stop(context))
          watcher.cancel()
          assertEquals(first, SessionCaptures.idOf(saved))
          assertEquals(CaptureManifest.FORMAT, CaptureArchive.read(saved).manifest.format)
          assertNotEquals(first, assertNotNull(second))
          assertEquals(second, SessionCaptures.runningId)
        }

        test("the shell marks stops and reads a capture") {
          val id = SessionCaptures.start(context, label = "garage")
          assertFailsWith<IllegalStateException> { SessionCaptures.start(context) }
          assertEquals(1, provider.query(running, null, null, null, null)!!.count)
          assertEquals(
            1,
            provider.update(
              running,
              ContentValues().apply { put("note", "half open here") },
              null,
              null,
            ),
          )
          SessionCaptures.widgetAction(
            7,
            HaAction.CallService("cover", "open_cover", "cover.garage", JsonObject(emptyMap())),
            "sent",
          )

          assertEquals(1, provider.delete(running, null, null))
          assertEquals(id, SessionCaptures.saved.value?.let(SessionCaptures::idOf))
          assertEquals(0, provider.delete(running, null, null))
          assertEquals(0, provider.query(running, null, null, null, null)!!.count)
          provider.query(base, null, null, null, null)!!.use {
            it.moveToFirst()
            assertEquals(id, it.getString(0).substringBefore('.'))
          }

          val copy = createTempFile(suffix = ".zip").toFile()
          val file = provider.openFile(Uri.withAppendedPath(base, "latest"), "r")!!
          ParcelFileDescriptor.AutoCloseInputStream(file).use { from ->
            copy.outputStream().use { from.copyTo(it) }
          }
          val capture = CaptureArchive.read(copy)
          assertEquals("garage", capture.manifest.label)
          assertEquals(
            "half open here",
            capture.events.filterIsInstance<CaptureEvent.Note>().single().text,
          )
          val action = capture.events.filterIsInstance<CaptureEvent.Action>().single()
          assertEquals(CaptureSurfaces.WIDGET to "widget-7", action.surface to action.slot)
        }

        test("only captures can be read and only read") {
          SessionCaptures.start(context)
          SessionCaptures.stop(context)
          for (name in listOf("../../databases/x", "nope", "")) {
            assertFailsWith<FileNotFoundException>(name) {
              provider.openFile(base.buildUpon().appendPath(name).build(), "r")
            }
          }
          assertFailsWith<SecurityException> {
            provider.openFile(Uri.withAppendedPath(base, "latest"), "rw")
          }
          assertFailsWith<IllegalArgumentException> {
            provider.delete(Uri.withAppendedPath(base, "latest"), null, null)
          }
          assertEquals(1, SessionCaptures.list(context).size)
        }

        test("touches on a lock or alarm are secret") {
          fun card(entity: String) =
            CardConfig(
              "tile",
              JsonObject(mapOf("entity" to kotlinx.serialization.json.JsonPrimitive(entity))),
            )
          assertTrue(SessionCaptures.touchesAreSecret(card("lock.front")))
          assertTrue(SessionCaptures.touchesAreSecret(card("alarm_control_panel.home")))
          assertFalse(SessionCaptures.touchesAreSecret(card("cover.garage")))
        }
      }
  })

private val context
  get() = RuntimeEnvironment.getApplication()

private val base by lazy { Uri.parse("content://${context.packageName}.capture") }

private val running by lazy { Uri.withAppendedPath(base, "running") }
