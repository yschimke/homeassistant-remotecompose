package ee.schimke.ha.samples

import androidx.compose.ui.graphics.Color
import ee.schimke.ha.embed.EntityRule
import ee.schimke.ha.embed.HomeScope
import ee.schimke.ha.embed.PreviewHome
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.put

/** Whatever is playing in the house, with its cover, and the quiet speakers below it. */
val NowPlaying: Sample =
  Sample(
    app =
      sampleApp(
        "now-playing",
        "Now Playing",
        "mdi:music",
        HomeScope(EntityRule(domain = "media_player")),
      ),
    accent = Color(0xFFE0476F),
    introduction = "The music in every room, from any speaker your Home Assistant knows.",
    preview = ::madeUpSpeakers,
  )

private fun madeUpSpeakers(): PreviewHome =
  madeUpHome(NowPlaying.app.scope, "sonos") {
    // Play, pause, seek, volume, previous and next.
    fun JsonObjectBuilder.speaker(volume: Double) {
      put("supported_features", 16437)
      put("volume_level", volume)
      put("device_class", "speaker")
    }
    device("Living room") {
      entity("media_player.living_room", "playing") {
        speaker(0.35)
        put("media_title", "Evening Ridge")
        put("media_artist", "The Made-Up Band")
        put("media_album_name", "Low Sun")
        put("entity_picture", "album.jpg")
      }
    }
    device("Kitchen") { entity("media_player.kitchen", "idle") { speaker(0.2) } }
    device("Bedroom") { entity("media_player.bedroom", "off") { speaker(0.15) } }
  }
