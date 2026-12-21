@file:Suppress("RestrictedApi")

package ee.schimke.terrazzo.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.remote.core.operations.layout.managers.BoxLayout
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.profile.RcPlatformProfiles
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import ee.schimke.composeai.rcplayer.protocol.RcDocumentCodec
import ee.schimke.composeai.rcplayer.protocol.RcFloatWord
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerAttribute
import ee.schimke.composeai.rcplayer.protocol.RcGraphicsLayerModifier
import ee.schimke.composeai.rcplayer.protocol.RcLayoutContent
import ee.schimke.composeai.rcplayer.protocol.RcWireLimits
import ee.schimke.ha.rc.LauncherCardDesigns
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Verifies on real Android 16+ `RemoteViews` that flattening static graphics layers in
 * [LauncherCardDesigns] draws a closed door overlay (red over green background) instead of letting
 * the platform widget player drop the `RcGraphicsLayerModifier`-bearing component.
 */
@RunWith(AndroidJUnit4::class)
class GraphicsLayerRemoteViewsTest {

  @Test
  @SdkSuppress(minSdkVersion = 36)
  fun flattenedClosedDoorLayerRendersInRemoteViews() {
    val rcDoc = RemoteComposeWriter.obtain(100, 100, RcPlatformProfiles.WIDGETS_V6)
    rcDoc.root {
      rcDoc.box(
        RecordingModifier().background(Color.GREEN).fillMaxSize(),
        BoxLayout.CENTER,
        BoxLayout.CENTER,
      ) {
        rcDoc.box(
          RecordingModifier().background(Color.RED).fillMaxSize(),
          BoxLayout.CENTER,
          BoxLayout.CENTER,
        ) {}
      }
    }
    val parsed = RcDocumentCodec.decode(rcDoc.encodeToByteArray(), RcWireLimits())
    // Inject a non-trivial graphicsLayer (rotationX = 0, transformOriginY = 0, cameraDistance = 32)
    // onto the inner red box, then flatten it as LauncherCardDesigns does for widgets.
    val secondContent =
      parsed.operations.indices.filter { parsed.operations[it] is RcLayoutContent }[1]
    val layer =
      RcGraphicsLayerModifier(
        listOf(
          RcGraphicsLayerAttribute.FloatValue(
            RcGraphicsLayerModifier.ROTATION_X,
            RcFloatWord.literal(0f),
          ),
          RcGraphicsLayerAttribute.FloatValue(
            RcGraphicsLayerModifier.TRANSFORM_ORIGIN_Y,
            RcFloatWord.literal(0f),
          ),
          RcGraphicsLayerAttribute.FloatValue(
            RcGraphicsLayerModifier.CAMERA_DISTANCE,
            RcFloatWord.literal(32f),
          ),
        ),
      )
    val withLayer =
      parsed.copy(
        operations =
          parsed.operations.take(secondContent) + layer + parsed.operations.drop(secondContent),
      )
    val flattened = with(LauncherCardDesigns) { withLayer.flattenGraphicsLayers() }
    val bytes = RcDocumentCodec.encode(flattened)

    val context = ApplicationProvider.getApplicationContext<Context>()
    val parent = FrameLayout(context)
    val remoteViews = RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(bytes)).build())
    val rendered = remoteViews.apply(context, parent)
    parent.addView(rendered, FrameLayout.LayoutParams(100, 100))
    parent.measure(
      View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
      View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.EXACTLY),
    )
    parent.layout(0, 0, 100, 100)
    val bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
    parent.draw(Canvas(bitmap))

    assertEquals("flattened closed door box must render red", Color.RED, bitmap.getPixel(50, 50))
  }
}
