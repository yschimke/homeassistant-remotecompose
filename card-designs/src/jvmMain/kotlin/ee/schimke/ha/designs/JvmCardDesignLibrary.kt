package ee.schimke.ha.designs

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import ee.schimke.composeai.rccreation.compose.capture.RemoteCreationDisplayInfo
import ee.schimke.composeai.rccreation.compose.modifier.RemoteModifier
import ee.schimke.composeai.rccreation.compose.modifier.fillMaxWidth
import ee.schimke.composeai.rcplayer.compose.LocalRcTimeSource
import ee.schimke.composeai.rcplayer.compose.RcComposePlayer
import ee.schimke.composeai.rcplayer.runtime.RcNamedValue
import ee.schimke.composeai.rcplayer.runtime.RcTimeSnapshot
import ee.schimke.composeai.rcplayer.runtime.RcTimeSource
import ee.schimke.ha.model.CardConfig
import ee.schimke.ha.model.HaSnapshot
import ee.schimke.ha.rc.CardRegistry
import ee.schimke.ha.rc.CardSnapshotBindings
import ee.schimke.ha.rc.CardTemplatePlayback
import ee.schimke.ha.rc.CommonCaptureHost
import ee.schimke.ha.rc.LocalHaClock
import ee.schimke.ha.rc.ProvideCardRegistry
import ee.schimke.ha.rc.RenderChild
import ee.schimke.ha.rc.androidXExperimentalWrap
import ee.schimke.ha.rc.captureRemoteDocument
import ee.schimke.ha.rc.cardDataSignature
import ee.schimke.ha.rc.cardEntityIds
import ee.schimke.ha.rc.cardSnapshotBindings
import ee.schimke.ha.rc.components.HaUberTheme
import ee.schimke.ha.rc.components.ProvideCardStyle
import ee.schimke.ha.rc.components.ThemeStyle
import ee.schimke.ha.rc.components.cardPalette
import java.io.File
import kotlin.system.exitProcess
import kotlin.time.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

/**
 * Generates the card design library on the JVM, with no Android: captured with the Compose
 * Multiplatform creation fork under the app's operations ([LibraryCaptureProfile]), its previews
 * drawn by the Compose Multiplatform player. `./gradlew :card-designs:generateCardDesigns`.
 *
 * The previews are shared out among one worker process per processor (`--previews <staging> <shard>
 * <shards>`, this same main), as Compose scenes can only draw on one thread of a process.
 */
fun main(args: Array<String>) {
  // Before any capture: card code may draw an ImageBitmap, as in the app and previews.
  JvmComposeGraphics.ensureRegistered()
  if (args.size == 4 && args[0] == PREVIEWS_ARG) {
    CardDesignLibrary.drawPreviews(
      File(args[1]),
      JvmCardPreviewRenderer(),
      shard = args[2].toInt(),
      shards = args[3].toInt(),
    )
    // The Compose scenes leave non-daemon threads behind.
    exitProcess(0)
  }
  val target =
    File(
      args.singleOrNull()
        ?: run {
          System.err.println("usage: JvmCardDesignLibrary <output directory>")
          exitProcess(2)
        },
    )
  val previews = JvmCardPreviewRenderer()
  val shards = Runtime.getRuntime().availableProcessors()
  val count =
    CardDesignLibrary.generate(
      target,
      CommonCaptureHost(LibraryCaptureProfile.OPERATIONS),
      previews,
    ) { staging ->
      if (shards == 1) CardDesignLibrary.drawPreviews(staging, previews)
      else drawPreviewsInWorkers(staging, shards)
    }
  println("card designs: $count designs in $target")
  // The Compose scenes leave non-daemon threads behind.
  exitProcess(0)
}

/** Draws [staging]'s previews in [shards] processes running this main, one shard each. */
private fun drawPreviewsInWorkers(staging: File, shards: Int) {
  val java = File(System.getProperty("java.home"), "bin/java").path
  val workers =
    (0 until shards).map { shard ->
      ProcessBuilder(
          java,
          "-Xmx$WORKER_HEAP",
          "-Dfile.encoding=UTF-8",
          "-cp",
          System.getProperty("java.class.path"),
          "ee.schimke.ha.designs.JvmCardDesignLibraryKt",
          PREVIEWS_ARG,
          staging.absolutePath,
          "$shard",
          "$shards",
        )
        .inheritIO()
        .start()
    }
  val failed = workers.withIndex().filter { (_, worker) -> worker.waitFor() != 0 }
  check(failed.isEmpty()) {
    "preview workers ${failed.map { it.index }} of $shards failed (exit ${failed.map { it.value.exitValue() }})"
  }
}

private const val PREVIEWS_ARG = "--previews"
private const val WORKER_HEAP = "1g"

/** Previews drawn by the Compose Multiplatform player, as the web app plays a design. */
class JvmCardPreviewRenderer(private val density: Float = 2f) : CardPreviewRenderer {
  init {
    JvmComposeGraphics.ensureRegistered()
  }

  override fun render(
    playback: CardTemplatePlayback,
    card: CardConfig?,
    snapshot: HaSnapshot?,
  ): ByteArray {
    val values =
      if (snapshot != null)
        namedValues(playback.bindings(snapshot, CardPreviewRenderer.PREVIEW_CLOCK))
      else emptyMap()
    return render(playback.bytes, values)
  }

  /**
   * The template [bytes] drawn as a PNG with [values] pushed as its named values (a card's own by
   * bare name, `light.s0.state`; a shared one by its `HA:` name), at the card's own height, at most
   * [MAX_HEIGHT_PX]: what an agent session shows a draft with sample values.
   */
  fun render(bytes: ByteArray, values: Map<String, RcNamedValue>): ByteArray {
    val width = (CardPreviewRenderer.CARD_WIDTH_DP * density).toInt()
    // Laid out once at the tallest preview allowed to learn the card's own height, then drawn at
    // exactly that.
    var height = 0
    scene(width, MAX_HEIGHT_PX) {
        Box(Modifier.onSizeChanged { height = it.height }) { Card(bytes, values) }
      }
      .use { it.render() }
    val image =
      scene(width, height.coerceIn(1, MAX_HEIGHT_PX)) { Card(bytes, values) }
        .use { scene ->
          scene.render()
          // Past any entrance animation.
          scene.render(SETTLED_NANOS)
        }
    return requireNotNull(image.encodeToData(EncodedImageFormat.PNG)).bytes
  }

  /**
   * How tall the template [bytes] draws itself with [bindings]' values in [widthDp] of room at
   * [fontScale], in dp.
   */
  fun heightDp(
    bytes: ByteArray,
    widthDp: Int,
    fontScale: Float,
    bindings: CardSnapshotBindings,
  ): Int {
    val values = namedValues(bindings)
    var height = 0
    ImageComposeScene(widthDp, MAX_HEIGHT_PX, Density(1f, fontScale)) {
        CompositionLocalProvider(LocalRcTimeSource provides PreviewTimeSource) {
          Box(Modifier.width(widthDp.dp).onSizeChanged { height = it.height }) {
            RcComposePlayer(
              bytes,
              namedValues = mutableStateMapOf<String, RcNamedValue>().apply { putAll(values) },
            )
          }
        }
      }
      .use { it.render() }
    return height
  }

  /**
   * [card] as its converter draws it with [snapshot]'s values, for one no library design covers: a
   * stack or grid, a camera picture (its placeholder), a tile with unusual options. The app draws
   * these the same way.
   */
  suspend fun renderCard(
    card: CardConfig,
    snapshot: HaSnapshot,
    cardStyle: HaUberTheme,
    dark: Boolean,
    registry: CardRegistry,
  ): ByteArray {
    val clock = CardPreviewRenderer.PREVIEW_CLOCK
    val palette = cardStyle.cardPalette(ThemeStyle.entries.first(), dark)
    val bytes =
      captureRemoteDocument(
        RemoteCreationDisplayInfo(
          width = (CardPreviewRenderer.CARD_WIDTH_DP * density).toInt(),
          height = MAX_HEIGHT_PX,
          densityDpi = (160 * density).toInt(),
          fontScale = 1f,
        ),
        androidXExperimentalWrap,
        encodePng = { bitmap ->
          Image.makeFromBitmap(bitmap.asSkiaBitmap()).encodeToData(EncodedImageFormat.PNG)?.bytes
        },
      ) {
        CompositionLocalProvider(LocalHaClock provides clock) {
          ProvideCardRegistry(registry) {
            ProvideCardStyle(cardStyle, palette, dark) {
              RenderChild(card, snapshot, RemoteModifier.fillMaxWidth())
            }
          }
        }
      }
    // A card that bakes its data (a graph, a forecast) takes no bindings.
    val baked = registry.cardDataSignature(card, snapshot) != null
    val bound = if (baked) emptySet() else cardEntityIds(card)
    return render(bytes, namedValues(cardSnapshotBindings(bound, snapshot, clock.zone())))
  }

  private fun scene(width: Int, height: Int, content: @Composable () -> Unit) =
    ImageComposeScene(width, height, Density(density), content = content)

  @Composable
  private fun Card(bytes: ByteArray, values: Map<String, RcNamedValue>) {
    // The player's own clock too (a clock card's time, the calendar variables), not only the
    // bindings: at the wall clock every build would draw different clock previews.
    CompositionLocalProvider(LocalRcTimeSource provides PreviewTimeSource) {
      Box(Modifier.width(CardPreviewRenderer.CARD_WIDTH_DP.dp)) {
        RcComposePlayer(
          bytes,
          namedValues = mutableStateMapOf<String, RcNamedValue>().apply { putAll(values) },
        )
      }
    }
  }

  private fun namedValues(bindings: CardSnapshotBindings): Map<String, RcNamedValue> = buildMap {
    bindings.strings.forEach { (k, v) -> put(k, RcNamedValue.Text(v)) }
    bindings.booleans.forEach { (k, v) -> put(k, RcNamedValue.Integer(if (v) 1 else 0)) }
    bindings.ints.forEach { (k, v) -> put(k, RcNamedValue.Integer(v)) }
    bindings.floats.forEach { (k, v) -> put(k, RcNamedValue.FloatValue(v)) }
  }

  /** [CardPreviewRenderer.PREVIEW_INSTANT], in UTC, as the player's wall clock. */
  private object PreviewTimeSource : RcTimeSource {
    override fun currentTimeMillis(): Long =
      CardPreviewRenderer.PREVIEW_INSTANT.toEpochMilliseconds()

    override fun snapshot(epochMillis: Long): RcTimeSnapshot {
      val local = Instant.fromEpochMilliseconds(epochMillis).toLocalDateTime(TimeZone.UTC)
      return RcTimeSnapshot(
        epochMillis = epochMillis,
        year = local.year,
        month = local.month.ordinal + 1,
        dayOfMonth = local.day,
        dayOfYear = local.dayOfYear,
        hour = local.hour,
        minute = local.minute,
        second = local.second,
        isoDayOfWeek = local.dayOfWeek.ordinal + 1,
        offsetSeconds = 0,
      )
    }
  }

  companion object {
    /** No generated image exceeds 1800 px in either dimension (AGENTS.md); a taller card is cut. */
    const val MAX_HEIGHT_PX = 1800
    private const val SETTLED_NANOS = 2_000_000_000L
  }
}
