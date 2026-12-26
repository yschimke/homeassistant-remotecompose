package ee.schimke.ha.embed

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import java.io.File

@Composable
actual fun rememberHomePlatform(app: HomeApp): HomePlatform = remember(app) { desktopPlatform(app) }

/** The desktop's [HomePlatform], for an app that makes its own [HomeController]. */
fun desktopPlatform(app: HomeApp): HomePlatform =
  HomePlatform(
    browser = LoopbackBrowser(app.name),
    secrets = KeyringSecretStore("ee.schimke.ha.embed.${app.id}", app.log),
    storage = FileHomeStorage(File(cacheDirectory(), "home-assistant-embed/${app.id}")),
  )

private fun cacheDirectory(): File {
  val home = File(System.getProperty("user.home"))
  val os = System.getProperty("os.name").lowercase()
  return when {
    "mac" in os -> File(home, "Library/Caches")
    "win" in os -> System.getenv("LOCALAPPDATA")?.let(::File) ?: File(home, "AppData/Local")
    else -> System.getenv("XDG_CACHE_HOME")?.let(::File) ?: File(home, ".cache")
  }
}
