plugins {
  id("harc.base-conventions")
  alias(libs.plugins.android.library)
  alias(libs.plugins.testballoon)
}

android {
  namespace = "ee.schimke.ha.rc.image"
  compileSdk {
    version = release(libs.versions.android.compileSdk.get().toInt()) { minorApiLevel = 2 }
  }
  defaultConfig { minSdk = libs.versions.android.minSdk.get().toInt() }
  compileOptions {
    sourceCompatibility = JavaVersion.toVersion(libs.versions.java.get())
    targetCompatibility = JavaVersion.toVersion(libs.versions.java.get())
  }
  kotlin { jvmToolchain(libs.versions.java.get().toInt()) }
  // The unit tests don't touch any Android-only API on the
  // CoilBitmapLoader paths under test (Bitmap, Canvas, Resources, …);
  // the only Android type referenced is `ContextWrapper`, which has a
  // pure-Java constructor. Defaults-on lets a future test reach into
  // an Android stub without NPE.
  testOptions { unitTests { isReturnDefaultValues = true } }
}

dependencies {
  api(platform(libs.rc.players.bom))
  // RemoteCompose's version: the Compose BOM manages `androidx.compose.remote:*`.
  api(platform(libs.compose.bom))
  // BitmapLoader interface lives in remote-player-core.
  api(libs.remote.player.core)
  // RcImageLoader (the Compose Multiplatform player's image API) lives in rc-player-compose.
  api(libs.rc.player.compose)

  implementation(libs.coil)

  testImplementation(libs.kotlin.test)
  testImplementation(libs.kotlin.test.junit5)
}
