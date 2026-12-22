package ee.schimke.terrazzo.capture

import android.graphics.Bitmap
import android.os.Build
import ee.schimke.ha.rc.components.HaAction
import ee.schimke.ha.rc.decodeHaAction
import ee.schimke.ha.rc.encodeHaAction
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * A replay written for whoever asked for it: every frame as a PNG, a contact sheet of each card,
 * `report.md` to read and `report.json` to check.
 */
internal object ReplayReport {
  private const val MAX_PX = 1800
  private val json = Json { prettyPrint = true }

  fun write(replays: List<SlotReplay>, directory: File): File {
    directory.mkdirs()
    val markdown =
      StringBuilder(
        "# Session replay\n\nOn Android SDK ${Build.VERSION.SDK_INT}. Nothing here reached a Home Assistant.\n",
      )
    val cards =
      replays
        .groupBy { it.slot }
        .map { (slot, rows) ->
          val sheets = ReplaySheet.write(rows, directory, slot)
          markdown.append("\n## $slot\n\nContact sheet: ${sheets.joinToString { it.name }}\n\n")
          markdown.append("| t (s) | states | row | changed from last frame | problem |\n")
          markdown.append("| ---: | --- | --- | ---: | --- |\n")
          buildJsonObject {
            put("slot", slot)
            put("sheets", JsonArray(sheets.map { JsonPrimitive(it.name) }))
            put("rows", JsonArray(rows.map { row(it, directory, markdown) }))
          }
            .also { taps(rows, markdown) }
        }
    directory.resolve("report.json").writeText(json.encodeToString(JsonArray(cards)))
    return directory.resolve("report.md").apply { writeText(markdown.toString()) }
  }

  private fun row(replay: SlotReplay, directory: File, markdown: StringBuilder): JsonElement {
    val row = replay.row.name.lowercase()
    var last: Bitmap? = null
    val frames =
      replay.frames.map { frame ->
        val changed = frame.image?.let { image -> last?.let { changed(it, image) } }
        last = frame.image ?: last
        val file = "${replay.slot}-$row-${frame.t.toString().padStart(6, '0')}.png"
        frame.image?.let { image ->
          directory.resolve(file).outputStream().use {
            scaled(image).compress(Bitmap.CompressFormat.PNG, 100, it)
          }
        }
        val percent = changed?.let { "%.1f %%".format(it * 100) }.orEmpty()
        markdown.append(
          "| ${"%.2f".format(frame.t / 1000.0)} | ${frame.states} | $row | $percent | ${frame.problem.orEmpty()} |\n",
        )
        buildJsonObject {
          put("t", frame.t)
          put("states", frame.states)
          put("file", file.takeIf { frame.image != null })
          put("changed", changed)
          put("problem", frame.problem)
        }
      }
    return buildJsonObject {
      put("row", row)
      put("frames", JsonArray(frames))
      put(
        "taps",
        buildJsonArray {
          replay.taps.forEach { tap ->
            add(
              buildJsonObject {
                put("t", tap.t)
                put("x", tap.x)
                put("y", tap.y)
                put("recorded", tap.recorded?.action ?: JsonNull)
                put("recordedOutcome", tap.recorded?.outcome)
                put("now", JsonArray(tap.now.map { Json.parseToJsonElement(encodeHaAction(it)) }))
              },
            )
          }
        },
      )
    }
  }

  private fun taps(rows: List<SlotReplay>, markdown: StringBuilder) {
    if (rows.all { it.taps.isEmpty() }) return
    markdown.append("\n| touch (s) | at (dp) | recorded | row | does now |\n")
    markdown.append("| ---: | --- | --- | --- | --- |\n")
    for (replay in rows) for (tap in replay.taps) {
      val recorded =
        tap.recorded?.let { then ->
          decodeHaAction(then.action.toString())?.let { "${name(it)}, ${then.outcome}" }
        } ?: "-"
      markdown.append(
        "| ${"%.2f".format(tap.t / 1000.0)} | ${tap.x.toInt()}, ${tap.y.toInt()} | $recorded | " +
          "${replay.row.name.lowercase()} | ${tap.now.joinToString { name(it) }.ifEmpty { "nothing" }} |\n",
      )
    }
  }

  private fun name(action: HaAction): String =
    when (action) {
      is HaAction.CallService -> "${action.domain}.${action.service} ${action.entityId.orEmpty()}"
      is HaAction.Toggle -> "toggle ${action.entityId}"
      is HaAction.MoreInfo -> "more-info ${action.entityId}"
      is HaAction.Navigate -> "navigate ${action.path}"
      is HaAction.Url -> "url ${action.url}"
      else -> action.toString()
    }

  /** [image], no larger than this repository's images may be (AGENTS.md). */
  private fun scaled(image: Bitmap): Bitmap {
    val scale = MAX_PX.toFloat() / maxOf(image.width, image.height)
    if (scale >= 1f) return image
    return Bitmap.createScaledBitmap(
      image,
      (image.width * scale).toInt().coerceAtLeast(1),
      (image.height * scale).toInt().coerceAtLeast(1),
      true,
    )
  }

  /** The share of pixels that differ visibly; all of them when the size did. */
  fun changed(a: Bitmap, b: Bitmap): Double {
    if (a.width != b.width || a.height != b.height) return 1.0
    val one =
      IntArray(a.width * a.height).also { a.getPixels(it, 0, a.width, 0, 0, a.width, a.height) }
    val two = IntArray(one.size).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }
    return one.indices.count { i ->
      listOf(0, 8, 16).any { shift ->
        kotlin.math.abs((one[i] shr shift and 0xff) - (two[i] shr shift and 0xff)) > 8
      }
    } / one.size.toDouble()
  }
}
